# Private CV-chat observability in staging

The optional Compose overlay enables Micrometer's Prometheus registry and provisions a Grafana dashboard for
CV-chat stage timings. Normal deployment does not load the overlay; it leaves the registry disabled and exposes
only Actuator health and info. Do not enable the overlay in production.

Prometheus scrapes the backend through an internal Docker network and has no published port. Its scrape requests
only the CV-chat timer family, and ingestion drops all other application series and unreviewed stage/outcome
values. Stored labels are limited to the stage, outcome, histogram boundary, and scrape target labels. No prompts,
CV evidence, candidate IDs, or tenant IDs are exported by these timers. Grafana listens only on the VPS loopback
address. It has no Caddy route; use an authenticated SSH tunnel and Grafana login.

## From Java code to a Grafana panel

1. [CvChatStageTimers.java](../backend/src/main/java/com/nevgiu/hrai/chat/CvChatStageTimers.java) registers
   `hr.ai.cv.chat.stage` in Micrometer. The timer wraps a Java operation; it records elapsed time whether the operation
   returns normally (`completed`) or throws (`failed`). A refusal, empty retrieval, or routing handoff can be a
   completed operation. A stage the request never reaches contributes no sample.
2. The single-candidate path times policy classification, evidence retrieval, and answer generation. Retrieval
   also times query normalization and each vector lookup. A vector lookup includes both embedding and search.
   Comparison, organization-wide discovery, and operational routing have their own timers. A grounded turn can
   record operational routing even when it executes no read tool.
3. [CvChatToolExecutor.java](../backend/src/main/java/com/nevgiu/hrai/chat/tool/CvChatToolExecutor.java) measures
   permit wait and actual tool execution separately. The caller waits for the task; its timeout includes permit
   wait and execution. If cancellation doesn't immediately stop the virtual-thread worker, it keeps its permit
   until the action exits. A capacity rejection records a failed wait and no execution sample.
4. The overlay opts the backend into the Prometheus registry and `/actuator/prometheus`. The timer is exported
   as `hr_ai_cv_chat_stage_seconds`; histogram buckets, counts, and duration sums are separate series.
   Prometheus requests that family every 15 seconds and applies a second allowlist before storing samples.
5. Grafana reads Prometheus through the provisioned **Staging Prometheus** data source. It doesn't call Java,
   upload backend logs, or expose the exporter. Keep both services private.

The [Java benchmark](./cv-chat-staging-benchmark.md) measures the client-observed request separately. Its
p50/p95/p99 and timed-wave throughput are end-to-end results; don't compare them directly with a single
backend stage or sum nested stages. `CvChatStageSnapshotLogger` is a separate, optional diagnostic:
it prints cumulative count and time in backend logs, which can give a window mean but not percentiles.
Leave `CV_CHAT_STAGE_SNAPSHOTS_ENABLED=false` for normal Prometheus collection; the Java timers still record.

## Enable

1. Deploy the accepted backend and Caddy configuration through the normal staging workflow first. Check that the
   active Caddy config is the version that proxies only `/api`, `/api/*`, `/actuator/health`, and `/actuator/info`.
   If necessary, recreate **only Caddy** from the base Compose config to pick up the updated bind-mounted file.
   Do not enable the scrape endpoint until the public allowlist is active. Verify public API health still returns
   HTTP 200 and public `/actuator/prometheus` returns HTTP 404.
2. Copy `deploy/compose.observability.yml` and the complete `deploy/observability` directory from the accepted
   revision into the staging deployment directory beside `compose.yml`. The current deployment workflow does
   not copy these optional files. Add `STAGING_PROMETHEUS_IMAGE` and `STAGING_GRAFANA_IMAGE` with reviewed,
   version-pinned official images (prefer digests), and `STAGING_GRAFANA_ADMIN_PASSWORD` with a strong unique
   password in the private staging `.env`. Do not commit credentials. Grafana uses this password to initialize
   a fresh volume; an existing Grafana password is managed in Grafana.
3. Pull the monitoring images, validate the merged Compose configuration, and start only the required services.
   This recreates the backend with the exporter enabled and may cause a brief API interruption.

### Exact rollout commands

On the staging VPS, capture the running backend image. The tag is the deployed **Git revision**, not a
monitoring image version, image digest, or workstation `HEAD`:

```bash
cd /opt/nevgiu/deploy
base=(docker compose --env-file .env --env-file .images.env -f compose.yml)
docker inspect --format '{{.Config.Image}}' "$("${base[@]}" ps -q backend)"
```

Check the config that Caddy is **actually running**. A public scrape `404` on its own is insufficient before
enablement: an old unrestricted proxy could forward the request to a disabled backend endpoint that also returns
`404`. Query the admin API **inside the container**; do not publish port 2019.

```bash
"${base[@]}" exec -T caddy \
  wget -qO- http://127.0.0.1:2019/config/apps/http/servers |
  jq '.[] | .routes[]? |
      select(any(.match[]?.host[]?; . == "staging-api.hr.nevgiuai.com"))'
```

The proxy to `backend:8080` must be nested under the reviewed path matcher, and the fallback must be a
`static_response` with status 404. If the route is old, check the file on disk:

```bash
grep -nE '@publicApi|respond 404' Caddyfile
```

If the file is current but the loaded config is old, recreate only Caddy and repeat the active-config check:
`"${base[@]}" up -d --no-deps --force-recreate caddy`. This may briefly interrupt staging. If the file itself
is old, deploy the accepted file first. Do not enable collection until the route is verified.

On the **PowerShell workstation**, archive only the two observability paths from the deployed revision.
Replace the example revision with the running tag if it has changed. Use the same PowerShell window for
the archive and upload so the variables are still defined.

```powershell
Set-Location C:\GitHub\hr-ai
git fetch origin
$revision = "631395d27ecdaaec444e985026a7b29f2cc9a1b5"
$archive = Join-Path ([System.IO.Path]::GetTempPath()) "hr-ai-observability-$revision.tar"
$stagingKey = Join-Path $env:USERPROFILE ".ssh\nevgiu_hr_staging"
$stagingSsh = "deploy@141.94.33.197"
git archive --format=tar -o "$archive" $revision -- deploy/compose.observability.yml deploy/observability
if ($LASTEXITCODE -ne 0) { throw "Could not create the observability archive." }
Get-Item -LiteralPath $archive | Select-Object FullName, Length
scp -i "$stagingKey" "$archive" "${stagingSsh}:~/hr-ai-observability-$revision.tar"
```

If Git reports `could not open '' for writing`, redefine `$archive` in that shell. The archive must contain
only the reviewed configuration and dashboard files, not `.env` or credentials. On the VPS, inspect it
before extracting:

```bash
cd /opt/nevgiu/deploy
revision=631395d27ecdaaec444e985026a7b29f2cc9a1b5
tar -tf "$HOME/hr-ai-observability-$revision.tar"
tar -xf "$HOME/hr-ai-observability-$revision.tar" --strip-components=1 -C /opt/nevgiu/deploy
```

Set the three overlay values in the private staging `.env`. These image tags are examples from the
accepted rollout; review versions or digests again for a new rollout.

```dotenv
STAGING_GRAFANA_IMAGE=grafana/grafana:13.3.2
STAGING_PROMETHEUS_IMAGE=prom/prometheus:v3.13.4
STAGING_GRAFANA_ADMIN_PASSWORD=<unique-staging-password>
```

Do not use the backend Git SHA as either vendor's tag. If a pull fails with `not found` and the other
pull says `Interrupted`, fix the invalid tag first; the interrupted pull is not evidence of a separate
failure. Leave `.images.env` unchanged. Pull the vendor images **before** starting or recreating services:

```bash
obs=("${base[@]}" -f compose.observability.yml)
"${obs[@]}" config --quiet &&
  "${obs[@]}" pull prometheus grafana &&
  "${obs[@]}" up -d --no-deps backend prometheus grafana
"${obs[@]}" ps backend prometheus grafana
```

## Verify

The dashboard uses five-minute rates and estimated p95 values from histogram buckets. It shows backend stages,
not end-to-end request percentiles. Nested stages are not additive, sparse traffic makes quantiles noisy, and
`completed` means the operation returned normally, not necessarily that chat produced a grounded answer.
Grafana and Prometheus data live in dedicated volumes. Prometheus is configured for seven days and a 512 MB
TSDB retention size; this is not a hard filesystem quota.

### Public and private checks, step by step

On the staging VPS, after the backend becomes healthy:

```bash
api=https://staging-api.hr.nevgiuai.com
curl -sS -o /dev/null -w 'health: %{http_code}\n' "$api/actuator/health"
curl -sS -o /dev/null -w 'prometheus: %{http_code}\n' "$api/actuator/prometheus"
"${obs[@]}" exec -T prometheus promtool check config /etc/prometheus/prometheus.yml
```

Expect public health **200** and public Prometheus **404**. If the public scrape endpoint returns anything
other than **404**, [disable the overlay](#disable) immediately and investigate before continuing.
In the last command, `exec -T` runs inside the
Prometheus container without a terminal, and `promtool` validates the mounted configuration. A `SUCCESS`
result does not reload the config or prove Prometheus can reach the backend.

In a separate **PowerShell** window, open a tunnel using your existing staging key and SSH destination:

```powershell
$stagingKey = Join-Path $env:USERPROFILE ".ssh\nevgiu_hr_staging"
ssh -i "$stagingKey" -o ExitOnForwardFailure=yes -N -L 127.0.0.1:3000:127.0.0.1:3000 deploy@141.94.33.197
```

Leave it running; a successful tunnel can be silent. If local port 3000 is taken, use
`-L 127.0.0.1:13000:127.0.0.1:3000` and open port 13000 in your browser. Sign into
[Grafana](http://127.0.0.1:3000) as `admin` with the Grafana password. Under **Dashboards**, search for
**CV chat — staging stage timings**, or open [the provisioned dashboard](http://127.0.0.1:3000/d/cv-chat-staging).
No manual import is needed. If missing, inspect `"${obs[@]}" logs --tail 80 grafana` on the VPS.

To run PromQL, open **Explore** in the Grafana sidebar, choose **Staging Prometheus**, switch from
**Builder** to **Code**, paste the query, and click **Run query**:

```promql
up{job="cv-chat-staging"}
```

The latest value should be **1**. A value of **0** means the scrape failed; check
`"${obs[@]}" logs --tail 50 prometheus` and backend health. With **No data**, confirm the data source
and time range, wait a scrape interval, and retry. Do not expose a Prometheus port to troubleshoot.

### Generate data and inspect what was stored

Prometheus pulls metrics automatically every 15 seconds. After `up = 1`, wait roughly 30 seconds for
before readings. From the workstation, run the staging benchmark with the approved synthetic fixture:

```powershell
Set-Location C:\GitHub\hr-ai\e2e
$mainClass = "com.nevgiu.hrai.bdd.benchmark.CvChatStagingBenchmark"
$candidateId = 123 # Replace with the synthetic fixture ID
mvn -B -ntp test-compile exec:exec "-Dexec.executable=java" "-Dexec.classpathScope=test" `
  "-Dexec.args=-cp %classpath $mainClass $candidateId ocr 2 2 --confirm-synthetic-staging"
```

Use the existing staging benchmark credentials as described in the [benchmark runbook](./cv-chat-staging-benchmark.md).
The first `2` means two requests per phase; the second means two workers in the concurrent phase.
Expect four `TOOL_STATUS` replies and no paid provider calls. Wait another scrape and refresh Grafana.
OCR should populate operational routing, tool permit wait, and tool execution. An optional `grounded 2 2`
run with a known-good synthetic question populates policy, retrieval, and generation; it can incur provider costs.
This is a wiring check, not a capacity measurement.

In Explore, use these queries to inspect metric families, timer labels, and histogram buckets:

```promql
count by (__name__) ({job="cv-chat-staging"})
```

```promql
hr_ai_cv_chat_stage_seconds_count{job="cv-chat-staging"}
```

```promql
hr_ai_cv_chat_stage_seconds_bucket{job="cv-chat-staging",stage="tool_execution",outcome="completed"}
```

Expect the CV-chat timer family plus Prometheus-generated target health/scrape metrics. Timer labels
should be `job`, `instance`, `stage`, and `outcome`, with `le` on buckets only. Check both label
names and values: no prompt, CV content, candidate ID, or tenant ID should be present.

`le` means **less than or equal to**, in seconds. A bucket with `le="0.1"` counts operations lasting
100 ms or less, if that boundary exists; `le="+Inf"` counts all observations. Buckets are cumulative,
so don't add their counts. When estimating p95 with `histogram_quantile`, keep all bucket boundaries and
preserve `le` in the aggregation:

```promql
histogram_quantile(
  0.95,
  sum by (stage, le) (
    rate(hr_ai_cv_chat_stage_seconds_bucket{job="cv-chat-staging",outcome="completed"}[5m])
  )
)
```

Use the operation-rate panel to see stage activity by outcome, the mean panel to see duration sum divided
by count over the window, and the p95 panel to estimate tail latency from the buckets. If traffic is sparse,
look at the raw counters first; a healthy scrape with no recent requests can leave duration panels empty.

### Staging acceptance — 2 December 2026

PR #289 was accepted on backend Git revision `631395d27ecdaaec444e985026a7b29f2cc9a1b5`.
The deployed Caddyfile was already on disk, but the running proxy still had its old route until Caddy was
recreated. The running config was then checked for the path allowlist and 404 fallback. The overlay image
pull initially failed because the app SHA was used as the Grafana tag; vendor version tags resolved that issue.

- With the overlay active, public health returned HTTP 200 and public `/actuator/prometheus` returned HTTP 404.
- The private scrape reported `up = 1`, and the provisioned Grafana panels populated.
- Manual verification confirmed that stored application series were limited to the timer family and approved labels,
  with no prompts, CV content, candidate IDs, or tenant IDs.

This records staging wiring and privacy acceptance only. It does not establish a performance target or
approve a production monitoring rollout.

## Disable

From the same directory and with the variables above still defined:

```bash
"${obs[@]}" stop grafana prometheus
"${base[@]}" up -d --no-deps --force-recreate backend
```

Check public health and confirm the scrape endpoint is disabled again. Stopping the monitoring services preserves
their volumes. The base deployment does not maintain the opt-in backend setting; reapply the overlay explicitly
after a normal staging deployment if private monitoring is still needed. Do not change the production gate.

## References

- [Spring Boot Actuator: Prometheus metrics](https://docs.spring.io/spring-boot/reference/actuator/metrics.html#actuator.metrics.export.prometheus) — how Actuator exposes Micrometer metrics for scraping.
- [Grafana provisioning](https://grafana.com/docs/grafana/latest/administration/provisioning/) — how Grafana loads data sources and dashboards from configuration files.
- [Caddy active configuration API](https://caddyserver.com/docs/api#get-configpath) — inspect the running route from inside the proxy container.
- [Grafana Explore](https://grafana.com/docs/grafana/latest/visualizations/explore/get-started-with-explore/) — choose a data source and execute PromQL.
- [Prometheus histogram quantiles](https://prometheus.io/docs/prometheus/latest/querying/functions/#histogram_quantile) — bucket aggregation, the `le` label, and estimated percentiles.
