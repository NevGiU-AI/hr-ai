# CV-chat staging performance baseline

Use a quiet staging window, a dedicated test recruiter, and a synthetic, processed, indexed CV. Confirm the deployed
revision and backend health before testing. Do not run alongside protected BDD using the same account or during a
deployment. Record the revision, UTC window, fixture type, requested mode, sample count, and concurrency with results.

## Run

Requires Java 21+, Maven, and the existing `BDD_RECRUITER_EMAIL` and `BDD_RECRUITER_PASSWORD` environment variables.
Grounded mode also reads `BDD_CANDIDATE_QUESTION`, which must reliably return a cited answer for the synthetic fixture.
The runner only targets the staging API. From the `e2e` Maven project, replace `123` with the synthetic candidate ID:

```powershell
$mainClass = "com.nevgiu.hrai.bdd.benchmark.CvChatStagingBenchmark"
$launcher = @("-Dexec.executable=java", "-Dexec.classpathScope=test")
mvn -B -ntp test-compile exec:exec @launcher "-Dexec.args=-cp %classpath $mainClass 123 ocr 2 2 --confirm-synthetic-staging"
mvn -B -ntp test-compile exec:exec @launcher "-Dexec.args=-cp %classpath $mainClass 123 ocr 20 2 --confirm-synthetic-staging"
mvn -B -ntp test-compile exec:exec @launcher "-Dexec.args=-cp %classpath $mainClass 123 grounded 2 2 --confirm-synthetic-staging"
mvn -B -ntp test-compile exec:exec @launcher "-Dexec.args=-cp %classpath $mainClass 123 grounded 20 2 --confirm-synthetic-staging"
```

The forked JVM avoids the lingering scheduler-thread warning seen during Maven's in-process `exec:java` shutdown.
That shutdown delay was outside the measured requests.

Start with the small OCR sanity run. OCR uses deterministic routing; grounded mode makes paid provider calls.
The runner uses Spring Framework's synchronous `RestClient` over Java's `HttpClient` and `CookieManager`.
`exchange()` preserves HTTP status codes for reporting separately from transport failures. A fixed-size
`ExecutorService` bounds concurrency, and `System.nanoTime()` measures elapsed time. No Spring Boot
application context, browser, or Cucumber run is needed.
Each command runs one serial phase then one concurrent phase. The runner caps concurrency at four and samples at
40 per phase, stops after a wave containing an unexpected result, and does not retry measured requests.
It creates one disposable conversation per sample, deletes only those conversations, and logs out the test account.
Do not paste credentials, response payloads, recruiter questions, or CV evidence into acceptance notes.

## Interpret

- Latency is client-observed message POST time, including network and response parsing but excluding login, setup,
  and cleanup. p50/p95/p99 use nearest rank over successful outcomes only; on 20 samples, p99 is the maximum and
  is not a reliable tail-latency target. Compare outcomes and attempted counts as well as percentiles.
- Successful requests per second divides success count by the sum of timed wave durations. This excludes the gaps
  for setup and cleanup and is not a sustained-throughput claim. HTTP 504 and client timeout are reported separately.
- This runner does not collect application metrics, change what Actuator exposes, or enable a PostgreSQL extension.
  For stage timing, verify the existing Micrometer timers through a private collection path. For the isolated
  embedding/database check, use Spring AI embedding observations and server-side execution counters if available;
  do not derive database percentiles by subtracting aggregate embedding percentiles from lookup percentiles.

This is the first baseline slice, not a capacity test or production gate. Comparison, discovery, additional
operational workflows, and private stage-metric collection are follow-up work.

## Recorded staging baseline — 1 December 2026 (UTC)

The forked launcher passed both two-sample sanity runs. The baseline then ran 20 requests per phase on the
same single-candidate fixture. All 80 requests returned the expected reply kind; there were no HTTP errors
or client timeouts. Exact deployed revision was not captured in the supplied run output.

| Workload | Concurrency | Passed | p50 (ms) | p95 (ms) | p99 (ms) | Successful requests/s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| OCR status | 1 | 20/20 | 87.8 | 102.7 | 117.3 | 10.97 |
| OCR status | 2 | 20/20 | 90.4 | 133.7 | 135.3 | 19.50 |
| Grounded answer | 1 | 20/20 | 3,385.1 | 3,829.5 | 4,181.4 | 0.292 |
| Grounded answer | 2 | 20/20 | 3,299.2 | 3,823.3 | 4,305.8 | 0.575 |

Concurrency two increased successful throughput during timed waves by 1.78× for OCR and 1.97× for grounded chat.
OCR p95 increased while grounded p95 was essentially unchanged. With 20 samples per phase, p99 is the
observed maximum, not a release target. These measurements do not identify which internal stage dominates
grounded latency; private collection of per-stage timings remains pending.
