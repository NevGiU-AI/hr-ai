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

`@launcher` is PowerShell array splatting, not a Maven option. It passes each item in `$launcher` as a
separate argument, so `exec:exec @launcher` is equivalent to
`exec:exec "-Dexec.executable=java" "-Dexec.classpathScope=test"`.
Define `$launcher` in the same PowerShell session before running the commands.

The forked JVM avoids the lingering scheduler-thread warning seen during Maven's in-process `exec:java` shutdown.
That shutdown delay was outside the measured requests.

Start with the small OCR sanity run. OCR uses deterministic routing; grounded mode makes paid provider calls.
The runner uses Spring Framework's synchronous `RestClient` over Java's `HttpClient` and `CookieManager`.
`exchange()` preserves HTTP status codes for reporting separately from transport failures. A fixed-size
`ExecutorService` bounds concurrency, and `System.nanoTime()` measures elapsed time. No Spring Boot
application context, browser, or Cucumber run is needed.
Each **sample** is one timed request. The first number after the mode is the number of requests **per phase**;
the second is the number of workers in the concurrent phase. The serial phase always uses one worker.
For example, `evaluation 2 2` sends two requests one at a time, then two in one concurrent wave (four total).
`evaluation 20 2` sends 20 requests one at a time, then 20 in pairs (40 total). More samples give you more
latency observations without increasing concurrency. Login, conversation creation, and cleanup are not timed.
The runner caps concurrency at four and samples at 40 per phase, stops after a wave containing an unexpected
result, and does not retry measured requests.
For conversation workloads it creates one disposable conversation per sample and deletes only those conversations.
The runner logs out the test account after every workload.
Do not paste credentials, response payloads, recruiter questions, or CV evidence into acceptance notes.

### Comparison and organization-wide discovery

For comparison, supply two to five distinct synthetic candidate IDs separated by commas and set
`BDD_ORGANIZATION_COMPARISON_QUESTION` to a question all selected CVs can answer. The timed message POST
must return `ANSWER`. For discovery, pass `-` instead of IDs and set `BDD_ORGANIZATION_DISCOVERY_QUESTION`
to a professional search that returns evidence-backed matches in the staging tenant. The timed discovery POST
must return `CANDIDATE_CONFIRMATION_REQUIRED`; it does not create a conversation. Both can incur provider costs.
Start with two samples per phase. If all four requests pass, repeat with 20 samples per phase.

```powershell
mvn -B -ntp test-compile exec:exec @launcher "-Dexec.args=-cp %classpath $mainClass 123,456 comparison 2 2 --confirm-synthetic-staging"
mvn -B -ntp test-compile exec:exec @launcher "-Dexec.args=-cp %classpath $mainClass - discovery 2 2 --confirm-synthetic-staging"
```

### Ingestion warnings and evaluation history

Use one synthetic candidate with a processed CV and at least one saved AI-assisted evaluation. Before timing,
verify in CV chat that the warning question shows either the warning list or the explicit no-warnings result,
and that the evaluation question shows persisted scores rather than an empty history. The runner checks
`TOOL_STATUS`, not the contents of the response. Both modes use fixed operational questions, so no additional
question variables or paid provider calls are needed.

```powershell
mvn -B -ntp test-compile exec:exec @launcher "-Dexec.args=-cp %classpath $mainClass 123 warnings 2 2 --confirm-synthetic-staging"
mvn -B -ntp test-compile exec:exec @launcher "-Dexec.args=-cp %classpath $mainClass 123 evaluation 2 2 --confirm-synthetic-staging"
```

Run one workload at a time. If each sanity check returns four expected replies, change the sample count to 20
for the baseline. As with OCR status, these calls use disposable conversations.

## Interpret

- Latency is client-observed message or discovery POST time, including network and response parsing but excluding login, setup,
  and cleanup. p50/p95/p99 use nearest rank over successful outcomes only; on 20 samples, p99 is the maximum and
  is not a reliable tail-latency target. Compare outcomes and attempted counts as well as percentiles.
- Successful requests per second divides success count by the sum of timed wave durations. This excludes the gaps
  for setup and cleanup and is not a sustained-throughput claim. HTTP 504 and client timeout are reported separately.
- This runner does not collect application metrics, change what Actuator exposes, or enable a PostgreSQL extension.
  For stage timing, verify the existing Micrometer timers through a private collection path. For the isolated
  embedding/database check, use Spring AI embedding observations and server-side execution counters if available;
  do not derive database percentiles by subtracting aggregate embedding percentiles from lookup percentiles.

This is not a capacity test or production gate.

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
grounded latency.

### Comparison and organization-wide discovery

After both sanity checks passed, staging completed 20 serial and 20 two-worker requests per workload.
All 80 baseline requests returned the expected reply kind (`ANSWER` for comparison,
`CANDIDATE_CONFIRMATION_REQUIRED` for discovery). No HTTP errors or client timeouts were reported.
The comparison run finished at 07:00:13 UTC and discovery at 07:03:17 UTC; the supplied output did not
capture the exact deployed revision.

| Workload | Workers | Passed | p50 (ms) | p95 (ms) | p99 (ms) | Successful requests/s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Comparison | 1 | 20/20 | 5,888.5 | 6,513.4 | 7,165.6 | 0.167 |
| Comparison | 2 | 20/20 | 5,833.6 | 6,118.6 | 7,029.0 | 0.331 |
| Discovery | 1 | 20/20 | 2,048.9 | 2,357.0 | 2,374.3 | 0.477 |
| Discovery | 2 | 20/20 | 2,084.5 | 2,236.3 | 2,665.5 | 0.935 |

Two workers delivered 1.98× the timed-wave throughput for comparison and 1.96× for discovery.
Median latency was similar between phases for each workload. With 20 samples per phase, p99 is only
the slowest observed request; these figures do not establish capacity or release targets.

### Ingestion warnings and evaluation history

Both sanity checks passed. The baseline then ran 20 serial and 20 two-worker requests per workload.
All 80 returned `TOOL_STATUS`, with no HTTP errors or client timeouts. Warnings finished at 08:04:01 UTC
and evaluation history at 08:08:42 UTC. The supplied output did not capture the exact deployed revision.

| Workload | Workers | Passed | p50 (ms) | p95 (ms) | p99 (ms) | Successful requests/s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| Ingestion warnings | 1 | 20/20 | 95.4 | 103.0 | 105.2 | 10.31 |
| Ingestion warnings | 2 | 20/20 | 92.5 | 105.4 | 106.2 | 20.74 |
| Evaluation history | 1 | 20/20 | 78.6 | 88.3 | 99.3 | 12.37 |
| Evaluation history | 2 | 20/20 | 77.3 | 86.7 | 88.2 | 25.12 |

Two workers roughly doubled timed-wave throughput for both workloads, with similar median latency.
These are end-to-end measurements, not backend stage timings. The runner checks the reply kind,
not the presence or correctness of stored scores. With 20 samples per phase, p99 is the slowest observed
request, not a release target.

## Private stage collection

The Java runner and the snapshot logger answer different questions. Use the runner's terminal output for
end-to-end latency (p50/p95/p99), timed-wave throughput, and whether requests returned the expected reply kind.
It does not read backend logs. Leave snapshot logging off for the warnings and evaluation-history baselines:
those runs only need the end-to-end results.

Enable snapshots temporarily when you need to explain where the backend spent the time—for example, whether
an evaluation-history reply was slow because a read tool waited for a permit or because execution itself took
longer. Micrometer records the timings even when snapshot logging is off; `CvChatStageSnapshotLogger` only
prints aggregate counters. Before-and-after snapshots give a mean per stage for the measurement window, not
per-stage percentiles.

On staging only, set `CV_CHAT_STAGE_SNAPSHOTS_ENABLED=true` in the deployment environment and recreate the
backend at the accepted revision. Confirm health and capture the deployed image revision and UTC window.
The default is off; this does not change Actuator exposure or enable prompt, response, or SQL capture.

From the staging deployment directory, read only the benchmark lines:

```bash
docker compose --env-file .env --env-file .images.env logs --since 10m backend |
  grep -F 'CV_CHAT_STAGE_SNAPSHOT stage='
```

1. Wait for a complete snapshot (every 30 seconds), then start one benchmark workload after the snapshot.
2. Capture the next complete snapshot after the workload finishes, from the same backend instance. Repeat for
   each workload or phase you can isolate. Use a quiet window; the counters include other requests on the instance.
3. For each stage and outcome, subtract the earlier count and total milliseconds from the later values. Report the
   sample count and mean (`delta totalMs / delta count`) when the count increased. Discard pairs spanning a restart.
   The counters are sampled separately, so use snapshots outside active traffic for comparisons.
4. Set `CV_CHAT_STAGE_SNAPSHOTS_ENABLED=false`, recreate the staging backend, and verify health and that new
   snapshots stop. Keep the staging log access restricted.

These are cumulative timer counters, not per-stage percentiles. Stage durations can overlap, and
`vector_lookup` still includes both embedding and vector search. Native embedding and isolated PostgreSQL
measurements remain separate follow-up work.

### Recorded stage collection — 1 December 2026 (UTC)

With the snapshot logger enabled in staging, all 40 grounded requests returned `ANSWER`: 20 serial and 20
with two workers. There were no HTTP errors or client timeouts. The complete snapshots from the same
backend instance bracketed the run at 02:51:59 and 03:04:59 UTC. The counter deltas matched the workload
and no stage failure counters increased. The exact deployed revision was not captured in the supplied logs.

| Stage | Samples added | Mean (ms) |
| --- | ---: | ---: |
| Answer generation | 40 | 1,129.0 |
| Evidence retrieval | 40 | 984.4 |
| Query normalization (within retrieval) | 40 | 629.5 |
| Vector lookup (within retrieval) | 80 | 174.8 per lookup |
| Operational routing | 40 | 685.6 |
| Policy classification | 40 | 577.5 |

These are combined means across both phases. Answer generation was the largest top-level stage.
Normalization took more time than both vector lookups combined (about 350 ms per turn). Operational
routing recorded 40 decisions but no read-tool permit waits or executions: timing includes the decision
to hand a request off to grounded chat. Do not add normalization or lookup to the retrieval duration.
Embedding and database latency are still combined within `vector_lookup`.

After collection, staging snapshot logging was disabled and the backend was recreated. The new
backend logs showed no matching snapshot lines after the verification wait.

## Separate embedding and PostgreSQL measurements

Run this in an isolated benchmark environment with synthetic data. Finish fixture indexing before the
before snapshot; avoid concurrent indexing and other embedding traffic. Do not enable statement statistics
or restart PostgreSQL in shared staging or production for this check.

1. Enable the existing private snapshot flag for the benchmark backend. Collect the
   `CV_CHAT_EMBEDDING_SNAPSHOT` line alongside each before/after stage snapshot. This sums Spring AI's
   native embedding timers across all embedding workloads in the backend process without printing meter tags.
   Expect the embedding count delta to match the vector lookup count for a successful, isolated grounded run.
   If it stays at zero or differs, investigate the observation wiring or competing traffic before reporting a mean.
2. Use a disposable PostgreSQL instance with `pg_stat_statements` preloaded and the extension enabled in the
   benchmark database. Before and after the same workload, run the query below in that database as the benchmark
   database role (or an authorized operator). Keep the same database, backend, and stats history; do not reset counters.

```sql
SELECT queryid, calls, total_exec_time AS exec_ms
FROM pg_stat_statements
WHERE dbid = (SELECT oid FROM pg_database WHERE datname = current_database())
  AND userid = current_user::regrole::oid -- if inspecting as an operator, use the benchmark role instead
  AND toplevel
  AND query ~* '^\s*select\y'
  AND query ILIKE '%cv_semantic_chunks%'
  AND query LIKE '%<=>%'
ORDER BY queryid;
```

3. Match rows by query ID and calculate `delta exec_ms / delta calls`; if the statement first appears during the
   benchmark, its before count and total are zero. Do not report a comparison if statistics were reset, rows
   were evicted, or the database calls cannot be reconciled with the workload. Do not export the SQL text,
   bind parameters, or stored vectors.

The embedding mean is observed application-side; PostgreSQL reports server-side execution only, not JDBC,
network, pool wait, or result mapping. Report the two measurements side by side, and keep the enclosing
`vector_lookup` timer as context. Do not add or subtract percentiles to estimate a missing stage.
The existing Java runner is staging-host-only; do not redirect it to a disposable database or repoint shared
staging. Use a grounded synthetic workload on the isolated deployment for the PostgreSQL check.

### Results — 1 December 2026 (UTC)

**Staging embedding (04:20:13–04:24:43):** All 40 grounded requests returned `ANSWER` across the serial
and two-worker phases. Snapshot deltas showed 80 embedding observations and 80 completed vector lookups,
with zero failed lookups. Mean embedding time was **158.838 ms** (12,707.010 ms total), versus
**164.011 ms** for the full lookup (13,120.841 ms total). The difference is not a database measurement.

**Isolated local PostgreSQL (backend snapshots at 05:27:14 and 05:34:13):** Five retrieval-only turns
produced 10 additional PostgreSQL statement executions and 10 additional completed vector lookups,
with zero failed lookups. Mean server-side statement execution was **2.967 ms** (29.669 ms total).
Mean full application lookup was **437.016 ms** (4,370.162 ms total).

Do not combine the two environments' timings. Local lookups ran, but the
[source-version precision mismatch](./27-bug-resolution-log.md#bug-002--source-version-precision-mismatch-rejects-current-cv-chunks)
rejected the retrieved chunks before answer generation. The local result validates SQL measurement, not a
grounded-answer baseline.
