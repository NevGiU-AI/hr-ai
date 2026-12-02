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

## Proposed Step 9 staging targets

These are **advisory targets**, not production SLOs or CI gates. They apply to the existing synthetic
workloads at one and two workers, measured separately. Each target leaves headroom over the recorded
staging results; the grounded p95 target also accounts for the slower stage-collection rerun (4.811 s).
They apply to timed message or discovery POSTs, not browser rendering or the full recruiter workflow.

| Workload | Recorded p50 range (ms) | Recorded p95 range (ms) | Proposed p50 ceiling (ms) | Proposed p95 ceiling (ms) |
| --- | ---: | ---: | ---: | ---: |
| OCR status | 87.8–90.4 | 102.7–133.7 | 150 | 225 |
| Ingestion warnings | 92.5–95.4 | 103.0–105.4 | 125 | 175 |
| Evaluation history | 77.3–78.6 | 86.7–88.3 | 125 | 175 |
| Grounded answer | 3,299.2–3,385.1 | 3,823.3–3,829.5 | 4,000 | 5,500 |
| Comparison | 5,833.6–5,888.5 | 6,118.6–6,513.4 | 6,500 | 7,500 |
| Organization-wide discovery | 2,048.9–2,084.5 | 2,236.3–2,357.0 | 2,500 | 3,000 |

**Reliability criterion:** Each phase must finish its planned requests with the expected reply kind and
zero HTTP errors, client timeouts, transport errors, or unexpected replies. A stopped or incomplete phase
does not pass, even if the successful samples meet both latency ceilings. This checks the observed run,
not the underlying long-term error rate. Throughput is reported for context, not a threshold.

### Validate the proposal

1. Record the deployed Git revision, UTC windows, benchmark revision, fixture scope, provider model, and
   worker counts. Reuse the same synthetic fixtures and questions. Avoid deployments, indexing bursts,
   or other benchmark runs during the validation window. Do not copy prompts or personal data into results.
2. Start with `2 2` if the revision or fixture changed. Then run three separate `20 2` trials per workload,
   one workload at a time, spread across quiet windows. This yields 60 requests per concurrency level
   and 120 requests per workload if all phases finish. Start with OCR, warnings, and evaluation history;
   budget provider calls separately for grounded, comparison, and discovery.
3. Check each phase of each trial against both ceilings and the reliability criterion. Keep phases and
   trials separate: the runner emits summaries, so do not average reported p95s to invent a pooled p95.
   Record failures as well as successes. If a target is missed, use private stage metrics to locate the
   slow stage, then repeat the same workload after a focused change. Do not silently relax the threshold.
4. Record staging acceptance only after the targets are agreed and the trials pass. Preserve p99 as a
   descriptive value for now: with 20 samples per phase it is the observed maximum. Use a separate,
   explicitly budgeted larger-sample study with raw durations before setting any p99 target.

### Operational validation — 2 December 2026

The reported staging backend revision was `db44f20ad6cab8e8c99b561d234f6a75cb01f4f3`. The three trial
windows were approximately 00:48, 00:54, and 01:02 UTC. Each row represents a separate 20-request phase.
All 360 requests returned `TOOL_STATUS`; all 18 phases passed the latency and reliability checks.

| Workload | Trial | Workers | p50 (ms) | p95 (ms) | p99 (ms) | Successful requests/s |
| --- | ---: | ---: | ---: | ---: | ---: | ---: |
| OCR | 1 | 1 | 111.0 | 154.4 | 156.2 | 8.62 |
| OCR | 1 | 2 | 106.2 | 147.5 | 149.2 | 17.74 |
| OCR | 2 | 1 | 96.7 | 102.4 | 108.8 | 10.19 |
| OCR | 2 | 2 | 95.8 | 103.1 | 103.9 | 20.49 |
| OCR | 3 | 1 | 95.2 | 101.7 | 111.6 | 10.34 |
| OCR | 3 | 2 | 94.0 | 101.5 | 102.9 | 21.06 |
| Warnings | 1 | 1 | 102.0 | 106.6 | 109.2 | 9.83 |
| Warnings | 1 | 2 | 98.0 | 101.8 | 102.1 | 20.32 |
| Warnings | 2 | 1 | 79.6 | 84.0 | 86.5 | 12.49 |
| Warnings | 2 | 2 | 79.1 | 101.3 | 145.2 | 21.88 |
| Warnings | 3 | 1 | 75.2 | 79.7 | 85.5 | 13.10 |
| Warnings | 3 | 2 | 77.6 | 100.5 | 101.8 | 23.92 |
| Evaluation history | 1 | 1 | 79.4 | 88.0 | 98.6 | 12.36 |
| Evaluation history | 1 | 2 | 79.9 | 85.0 | 86.4 | 24.72 |
| Evaluation history | 2 | 1 | 78.0 | 87.8 | 92.9 | 12.59 |
| Evaluation history | 2 | 2 | 75.1 | 108.8 | 109.9 | 23.49 |
| Evaluation history | 3 | 1 | 92.9 | 97.7 | 98.2 | 10.73 |
| Evaluation history | 3 | 2 | 94.2 | 100.8 | 101.4 | 21.02 |

### Provider-backed validation — 2 December 2026

Each phase completed 20 of 20 requests with its expected outcome: `ANSWER` for grounded answers and
comparison, and `CANDIDATE_CONFIRMATION_REQUIRED` for organization-wide discovery. Times are UTC trial
finish times. No backend revision change was reported after the SHA supplied for operational validation.

| Workload | Trial | Finished (UTC) | Workers | p50 (ms) | p95 (ms) | p99 (ms) | Successful requests/s |
| --- | ---: | --- | ---: | ---: | ---: | ---: | ---: |
| Grounded | 1 | 01:10:32 | 1 | 3,434 | 5,310 | 5,639 | 0.270 |
| Grounded | 1 | 01:10:32 | 2 | 3,347 | 3,699 | 3,777 | 0.565 |
| Grounded | 2 | 01:13:17 | 1 | 3,395 | 4,299 | 4,553 | 0.288 |
| Grounded | 2 | 01:13:17 | 2 | 3,353 | 4,446 | 5,001 | 0.530 |
| Grounded | 3 | 01:15:49 | 1 | 3,374 | 3,690 | 3,705 | 0.296 |
| Grounded | 3 | 01:15:49 | 2 | 3,376 | 4,067 | 4,235 | 0.559 |
| Comparison | 1 | 01:21:06 | 1 | 5,090 | 6,389 | 6,587 | 0.189 |
| Comparison | 1 | 01:21:06 | 2 | 5,024 | 5,552 | 6,010 | 0.382 |
| Comparison | 2 | 01:24:31 | 1 | 5,027 | 5,723 | 5,837 | 0.195 |
| Comparison | 2 | 01:24:31 | 2 | 5,100 | 5,802 | 5,856 | 0.374 |
| Comparison | 3 | 01:28:37 | 1 | 5,119 | 5,670 | 5,735 | 0.195 |
| Comparison | 3 | 01:28:37 | 2 | 4,926 | 5,571 | 5,937 | 0.389 |
| Discovery | 1 | 01:34:13 | 1 | 1,679 | 2,029 | 2,085 | 0.569 |
| Discovery | 1 | 01:34:13 | 2 | 1,695 | 1,902 | 1,992 | 1.117 |
| Discovery | 2 | 01:35:10 | 1 | 1,695 | 1,811 | 1,846 | 0.586 |
| Discovery | 2 | 01:35:10 | 2 | 1,680 | 1,832 | 2,004 | 1.118 |
| Discovery | 3 | 01:36:09 | 1 | 1,717 | 1,948 | 2,064 | 0.572 |
| Discovery | 3 | 01:36:09 | 2 | 1,696 | 1,932 | 2,381 | 1.084 |

All 18 provider-backed phases met their p50 and p95 ceilings. Across both validation groups, all 36 phases
passed and all 720 requests returned the expected reply kind. This validates the advisory staging targets
for these workloads at one and two workers; it does not validate answer quality or authorize production promotion.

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
