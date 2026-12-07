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
Validate the migration and review plans with the real schema before rollout. These observations are
not end-to-end dashboard latency or percentile measurements.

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
