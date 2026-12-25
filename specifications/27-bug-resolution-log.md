# Bug resolution log

This living document records important defects discovered during local, staging, or production validation and explains
how they were diagnosed and corrected. It complements code comments, pull-request descriptions, and focused incident
documents by preserving the cross-component reasoning that would otherwise be lost after a fix is merged.

Each entry should record observable symptoms, evidence, root cause, user/security impact, correction, regression
coverage, rollout caveats, and environment acceptance. Do not include credentials, cookies, session identifiers,
candidate content, personal data, complete HAR files, or other secrets.

## BUG-001 — Transient deployment failure appeared as a logout

**Discovered:** 23 November 2026  
**Affected surface:** Angular authentication revalidation during staging deployment  
**Correction:** PR #226, commit `6c06829`  
**Status:** corrected and accepted in staging and production

### Symptom

An administrator who had signed in seven minutes earlier was redirected to the login page while the staging deployment
and post-deployment browser BDD workflow were running. Security events showed successful login and logout activity only
for the two dedicated BDD identities. They showed no logout, concurrent-session-limit enforcement, or revocation for
the administrator who was disconnected.

The absence of a logout event was important: the browser had presented an apparent logout, but the application had not
called the logout endpoint for that administrator.

### Evidence and diagnosis

A privacy-minimized HAR review inspected request timestamps, methods, paths, status codes, and loaded JavaScript bundle
names without exposing request headers, cookies, bodies, or user data. The trace showed:

```text
18:47:08  GET /api/auth/me  502
18:47:13  GET /api/auth/me  502
18:47:18  GET /api/auth/me  502
18:47:18  GET /api/auth/me  502
18:47:20  GET /api/auth/me  502
```

The browser had loaded `main-DXJF3NIS.js` immediately before deployment. After deployment, staging served
`main-RH33N3PR.js`. This proved the affected tab was still executing the previous Angular bundle while the backend was
briefly unavailable.

Several initial explanations were rejected:

- normal session expiry was impossible because only seven minutes had passed and staging uses a thirty-minute timeout;
- concurrent-session enforcement was not recorded for the affected identity;
- the BDD logout hook logged out only its dedicated recruiter and administrator sessions;
- GitHub's Playwright browser cannot send a `BroadcastChannel` or `localStorage` logout event to a browser on another
  machine; and
- backend logout invalidates only the requesting Spring Session, not every session with the same role or organization.

### Root cause

Angular route guards call `AuthService.ensureAuthenticated()` before protected navigation. That method requests a CSRF
token when needed and then calls `GET /api/auth/me`. Its former error handler treated every failure as proof that the
session was invalid:

```text
network error, 5xx, or 401
-> clear cached authentication
-> return unauthenticated
-> route guard redirects to login
```

During deployment, the backend replacement briefly produced HTTP 502. The old frontend therefore converted temporary
infrastructure unavailability into a misleading logout even though no logout operation or session-limit action had
occurred.

The five-second session heartbeat was not the source of the redirect. It already ignored temporary `/auth/me` failures.
The defect was specific to guarded navigation through `ensureAuthenticated()`.

### Correction

`AuthService.ensureAuthenticated()` now distinguishes authentication rejection from temporary unavailability:

- HTTP 401 confirms that the session is invalid, so cached authentication is cleared and the guard redirects to login;
- a network, gateway, or other non-401 failure preserves an already confirmed in-memory identity and allows the current
  SPA navigation to continue; and
- when no identity has been confirmed, such as on a cold browser start, a transient failure is propagated rather than
  inventing an authenticated user.

Backend authorization remains authoritative. Preserving a cached SPA identity during a temporary failure does not make
protected data available: every API request still requires a valid server-side Spring Session and role checks.

### Regression coverage

Angular tests now verify that:

- an authenticated user remains cached when `/api/auth/me` returns HTTP 503;
- HTTP 401 clears the cached user and returns an unauthenticated result; and
- HTTP 502 with no cached identity propagates the failure instead of fabricating authentication.

The focused authentication suite passed five tests, the complete Angular suite passed 147 tests, and the production
frontend build completed successfully. Existing unrelated Angular template, Sass deprecation, and bundle-budget
warnings remained unchanged.

### Rollout caveat

An Angular application already open in a browser continues executing the JavaScript bundle it originally loaded. A
deployment cannot replace code inside that running tab. Consequently, the deployment that first installs this fix can
still disconnect a tab running the old bundle if that tab navigates during the backend restart.

After deployment, a hard refresh loads the corrected bundle. The meaningful acceptance test is therefore the *next*
deployment:

1. hard-refresh staging and confirm the browser loaded the current main bundle;
2. sign in and keep a protected page open;
3. perform another staging deployment;
4. navigate between already available protected routes while `/api/auth/me` temporarily returns a network or 5xx
   response;
5. confirm the application does not redirect to login;
6. confirm a genuine HTTP 401 still clears the session and redirects; and
7. confirm no unexpected logout or session-limit audit event is recorded for the human test identity.

### Staging acceptance

The next staging deployment completed the meaningful rollout test on 23 November 2026. The browser was already running
the corrected `main-RH33N3PR.js` bundle and remained on the protected CV ingestion and evaluation page throughout the
backend replacement. A privacy-minimized HAR review recorded this sequence:

```text
19:24:31  GET /api/auth/me  200
19:24:32  GET /api/auth/me  502
19:24:36  GET /api/auth/me  502
19:24:37  GET /api/auth/me  502
19:24:41  GET /api/auth/me  502
19:24:46  GET /api/auth/me  502
19:24:51  GET /api/auth/me  200
19:24:56  GET /api/auth/me  200
```

Candidate and job requests also returned HTTP 502 during the same short outage. Angular displayed its temporary service
unavailability message while preserving the signed-in header and protected page. When the backend recovered,
`/api/auth/me` returned repeated HTTP 200 responses without a new login. No cookies, headers, session identifiers,
request bodies, account addresses, or candidate data were copied from the HAR into this record.

This acceptance confirms the intended separation: transient infrastructure failure may temporarily prevent business
data from loading, but it no longer destroys the browser's confirmed authentication state or masquerades as logout.

### Production acceptance

PRs #225–#228 were promoted together in release `v0.48.0` at main revision `a882042` on 23 November 2026. Focused
production tests passed for the BDD session-cleanup correction and transient authentication-revalidation behavior. The
dedicated BDD identities retained explicit best-effort logout, while the application continued to distinguish genuine
authentication rejection from temporary service unavailability. No rollback was required.

### Prevention rule

Client authentication code must distinguish **invalid authentication** from **authentication service unavailability**.
Only an authoritative rejection such as HTTP 401 may be interpreted as logout. Network and 5xx failures require retry
or temporary-unavailability behavior and must not silently destroy locally cached session state.

## BUG-002 — Source-version precision mismatch rejects current CV chunks

- **Discovered:** 1 December 2026
- **Affected surface:** Semantic evidence retrieval in a disposable local benchmark deployment
- **Correction:** PR #282
- **Status:** manual reprocessing accepted locally; scheduled recovery not verified live; no production impact established

### Symptom and diagnosis

A job-relevant question returned `INSUFFICIENT_EVIDENCE` with no citations, despite 12 indexed chunks and
semantic matches above the configured similarity threshold. The retrieved chunks' source version was
nine nanoseconds later than the current document version read back from PostgreSQL. The chunk version
preserved nanosecond precision; the persisted document timestamp had microsecond precision.

Evidence retrieval compares these versions using exact `Instant` equality to prevent exposing stale chunks
after reprocessing. The mismatch rejected every match as stale before answer generation. The SQL lookup
had already completed, so the isolated measurement remains valid as a retrieval-only exercise.

### Correction and regression coverage

The fix assigns microsecond precision to new import and reprocessing timestamps before persistence and
keeps exact evidence-version checks. Reconciliation treats legacy sub-microsecond chunk versions as stale
even when a PostgreSQL cast would round them to the stored document version. The next enabled reconciliation
can rebuild them from the current source; no migration is required. Existing stale chunks remain ineligible
until replaced.

The PostgreSQL regression checks the timestamp round trip and verifies that reconciliation selects the
mismatched legacy index but no longer selects it after replacement. The evidence regression still checks
that a genuinely stale match cannot supply a citation.

### Local acceptance

After rebuilding the disposable backend with PR #282, the affected CV still returned
`INSUFFICIENT_EVIDENCE` before its existing index was rebuilt. Manual reprocessing then restored a grounded
answer with a CV citation. This validates immediate recovery by reprocessing. The PostgreSQL regression verifies
that reconciliation detects the mismatched legacy index, but no scheduled rebuild was observed in the live test.

## BUG-003 — Missing API prefix caused an empty 404 in staging BDD

- **Discovered:** 2 December 2026
- **Affected surface:** GitHub Actions staging BDD, CV-chat owner-isolation scenario
- **Status:** Corrected in the GitHub staging environment; CI rerun passed

### Symptom and diagnosis

The browser created the recruiter's conversation, but the CI administrator lookup returned HTTP 404 with
no content type and an empty body instead of the expected JSON 404. The same scenario passed locally
against staging. Adding a recruiter lookup immediately before the administrator request showed that the
recruiter also received the empty 404. The administrator request never ran in that diagnostic run, so
the 404 did not prove that the backend had enforced ownership.

The GitHub staging environment's `BDD_API_URL` was missing `/api`. Playwright's direct BDD requests
append `/chat/conversations/{id}` to that variable, so CI sent the request outside Caddy's `/api/*`
allowlist and got the proxy's empty fallback 404. The browser used the frontend's separate API
configuration, which is why conversation creation still worked. A local shell and GitHub Actions
read their own environment variables; targeting the same staging host does not guarantee they use
the same API base path. The diagnostics initially printed the correct host and a fixed route template,
not the actual configured path, so the template did not confirm that CI sent `/api`. No evidence linked
the failure to benchmarking.

### Correction and prevention

Set `BDD_API_URL` in GitHub **Settings → Environments → staging** to
`https://staging-api.hr.nevgiuai.com/api`. The GitHub Actions rerun passed after the configuration
change. No application or proxy change was needed.

When diagnosing a local/CI mismatch, compare the API base **including its path**, not just the host.
Keep the positive control (recruiter must get HTTP 200 on the same conversation) and the negative
control (administrator must get the backend's JSON 404 with no conversation metadata). An empty
proxy 404 alone must not count as an ownership denial.

## BUG-004 — Staging image pull failed because the VPS disk was full

The [staging deployment job](https://github.com/NevGiU-AI/hr-ai/actions/runs/48089439897/job/147559418854)
for revision `5860db20de61a238f7cc7bd894a7fba5aeee39e9` failed while Docker wrote an image layer to
containerd: `no space left on device`. The pull happens before the deploy script switches the active image
manifest. Backend and frontend revision `2542d14` remained healthy; the saved rollback was `5427278`.
The failure did not reach application startup and was not an OpenAPI failure.

### Diagnosis and mitigation

- `df -h /var/lib/containerd` showed 153 MB free on the 72 GB root filesystem; `df -i` showed only
  5% inode use. Disk blocks, not inodes, were exhausted.
- `docker system df` reported 701 images. The deploy account lacked sudo access for directory-level
  inspection. `docker system df -v` supplied image references, container counts, and reported unique sizes.
- Removing the oldest unused tags increased free space only to 294 MB. Reported image sizes include
  shared layers and do not predict how much space removal will free. Targeted batches of unused backend
  images then raised available space to 2.3 GB, 3.3 GB, and finally 4.3 GB.
- Before removing local tags, check all containers and both `.images.env` and `.images.env.previous`.
  Preserve their images and all volumes. Do not force removal or delete files inside containerd directly.

After cleanup brought free space to 4.3 GB, the staging deployment retry was reported successful.
The host was still 95% full immediately before the retry.

### Recurrence — image downloaded but could not be unpacked

A [later staging deployment](https://github.com/NevGiU-AI/hr-ai/actions/runs/48168162292/job/147840253290)
for revision `ac207dacad71dde554e55404ebc548dae7c471ce` downloaded the image layer but failed with
`no space left on device` while extracting `/app/app.jar` into a containerd overlay snapshot.
The new backend did not start. Both services were still healthy on `f55985b`; the saved rollback
revision was `edd79fa`. These replaced the protected revisions from the first incident, so the old
cleanup list could not be reused without checking the current deployment manifests and container list.

The root filesystem had 252 MB available. Two batches of six unused local backend images increased
available space to 2.3 GB and then 4.2 GB. The active and rollback images and all volumes were left
untouched. The retry was reported successful. Disk usage was still 95% immediately before the retry;
post-deployment free space was not recorded. A pull can need space for both the downloaded layer and
its unpacked contents, so a completed download is not proof that the filesystem has enough headroom.

### Prevention and staging verification — PR #353

[PR #353](https://github.com/NevGiU-AI/hr-ai/pull/353) added a staging-only pre-pull check: both Docker
storage paths must have at least 4 GiB available before either application image is pulled. It also
added a manual cleanup command that previews explicit local tags by default and protects images used
by running or stopped containers and by the active and rollback manifests. Cleanup does not touch
containers, volumes, or registry images. Production deployment behavior is unchanged.

Before deploying, targeted cleanup brought staging to 6,558,704 KiB available (6.25 GiB). Both
`/var/lib/docker` and `/var/lib/containerd` were on `/dev/sda1`; these were two readings of the same
free space, not separate pools. The staging deployment succeeded. The manual verification confirmed
that an eligible old tag could be previewed, the active backend tag was refused, and post-deployment
free space passed the check. The exact post-deployment value was not recorded. No images were deleted
during verification.

The [roadmap follow-up](06-implementation-roadmap.md#post-refresh-staging-image-retention) is complete.
The 4 GiB floor is a buffer, not a guarantee that every pull will fit. Use measured filesystem free
space after cleanup rather than summing Docker's reported image sizes.

## BUG-005 — JUnit display names fell back to Java method names

### Symptoms and diagnosis

On JUnit Jupiter `6.0.3` with Pioneer `2.3.0`, `DashboardSummaryQueryTest` passed, but IntelliJ
showed the Java method name instead of a readable phrase. The JUnit run used Java 21 and the
`hr-ai-recruitment` module classpath, and the test resources root was configured correctly.
Looking at the IDE tree alone could not tell us whether JUnit generated the phrase.

We temporarily injected `TestInfo` into the test and printed `getDisplayName()`. JUnit returned
`countsDistinctCurrentPairsWithoutChangingOrganizationTotalsWhenFiltered(TestInfo)`.
The runtime classloader found exactly one `junit-platform.properties`, under
`backend/target/test-classes`, and the copied file contained the expected generator setting.
The `(TestInfo)` suffix came from the temporary parameter. The diagnostic parameter and prints
were removed after the investigation.

The method signatures in the installed JARs explained the fallback: Pioneer `2.3.0` overrides
the two-argument `generateDisplayNameForMethod` method, but JUnit 6 calls the three-argument
overload. An overload is a different Java signature, so the call landed on the inherited
`DisplayNameGenerator.Standard` implementation, which keeps the Java method name and includes
the parameter signature. This was a naming issue, not a test execution failure.

### Fix and reporting behavior

- [JUnit Pioneer PR #844](https://github.com/junit-pioneer/junit-pioneer/pull/844/changes) adds the
  matching override, released in [`3.0.0-RC1`](https://github.com/junit-pioneer/junit-pioneer/releases/tag/v3.0.0-RC1).
  An override run confirmed that the RC restored the readable `TestInfo` name before we pinned
  it as a test dependency, without changing HR AI's JUnit version.
- The Maven XML still showed the raw method name after name generation was fixed. JUnit
  generates the name; Surefire decides which name to serialize. We configured
  `JUnit5Xml30StatelessReporter` and made `usePhrasedTestCaseMethodName` opt-in. The reporter's
  `junit5` package name is historical and does not select the JUnit version. Surefire `3.5.6`
  is inherited from Spring Boot `4.1.2`, so the backend does not pin it separately.
- The default keeps Java method names in XML for local and CI consumers. Enabling the option
  changes only the XML testcase name, not suite names, filenames, terminal output, or which
  tests run. The same Maven flag works in CI; existing workflows do not opt in.
  See the [Surefire reporting docs](https://maven.apache.org/surefire-archives/surefire-3.5.6/maven-surefire-plugin/examples/junit-platform.html#surefire-extensions-and-reports-configuration-for-displayname).

### Reproduce and verify

From the repository root in PowerShell, run one command at a time:

```powershell
mvn -f backend/pom.xml '-Dtest=DashboardSummaryQueryTest' test
mvn -f backend/pom.xml '-Dtest=DashboardSummaryQueryTest' '-Dtest.reports.phrased-names=true' test
```

After each run, inspect the `<testcase name="…">` attribute in
`backend/target/surefire-reports/TEST-com.nevgiu.hrai.dashboard.DashboardSummaryQueryTest.xml`.
The next run replaces the report. The default name was
`countsDistinctCurrentPairsWithoutChangingOrganizationTotalsWhenFiltered`; the opt-in name was
`Counts distinct current pairs without changing organization totals when filtered`.
A readable string in stdout does not prove that the name attribute changed.

Both focused reporting runs passed. With the RC and phrased XML enabled, the full backend run
found 475 tests with zero failures and zero errors. It skipped 23 tests, including nine PostgreSQL
integration tests while Docker was unavailable. All nine passed when rerun after Docker started:
461 passed across the two runs, with 14 opt-in provider and browser-recording tests not run.

