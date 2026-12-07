# Interactive Dashboard

## Objective

Give recruiters and hiring managers a centralized view of recruitment activity, candidate evaluations, and actionable AI-assisted insights.

## Pre-dashboard localization prerequisite

Before dashboard implementation begins, complete the deferred CV-chat localization boundary: return structured
`GROUNDED`, `INSUFFICIENT_EVIDENCE`, and `OUT_OF_SCOPE` outcomes with explicit language metadata; provide deterministic
English, French, and Portuguese application-owned messages; and localize the Angular answer/source/no-citation labels.
Retain the corrected French KLx paraphrase as a multilingual retrieval regression case in the same evaluation slice so
localization does not reintroduce or hide that earlier retrieval-quality failure. This prerequisite does not require
every future dashboard surface to be multilingual, but it prevents the existing chat experience from mixing translated
generated answers with English controlled responses.

## Phase 4A: initial metric contract

The first dashboard shows recruitment records already captured by the application. It does not label
evaluations as applications, infer whether a role is open, or infer a hire from a score.

| Metric | What counts | Drill-down |
| --- | --- | --- |
| Approved jobs | One per saved approved job in the organization. Generated drafts are excluded. This is not a count of open vacancies. | Approved jobs |
| Candidate records | One per persisted candidate in the organization, regardless of how many CV documents or evaluations are associated. This is not a count of unique people across separate candidate records. | Candidate list |
| Candidates with a current evaluation | One distinct candidate with at least one current evaluation for an in-scope job. A current evaluation has no `invalidatedAt`. | Matching candidates and their current evaluations |
| Current candidate–job pairs | One per distinct candidate and job with at least one current evaluation. Use the newest non-invalidated evaluation by creation time, then highest evaluation ID on ties, as the drill-down entry. | Matching candidate–job pairs and representative evaluations |

Use the authenticated organization's scope for every count and drill-down, including linked candidates
and jobs. The initial view is all-time and shows current state, not a reconstruction of past state.
An optional approved-job filter narrows the evaluation metrics only; keep organization totals labeled
as such. Do not offer recruiter, department, or date filters until the affected metrics and their
source fields are specified. Application counts and time-to-fill require explicit application and
hire/closure records and are outside this first contract.

**Worked example.** The organization has two approved jobs and two candidate records. Candidate A
has two current evaluations and one invalidated evaluation for Job X, plus one current evaluation
for Job Y. Candidate B has only an invalidated evaluation for Job X. The cards show **2 approved jobs,
2 candidate records, 1 candidate with a current evaluation, and 2 current candidate–job pairs**.
Filtering to Job X keeps the two organization totals unchanged and shows **1 candidate and 1 pair**;
the Job X drill-down points to Candidate A's newest current evaluation. If all of A's Job X evaluations
are invalidated, that pair disappears on refresh, but A still counts in the unfiltered candidate metric
because the Job Y evaluation is current.

### Initial freshness and performance targets

- Read committed data when the dashboard opens or the recruiter refreshes. Use a 30-second polling
  interval while visible as the initial automatic refresh strategy; pause polling while hidden and
  refresh on return. No streaming infrastructure is required for the first slice.
- Aim for a committed change to appear within **35 seconds** during healthy foreground operation.
  Show the time of the last successful snapshot. If it is more than **60 seconds** old, label it stale;
  preserve the last successful values on refresh failure and do not replace them with zeros.
- Target **under 3 seconds at p95** from dashboard navigation to usable summary cards, measured on
  staging with a representative tenant dataset. Record dataset size and test conditions before
  claiming acceptance. These are implementation targets, not measured results.

### Phase 4B: PostgreSQL query-plan validation

The summary and evaluation drill-down SQL ran on local PostgreSQL 16 against temporary synthetic
tables (10 organizations, 100,000 candidates, 1,000 jobs, and 300,000 evaluations). The tables
contained repeat and invalidated evaluations and were rolled back after testing; no application rows
or indexes were changed. For the measured organization the summary returned 100 jobs, 10,000 candidates,
10,000 evaluated candidates, and 20,000 pairs. The single-job filter kept the first two totals unchanged
and returned 200 evaluated candidates and 200 pairs. Both drill-down groupings reconciled with the summary.

Single observed `EXPLAIN (ANALYZE, BUFFERS)` execution times, rounded to milliseconds:

| Query shape | Primary keys only | With partial evaluation index |
| --- | ---: | ---: |
| Unfiltered summary | 1,738 ms | 395 ms |
| Unfiltered pair drill-down, first 25 | 1,595 ms | 103 ms |
| Single-job summary | 1,315 ms | 197 ms |
| Single-job pair drill-down, first 25 | 1,372 ms | 2 ms |
| Unfiltered candidate drill-down, first 25 | 1,472 ms | Not measured |
| Single-job candidate drill-down, first 25 | 1,234 ms | Not measured |

Without a supporting index, PostgreSQL scanned the evaluation table even for the single-job filter.
The experimental partial index on `(organization_id, job_id, candidate_id) WHERE invalidated_at IS NULL`
changed the evaluation access path to an index scan. For the single-job case it read 300 qualifying
evaluation rows, rather than scanning the full table. This supports evaluating that index for a
migration; it does not establish a production latency target. The two runs used separate temporary
fixtures and SQL literals, not deployed JDBC prepared statements or the complete Flyway schema.
These observations are not end-to-end dashboard latency or percentile measurements.

#### Validate the V11 index on the migrated schema

`V11__index_current_dashboard_evaluations.sql` implements the partial index. With Docker running,
run the following from the backend Maven project:

```powershell
mvn -B -ntp "-Dtest=FlywayMigrationTest,DashboardPostgresTest" test
```

The tests start disposable PostgreSQL 16 containers. The migration test checks the index definition
and Flyway replay. The dashboard test uses the full migrated schema, seeds 100 organizations and
300,000 synthetic evaluations, checks counts through the application JDBC query methods, and collects
plans with bound parameters. Confirm both tests ran with zero skips; Docker-unavailable runs can skip.

In the local run, the selected organization had 100 approved jobs, 1,000 candidates, 1,000 evaluated
candidates, and 2,000 pairs; job 1 had 20 evaluated candidates and 20 pairs. The index appeared in all
six plans. Execution times were 16.5 ms for the unfiltered summary and 7.6 ms for the job-filtered
summary; both filtered drill-downs were under 1 ms. This fixture has fewer rows per organization
than the earlier experiment, so these numbers are not a direct before-and-after comparison.

A reported local rerun on 7 December 2026 also passed on PostgreSQL 16.11:
2 tests ran, with zero failures, errors, or skips. Flyway reached V11 both when upgrading from V7
and when adopting an existing schema. Maven's project-root discovery warning did not prevent
execution. During the adoption test, Flyway intentionally replays migrations over existing schema
objects, so the `already exists, skipping` notices are expected in that test. In particular,
V11's `CREATE INDEX IF NOT EXISTS` leaves the existing index in place. These local results do
not verify staging; confirm Flyway applies V11 there before production promotion.

**Deployment acceptance (7 December 2026):** The reported staging and production backend tags both
matched revision `7fe12044acec8f0b8c23f3fc975e0567e3905185`. Both backends and databases were
healthy, Flyway V11 reported success, and PostgreSQL reported the partial index valid with the
expected columns and `invalidated_at IS NULL` predicate. Protected staging BDD passed before
promotion. These checks verify rollout and index validity, not production query latency.

V11 adds no columns or data backfill. Its standard PostgreSQL index build can block writes to
`candidate_evaluations` until the migration commits. Use the usual staging migration gate and
choose a production rollout window that accounts for the evaluation table size.

#### Read the PostgreSQL diagnostic commands

- `ANALYZE candidate_evaluations;` collects table statistics that PostgreSQL uses to estimate
  how many rows a filter will match. Run it after loading the synthetic fixture so the planner
  has statistics for the data actually under test.
- `EXPLAIN SELECT ...;` shows the chosen execution plan without running the SELECT. The row
  counts and costs are estimates. Check whether the plan uses a sequential scan or an index.
- `EXPLAIN (ANALYZE, BUFFERS) SELECT ...;` executes the query and adds measured timing, actual
  row counts, and buffer activity to the plan. Here `ANALYZE` means run and measure the query,
  not collect table statistics.

Buffers are database pages PostgreSQL accesses during execution. A **hit** means the page was
already in PostgreSQL's buffer cache. A **read** means PostgreSQL loaded it into that cache; it
does not necessarily mean physical disk I/O, because the operating system may have cached it.
These fixtures use temporary tables, so look for `Buffers: local ...` for their table and index
pages. Compare the access path, actual rows and time, and buffer counts together: the plan shows
how PostgreSQL found the rows, while the buffer counts help explain how many pages it touched.

#### Reproduce the synthetic fixture and plan comparison

Run this in `psql` on a local PostgreSQL 16 instance, not staging or production. The fixture
uses only session-local tables and no real candidate data or provider calls. Keep the session open
for plan collection, then run `ROLLBACK;`.

```sql
BEGIN;
SET LOCAL search_path = pg_temp, pg_catalog;
CREATE TEMP TABLE candidates (id bigint PRIMARY KEY, organization_id text NOT NULL, name text);
CREATE TEMP TABLE jobs (id bigint PRIMARY KEY, organization_id text NOT NULL, title text);
CREATE TEMP TABLE candidate_evaluations (
    id bigint PRIMARY KEY, organization_id text NOT NULL, candidate_id bigint NOT NULL,
    job_id bigint NOT NULL, created_at timestamptz, invalidated_at timestamptz
);

-- generate_series emits one integer per row; AS series(n) names that column n.
-- Subtract 1 before integer division so IDs 1–10,000 all map to tenant-0.
INSERT INTO candidates (id, organization_id)
SELECT n, 'tenant-' || ((n - 1) / 10000)
FROM generate_series(1, 100000) AS series(n);

INSERT INTO jobs (id, organization_id)
SELECT n, 'tenant-' || ((n - 1) / 100)
FROM generate_series(1, 1000) AS series(n);

INSERT INTO candidate_evaluations
SELECT (c.id - 1) * 3 + k, c.organization_id, c.id,
       -- Keep both job IDs in the same organization. k=2 picks the next job,
       -- wrapping within the tenant's 100 jobs; k=3 repeats the first job.
       ((c.id - 1) / 10000) * 100
           + ((c.id - 1 + CASE WHEN k = 2 THEN 1 ELSE 0 END) % 100) + 1,
       timestamptz '2026-01-01 00:00Z' + k * interval '1 minute',
       -- Invalidate the repeat evaluation for every fifth candidate.
       CASE WHEN k = 3 AND c.id % 5 = 0 THEN timestamptz '2026-02-01 00:00Z' END
FROM candidates c
CROSS JOIN generate_series(1, 3) AS evaluation_number(k);

ANALYZE candidates;
ANALYZE jobs;
ANALYZE candidate_evaluations;
```

The cross join gives three evaluations per candidate: **100,000 × 3 = 300,000** across all
ten organizations. The measured organization, `tenant-0`, has 30,000 evaluation rows:
28,000 current and 2,000 invalidated. Deduplication yields 20,000 distinct current pairs.

1. Use the queries from
   [`DashboardSummaryQuery`](../backend/src/main/java/com/nevgiu/hrai/dashboard/DashboardSummaryQuery.java),
   substituting `CURRENT_SCOPE` into each query. Use `'tenant-0'` for `:tenant`, and compare
   `NULL::bigint` with `1::bigint` for `:jobId`. For the drill-down use size 25, offset 0,
   and both values of `:onePerCandidate`. Check the totals before prefixing the queries with
   `EXPLAIN (ANALYZE, BUFFERS)`.
2. Roll back, recreate the same fixture in a second session, and add this experimental index on
   the temporary table before collecting the summary and pair drill-down plans:

   ```sql
   CREATE INDEX ON pg_temp.candidate_evaluations (organization_id, job_id, candidate_id)
   WHERE invalidated_at IS NULL;
   ANALYZE pg_temp.candidate_evaluations;
   ```

3. Roll back the second session as well. Compare the evaluation access path and execution time,
   keeping the literal-parameter and synthetic-schema limitations above in mind.

### Phase 4D: summary refresh verification

The Angular dashboard refreshes its summary every 30 seconds in a visible tab and immediately
when the tab becomes visible again. Refreshes do not overlap. The last successful response is
kept on failure for the current filter and marked stale at 60 seconds. Changing jobs drops
the old snapshot so it cannot be mistaken for results under the new filter. Drill-down pages
remain on-demand reads rather than moving underneath a recruiter during polling.

To smoke-test with DevTools open, observe summary requests while the dashboard is visible, switch
tabs for 30 seconds, then return and confirm an immediate request. Block the summary request
after a successful load and click **Refresh counts**: verify that the counts and timestamp remain
visible and a refresh warning appears. Unblock the request, retry, and verify recovery.

Staging smoke checks passed after PR #316: polling paused while hidden and resumed on return;
blocking the summary kept the previous counts and timestamp, and retry recovered after unblocking.

The drill-down response includes candidate name, job title, and the selected evaluation's timestamp.
Display labels are fetched in the same SQL statement after pagination, so there is no request per
row and totals do not change. Missing names or titles fall back to IDs. To smoke-test, open each
evaluation drill-down with and without a job filter and verify the total against its card.
Click **View evaluation** and confirm the candidate workspace opens and expands the matching history entry.

### Phase 4E: first evidence-backed observation

For a selected approved job, **Evaluation coverage** shows organization candidate records without
a current evaluation for that job: candidate records minus candidates with a current evaluation,
using the two counts from the same summary response. An invalidated evaluation does not count
as current. This observation is deterministic: it does not call an AI provider, identify applicants,
rank candidates, or recommend evaluations or hires.

The paginated evidence read is `GET /api/dashboard/unevaluated-candidates?jobId=...&page=0&size=25`.
It uses the same organization and current-evaluation rules. Separate requests reflect committed data
at their respective read times, so totals can change if someone saves or invalidates an evaluation
between reads. To smoke-test, select a job with known current and invalidated evaluations, compare the
observation with its two source cards, and check that the drill-down links lead to the expected candidates.
Switch jobs and verify that the old drill-down closes.

Staging smoke checks passed after PR #319: the coverage count matched the source cards and its
drill-down, invalidated evaluations were handled correctly, and switching jobs cleared the old list.

### Phase 4F: dashboard validation and release

Record the staging backend and frontend revision, test date, browser, and synthetic fixture size
(candidate records, jobs, current and invalidated evaluations). Keep the same fixture and revision
throughout the checks. Do not copy candidate details into the acceptance record.

1. **Reconcile the metrics.** With all jobs selected, verify the four summary counts against the
   fixture. Select a job and verify that the organization totals stay unchanged and the two
   evaluation cards and their drill-downs use the selected job. Check that the coverage count is
   the difference between candidate records and evaluated candidates for that job. Open a row for
   a candidate with multiple evaluations and verify the link expands and scrolls to the exact entry.
2. **Check refresh and failures.** Confirm polling pauses when hidden and refreshes on return.
   Block only the summary request after a successful load. Verify that the cards and last updated
   time remain visible, the failure is announced, and the counts become stale at 60 seconds.
   Unblock and retry; the warning and stale state should clear.
3. **Check accessibility and responsive layout.** Use only the keyboard to select a job, refresh,
   open and close a drill-down, paginate, and follow a candidate link. Check visible focus and that
   a screen reader announces labels, counts, table headers, and loading/error/stale status. Check a
   narrow viewport for readable cards and usable controls; the wider evaluation table can scroll
   within its own container without causing page-wide horizontal overflow.
4. **Measure initial load.** From another route in an already signed-in staging session, capture a
   browser Performance recording as you open Dashboard. Measure from navigation to the first
   rendered frame with all four summary values visible; exclude sign-in and background polling.
   Record at least 30 individual durations in a quiet window under consistent conditions. Separate
   first cold loads from repeat loads; record which cache mode and cohort are used for acceptance.
   Sort the durations and take p95 at rank `ceil(0.95 × N)` (29th for 30 samples). The measured p95
   must be **under 3 seconds**. SQL timings and summary request duration alone do not measure this.
5. **Promote and smoke-test.** Require protected staging BDD for the exact revision and promote
   the same images without rebuilding. In production, verify health, sign-in, dashboard counts,
   job filtering, and a linked evaluation using approved test data. Record the deployed image
   references, staging BDD result, smoke outcomes, measured p95, and any limitations before
   marking 4F complete.

#### Phase 4F acceptance

- **Release revision:** `a552c2e6ba0089a9e0f22c4e0cf25c0a09735fe6`. The reported backend and frontend
  image tags matched this revision in both staging and production.
- **Local regressions:** 167 Angular tests and 11 dashboard backend tests, including PostgreSQL, passed
  without skips on matching application code.
- **Staging:** Manual checks passed for refresh and recovery, keyboard navigation, Windows Narrator,
  and narrow layout. Protected staging BDD was also reported as passing. Earlier staging smoke checks verified metric
  reconciliation, coverage, and exact evaluation navigation. Individual pagination and zero-result
  outcomes were not separately reported for this revision.
- **Initial load:** The 32 reported timings ranged from 60 to 125 ms. Nearest-rank p95
  was 109 ms (rank 31), below the 3,000 ms target in the reported run. Fixture size and cache
  conditions were not supplied, so this is not a production latency claim.
- **Production:** The focused smoke tests passed (manually verified). The reported running images were:
  - Backend: `ghcr.io/nevgiu-ai/hr-ai/hr-ai-backend:a552c2e6ba0089a9e0f22c4e0cf25c0a09735fe6`
  - Frontend: `ghcr.io/nevgiu-ai/hr-ai/hr-ai-frontend:a552c2e6ba0089a9e0f22c4e0cf25c0a09735fe6`

## Required components

### CV evaluation

- Score distribution
- Top-ranked candidates
- Low-confidence or flagged profiles
- Drill-down to candidate and evaluation evidence

### Job postings

- Active roles
- Application counts
- Time-to-fill metrics
- Drill-down to job and candidate pipeline

### Filters

- Job role
- Recruiter
- Department
- Date range

### Insights

- AI-generated observations and recommendations
- Clear links to the underlying jobs, candidates, and metrics
- Visible confidence and limitations

## Implementation steps

1. Define each metric precisely, including time zone, date boundaries, status rules, and data source.
2. Define dashboard API response models separate from persistence entities.
3. Add optimized aggregate queries and database indexes.
4. Implement job, recruiter, department, and date filters consistently across widgets.
5. Add summary cards, score distributions, ranked candidates, flagged profiles, and job overview widgets.
6. Add drill-down navigation to candidate and job detail pages.
7. Choose a near-real-time strategy: polling, server-sent events, or WebSockets.
8. Add loading, empty, partial-data, stale-data, and failure states.
9. Ensure AI insights are derived only from authorized dashboard data and link to supporting metrics.
10. Test query performance with production-like data volumes.
11. Add accessibility testing for keyboard navigation, chart labels, contrast, and screen readers.
12. Measure whether users can find key metrics without training.

## Acceptance criteria

- Initial dashboard load completes in under 3 seconds at the agreed data volume and percentile.
- Filters update all relevant widgets consistently.
- New saved data appears within the agreed freshness window.
- Every chart has a readable non-visual alternative.
- Users can drill from aggregate metrics to the underlying records.
- AI insights state their evidence and do not invent explanations.
- Target: 95% of representative users can locate agreed key metrics without training.
