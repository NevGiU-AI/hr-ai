# Private CV-chat observability in staging

The optional Compose overlay enables Micrometer's Prometheus registry and provisions a Grafana dashboard for
CV-chat stage timings. Normal deployment does not load the overlay; it leaves the registry disabled and exposes
only Actuator health and info. Do not enable the overlay in production.

Prometheus scrapes the backend through an internal Docker network and has no published port. Its scrape requests
only the CV-chat timer family, and ingestion drops all other application series and unreviewed stage/outcome
values. Stored labels are limited to the stage, outcome, histogram boundary, and scrape target labels. No prompts,
CV evidence, candidate IDs, or tenant IDs are exported by these timers. Grafana listens only on the VPS loopback
address. It has no Caddy route; use an authenticated SSH tunnel and Grafana login.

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
3. Validate the merged Compose configuration and start only the required services. This recreates the backend
   with the exporter enabled and may cause a brief API interruption.

```bash
cd /opt/nevgiu/deploy
base=(docker compose --env-file .env --env-file .images.env -f compose.yml)
obs=("${base[@]}" -f compose.observability.yml)
"${obs[@]}" config --quiet
"${obs[@]}" up -d --no-deps backend prometheus grafana
```

## Verify

- Check public health and the public deny boundary again **after** enabling collection. If the public scrape
  status is anything other than HTTP 404, disable the overlay immediately and investigate the proxy setup.
- Run `"${obs[@]}" exec -T prometheus promtool check config /etc/prometheus/prometheus.yml`.
- From your workstation, open an SSH tunnel: `ssh -N -L 3000:127.0.0.1:3000 <staging-ssh-host>`.
  Sign in at `http://localhost:3000` and open **CV chat — staging stage timings**.
- Confirm `up{job="cv-chat-staging"}` is 1. Send a small synthetic benchmark workload; check the count, mean,
  and histogram panels. Verify the only scraped application metric family is the CV-chat timer and its labels
  contain no identifiers or content. Prometheus also generates its own target health series.

The dashboard uses five-minute rates and estimated p95 values from histogram buckets. It shows backend stages,
not end-to-end request percentiles. Nested stages are not additive, sparse traffic makes quantiles noisy, and
`completed` means the operation returned normally, not necessarily that chat produced a grounded answer.
Grafana and Prometheus data live in dedicated volumes. Prometheus retention is bounded by time and size settings.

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
