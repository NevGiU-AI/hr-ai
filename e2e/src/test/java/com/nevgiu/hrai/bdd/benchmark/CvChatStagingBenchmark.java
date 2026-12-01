package com.nevgiu.hrai.bdd.benchmark;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.client.JdkClientHttpRequestFactory;
import org.springframework.web.client.ResourceAccessException;
import org.springframework.web.client.RestClient;

import java.net.CookieManager;
import java.net.SocketTimeoutException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/** Opt-in HTTP benchmark, run explicitly through Maven rather than as a Cucumber scenario. */
public final class CvChatStagingBenchmark {
    private static final String API = "https://staging-api.hr.nevgiuai.com/api";
    private static final String CHATS = "/chat/conversations";
    private static final ObjectMapper JSON = new ObjectMapper();
    // Reuse one client and cookie jar across workers. They share the recruiter's session, not a conversation.
    // Refuse redirects so credentials and CSRF headers are never forwarded to another destination.
    private final HttpClient client = HttpClient.newBuilder().cookieHandler(new CookieManager())
            .followRedirects(HttpClient.Redirect.NEVER).connectTimeout(Duration.ofSeconds(15)).build();
    private final RestClient restClient = createRestClient(client);
    private String csrf;

    private static RestClient createRestClient(HttpClient transport) {
        var factory = new JdkClientHttpRequestFactory(transport);
        factory.setReadTimeout(Duration.ofSeconds(75));
        return RestClient.builder().requestFactory(factory).build();
    }

    public static void main(String[] args) {
        try {
            // Parse before opening a session. There is deliberately no configurable target URL.
            if (args.length != 5 || !"--confirm-synthetic-staging".equals(args[4])) {
                throw new BenchmarkFailure("Expected: <candidate-id> <ocr|grounded> <samples> <concurrency>"
                        + " --confirm-synthetic-staging");
            }
            long candidateId = Long.parseLong(args[0]);
            String mode = args[1];
            int samples = Integer.parseInt(args[2]);
            int concurrency = Integer.parseInt(args[3]);
            if (candidateId < 1 || !List.of("ocr", "grounded").contains(mode)
                    || samples < 1 || samples > 40 || concurrency < 2 || concurrency > 4) {
                throw new BenchmarkFailure("Use a positive candidate ID, ocr or grounded, 1–40 samples and 2–4 workers.");
            }
            var benchmark = new CvChatStagingBenchmark();
            try (var client = benchmark.client) {
                benchmark.run(candidateId, mode, samples, concurrency);
            }
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Benchmark interrupted.");
        } catch (BenchmarkFailure failure) {
            throw new IllegalStateException(failure.getMessage());
        } catch (Exception failure) {
            // Do not include response bodies, credentials, or fixture data in Maven's exception output.
            throw new IllegalStateException("Invalid benchmark arguments or staging setup response.");
        }
    }

    private void run(long candidateId, String mode, int samples, int concurrency) throws Exception {
        boolean ocr = mode.equals("ocr");
        String question = ocr ? "Was this CV processed with OCR?" : required("BDD_CANDIDATE_QUESTION");
        var credentials = Map.of("email", required("BDD_RECRUITER_EMAIL"),
                "password", required("BDD_RECRUITER_PASSWORD"));
        refreshCsrf();
        requireStatus(request("POST", "/auth/login", credentials), 200);
        try {
            // Fetch the token for the authenticated session before submitting work. Workers only read it.
            refreshCsrf();
            JsonNode roles = body(requireStatus(request("GET", "/auth/me", null), 200)).path("roles");
            boolean recruiter = false;
            for (JsonNode role : roles) {
                recruiter |= "RECRUITER".equals(role.asString());
            }
            if (!recruiter) throw new BenchmarkFailure("Use a dedicated staging recruiter account.");
            String kind = ocr ? "TOOL_STATUS" : "ANSWER";
            System.out.println(JSON.writeValueAsString(Map.of("mode", mode, "expected_kind", kind)));
            if (!phase(candidateId, question, kind, samples, 1)
                    || !phase(candidateId, question, kind, samples, concurrency)) {
                throw new BenchmarkFailure("Benchmark stopped after a wave with unexpected results.");
            }
        } finally {
            try {
                requireStatus(request("POST", "/auth/logout", null), 204);
            } catch (ResourceAccessException | BenchmarkFailure failure) {
                System.err.println("Staging logout failed.");
            }
        }
    }

    private boolean phase(long candidateId, String question, String kind, int samples, int concurrency)
            throws Exception {
        // Count requests by outcome (e.g., ok, http_503, client_timeout). TreeMap sorts the report keys.
        // Workers return Samples; only the caller updates this map after Future.get(), so no synchronization is needed.
        Map<String, Integer> outcomes = new TreeMap<>();
        List<Double> completed = new ArrayList<>();
        long elapsed = 0;
        // The pool bounds concurrent message POSTs. The calling thread prepares a wave, submits it, and joins
        // every Future before deleting its conversations or creating the next wave.
        try (var pool = Executors.newFixedThreadPool(concurrency)) {
            for (int offset = 0; offset < samples; offset += concurrency) {
                List<UUID> ids = new ArrayList<>();
                try {
                    // Each POST gets a fresh conversation; fixture creation and cleanup are outside the timed wave.
                    for (int i = 0; i < Math.min(concurrency, samples - offset); i++) {
                        var response = requireStatus(request("POST", CHATS,
                                Map.of("candidateIds", List.of(candidateId))), 201);
                        ids.add(UUID.fromString(body(response).path("id").asString()));
                    }
                    // Wave time includes dispatch and waiting for the slowest request; per-request time starts
                    // inside each worker. nanoTime is monotonic, so wall-clock adjustments do not affect either.
                    long started = System.nanoTime();
                    List<Future<Sample>> pending = new ArrayList<>();
                    for (UUID id : ids) pending.add(pool.submit(() -> measure(id, question, kind)));
                    for (var future : pending) {
                        Sample sample = future.get();
                        // Insert 1 for a new outcome; otherwise add 1 to its existing count.
                        outcomes.merge(sample.outcome(), 1, Integer::sum);
                        if (sample.outcome().equals("ok")) completed.add(sample.ms());
                    }
                    elapsed += System.nanoTime() - started;
                } finally {
                    // Delete only IDs returned by this run, including those created before a setup failure.
                    boolean cleanupFailed = false;
                    for (UUID id : ids) {
                        try {
                            requireStatus(request("DELETE", CHATS + "/" + id, null), 204);
                        } catch (ResourceAccessException | BenchmarkFailure failure) {
                            cleanupFailed = true;
                        }
                    }
                    if (cleanupFailed) throw new BenchmarkFailure("Cleanup failed; check the test recruiter's recent chats.");
                }
                // Do not retry paid calls or amplify a staging failure.
                if (outcomes.keySet().stream().anyMatch(outcome -> !outcome.equals("ok"))) break;
            }
        }
        completed.sort(Double::compare);
        Map<String, Object> summary = new TreeMap<>();
        summary.put("concurrency", concurrency);
        summary.put("planned", samples);
        summary.put("attempted", outcomes.values().stream().mapToInt(Integer::intValue).sum());
        summary.put("outcomes", outcomes);
        // This is throughput during the timed waves, not sustained throughput including setup and cleanup.
        summary.put("successful_requests_per_second", completed.size() * 1e9 / elapsed);
        summary.put("p50_ms", percentile(completed, .50));
        summary.put("p95_ms", percentile(completed, .95));
        summary.put("p99_ms", percentile(completed, .99));
        System.out.println(JSON.writeValueAsString(summary));
        return completed.size() == samples;
    }

    private Sample measure(UUID id, String question, String kind) throws InterruptedException {
        long started = System.nanoTime();
        String outcome;
        try {
            var response = request("POST", CHATS + "/" + id + "/messages", Map.of("message", question));
            // HTTP 200 alone is not success: a controlled refusal, for example, is not a grounded answer.
            outcome = response.statusCode() != 200 ? "http_" + response.statusCode()
                    : kind.equals(body(response).path("kind").asString()) ? "ok" : "unexpected_reply";
        } catch (ResourceAccessException failure) {
            outcome = failure.contains(HttpTimeoutException.class)
                    || failure.contains(SocketTimeoutException.class)
                    ? "client_timeout" : "transport_error";
        } catch (RuntimeException failure) {
            outcome = "unexpected_reply";
        }
        return new Sample(outcome, (System.nanoTime() - started) / 1e6);
    }

    static Double percentile(List<Double> sorted, double fraction) {
        // Nearest rank uses one-based ranks; List indexes start at zero. Failed requests are reported separately.
        return sorted.isEmpty() ? null : sorted.get((int) Math.ceil(sorted.size() * fraction) - 1);
    }

    private void refreshCsrf() throws Exception {
        csrf = body(requireStatus(request("GET", "/auth/csrf", null), 200)).path("token").asString();
        if (csrf == null || csrf.isBlank()) throw new BenchmarkFailure("Missing staging CSRF token.");
    }

    private Reply request(String method, String path, Map<String, ?> payload) throws InterruptedException {
        var request = restClient.method(HttpMethod.valueOf(method)).uri(URI.create(API + path))
                .accept(MediaType.APPLICATION_JSON);
        if (!method.equals("GET")) request.header("X-XSRF-TOKEN", csrf);
        if (payload != null) request.contentType(MediaType.APPLICATION_JSON).body(JSON.writeValueAsString(payload));
        try {
            // exchange preserves non-2xx status codes for the benchmark instead of treating them as transport errors.
            return request.exchange((outgoing, response) -> new Reply(response.getStatusCode().value(),
                    response.getStatusCode().is2xxSuccessful() ? response.bodyTo(String.class) : null));
        } catch (ResourceAccessException failure) {
            if (Thread.currentThread().isInterrupted() || failure.contains(InterruptedException.class)) {
                Thread.currentThread().interrupt();
                throw new InterruptedException();
            }
            throw failure;
        }
    }

    private static JsonNode body(Reply response) {
        return JSON.readTree(response.body());
    }

    private static Reply requireStatus(Reply response, int expected)
            throws BenchmarkFailure {
        if (response.statusCode() != expected) {
            throw new BenchmarkFailure("Expected HTTP " + expected + "; received " + response.statusCode() + ".");
        }
        return response;
    }

    private static String required(String key) throws BenchmarkFailure {
        String value = System.getenv(key);
        if (value == null || value.isBlank()) throw new BenchmarkFailure("Missing environment variable: " + key);
        return value;
    }

    private record Sample(String outcome, double ms) {}
    private record Reply(int statusCode, String body) {}

    private static final class BenchmarkFailure extends Exception {
        BenchmarkFailure(String message) { super(message); }
    }
}
