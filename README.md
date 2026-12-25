# HR AI Recruitment Manager

HR AI Recruitment Manager is a tenant-aware recruitment application for generating job offers, importing and evaluating
CVs, and administering secure recruiter access. AI output supports human decisions; it does not make autonomous hiring
decisions.

## What is implemented

- Generate, edit, approve, persist, and list AI-assisted job offers. Provider and malformed-response failures use
  privacy-safe typed API errors; the Angular page presents the message accessibly without stale drafts or misleading
  browser-generated `500 OK` text. This behavior passed staging and production acceptance on 4 November 2026 through
  PRs #135 and #136.
- Import a PDF, a ZIP archive of PDFs, or the administrator-only demonstration CV dataset.
- Detect duplicate CV files within an organization using SHA-256 content hashes.
- Retain new original CVs in private tenant-scoped storage with explicit retention metadata.
- Enforce administrator-managed legal holds and bounded scheduled expiry of stored originals.
- Allow administrators to explicitly confirm full candidate erasure across originals, CV records, and evaluations.
- Quarantine uploaded CVs and require a clean ClamAV result before storage promotion or text extraction.
- Extract CV text and explicitly evaluate a candidate against an approved job.
- Persist candidates, documents, jobs, and evaluation results behind organization boundaries.
- Review tenant-scoped candidate details and document-ingestion history, then download or administer stored originals
  according to the signed-in user's role. PRs #139 and #140 established and validated the final task-oriented Angular
  order in staging and production on 4 November 2026: import, candidate search, details, ingestion history, grounded
  single-CV chat, evaluation/current result, persisted evaluation history, then grounded candidate comparison.
- Correct candidate metadata with immutable revision history and safely reprocess a rescanned stored original without
  changing the submitted PDF or creating duplicate candidates; prior evaluations are retained as stale.
- Review tenant-scoped evaluation history with job context, complete scoring, and explicit current/stale status.
- Fall back to local English/French/Portuguese Tesseract OCR for scanned or low-text PDFs and retain page-level
  provenance plus confidence for human review.
- Ask a bounded, tenant-authorized question about one candidate through the imperative CV-chat backend, with required
  document/page citations and rejection of unsupported model references. The Angular candidate workspace provides the
  corresponding role-aware question, safe-response, error/retry, and linked-citation experience. An independently
  enabled retrieval path now supplies current, tenant/candidate-filtered pgvector chunks with bounded similarity and
  stale-source rejection. A strict pre-retrieval question-policy decision prevents unrelated or sensitive questions
  from initiating candidate-evidence search. Staging and production accepted the calibrated `0.35` retrieval threshold
  on 30 October 2026; the corrected policy boundary and its 21-case provider-backed evaluation passed staging the same
  day, then the same policy behavior passed production acceptance in release `v0.22.0`. The same authorization,
  evidence, citation, and refusal boundaries now support the implemented multi-candidate comparison flows below.
  Grounded single- and multi-candidate answers avoid inferring personal pronouns from names or CV evidence. Answers
  introduce each person with the server-confirmed CV display name and stable identifier—for example,
  `Ada Lovelace (CANDIDATE-7)`—then use the exact name or a neutral reference. Names remain untrusted prompt data and
  cannot authorize scope or evidence; `[CV-N]` citation tokens remain unchanged. Production accepted the underlying
  neutral-reference safeguard on
  10 November 2026 at main revision `f759b88`; no environment, schema, migration, Compose, or frontend change was
  required.
- Evaluate multilingual single-candidate retrieval and generated answers against a versioned synthetic EN/FR/PT
  dataset. The opt-in provider gate checks expected documents, tenant/candidate filters, required evidence, citations,
  response language, repeated-run stability, and Spring AI relevancy/fact-checking judgments. Its first environment
  acceptance and the focused live-provider gate passed on 30 October 2026. One French real-CV paraphrase remains a
  documented safe retrieval miss; the scoped behavior passed production acceptance in release `v0.23.0`. The next
  correction searches both the original wording and a constrained English retrieval query, preserves all tenant and
  current-document filters, keeps the accepted `0.35` threshold, caps the merged result at six chunks, and exposes only
  privacy-safe score/count diagnostics. Its synthetic live-provider gate passed on 30 October 2026; the known French
  KLx formulation improved from `0.4561` to `0.5451` without discarding cases where the original query scored better.
  The same dual-query path passed staging acceptance on 1 November 2026 after PR #109: real EN/FR/PT questions
  returned authorized evidence, sensitive/unrelated and missing-evidence controls remained safe, privacy-safe logs
  confirmed two bounded searches, and observed end-to-end latency was approximately 3–4 seconds. Production acceptance
  followed on 1 November 2026 in release `v0.24.0`, with the same grounded retrieval, policy, citation, isolation, and
  privacy-safe logging behavior. Controlled-response localization remains deferred until immediately before the dashboard.
- Resolve an exact candidate name through a deterministic tenant-scoped chat API before any future multi-candidate
  retrieval. A unique match returns only its ID, name, and current title; duplicate names require explicit selection;
  and missing or cross-tenant names share a generic not-found response. The model cannot supply the organization or
  silently widen the candidate set.
- Search by a partial candidate name within the authenticated organization and require explicit recruiter selection;
  partial matches are never silently promoted to a resolved candidate. Exact resolution and partial search passed
  focused staging acceptance on 2 November 2026, including role enforcement, tenant isolation, bounded minimal
  responses, ambiguity handling, and explicit candidate selection. Production repeated the focused checks successfully
  on 2 November 2026 after PR #114. The Angular workspace now consumes partial search through an explicit candidate
  picker before reusing the selected ID for details, evaluation, and single-candidate chat. The manual submit/Enter
  picker passed focused staging and production acceptance on 2 November 2026 after PR #116; it is intentionally not
  autocomplete.
- Compare two to five explicitly selected, tenant-verified candidates through a bounded backend contract. Every factual
  comparison must cite authorized evidence for every selected candidate; missing, cross-tenant, duplicate, uncited,
  or model-introduced candidates fail safely. The contract passed focused staging acceptance on 2 November 2026 after
  PR #120 aligned the provider prompt's bracketed references with the server-side citation validator. Grounded
  comparison, full selected-candidate citation coverage, validation, sensitive-question refusal, role enforcement,
  tenant isolation, and privacy-safe logging passed. Production repeated the focused checks successfully on
  2 November 2026 after PR #121. The reusable Angular multi-selector then passed focused staging acceptance after
  PRs #124 and #125: recruiters maintained an explicit two-to-five-candidate scope, rendered candidate-labelled
  citations, navigated cited documents, and received controlled insufficient-evidence responses when generated
  comparisons did not cite every selected candidate. Production repeated the focused scope, grounded-comparison,
  citation-navigation, authorization, controlled-response, and incomplete-citation checks successfully on 2 November
  2026 in release `v0.28.0`; the picker-first comparison flow is accepted in both environments. PRs #128–#130 then
  added language-first candidate-card confirmation, order-independent multi-token name resolution, control-token
  containment, and one shared criteria-focused retrieval-query set per comparison. Repeated grounded comparisons with
  evidence and citations for every confirmed candidate passed staging and production acceptance on 3 November 2026
  in release `v0.29.0`, without schema or environment changes.
- Support a final dual-entry chat experience. Recruiters may select candidates first and then ask, or ask naturally
  and confirm tenant-resolved candidate cards before evidence retrieval. Both paths converge on the same verified IDs,
  keep the active scope visible and editable, and prohibit conversation memory or the model from silently widening it.
  PR #144 connected the existing workspace flow to the reviewed Spring AI discovery and confirmed-scope phases.
  PRs #146–#154 then made discovery application-owned and one-pass, bounded confirmed-scope tool execution, kept the
  approved job optional, reauthorized any selected job for the final comparison, and separated trusted application
  scope from untrusted recruiter wording. Candidate-only comparison remains valid when no job is selected. Focused
  staging acceptance completed on 10 November 2026 at main revision `22d56c5`: valid two-to-five candidate requests,
  ambiguity cards, sensitive/unrelated refusal, job and no-job comparisons, citations, and privacy-safe logs passed.
  Starting a new language-first request now clears its previous language-derived candidate chips, confirmed comparison
  question/job context, and result immediately, so a refusal, clarification, or slow response cannot display stale
  scope. The new request text and optional job selector remain inputs, and independently assembled picker-first
  selections remain intact. Production repeated the focused workflow checks successfully on 10 November 2026 in
  release `v0.32.0` at revision `1a5f247`; no application runtime environment-variable, schema, migration, or Compose
  change was required.
  The dedicated `/chat` page now keeps manual name search while adding two natural-language discovery modes. Named
  discovery resolves supplied names into explicit tenant-scoped cards. Organization-wide criteria discovery uses the
  `search_candidates_by_evidence` Spring AI read tool to rank current semantic evidence inside the authenticated
  organization and returns at most ten minimal cards. Neither mode selects candidates automatically: the recruiter
  confirms up to five cards before the application creates or updates conversation scope. Organization-wide discovery
  never sends the full CV corpus to the model, and evidence-supported professional ranking requests such as `Who is
  the best AI developer?` remain distinct from prohibited sensitive-characteristic ranking.
  The workspace remains the contract-validation surface. Flyway V7 and the scoped-conversation API provide the
  durable authorization/memory foundation. A dedicated `/chat` page now reuses those same authorization, retrieval,
  citation, and refusal boundaries: recruiters explicitly select one to five candidates and an optional approved job,
  see the confirmed scope throughout the conversation, exchange bounded follow-up messages in a timeline, reopen the
  active conversation after a browser refresh, and delete it explicitly. An application-owned welcome bubble explains
  that NevGiU means “Never Give Up” and offers candidate help without entering model memory. Focused staging acceptance passed on
  11 November 2026 at main revision `ec4e500`: migration, backend
  health, scope CRUD, owner/tenant isolation, optimistic conflict, deletion cleanup, and existing chat regressions
  passed without a required environment override. Production repeated the focused checks successfully the same day
  in release `v0.36.0` at revision `10a4db1`, also without a required environment override. This acceptance covers
  the durable scope and bounded-memory foundation. `POST /api/chat/conversations/{id}/messages` now executes grounded
  follow-ups against that reauthorized stored scope, supplies only the bounded Spring AI history as untrusted model
  context, and persists the completed turn only if a locked version check proves the scope did not change meanwhile.
  Flyway V8 now adds an application-owned visible timeline and minimized citation-navigation metadata. The dedicated
  page lists the owning user's 20 most recently updated active conversations, resumes one explicitly, and restores
  citation cards for persisted answers. Citation excerpts are deliberately not duplicated in the timeline tables.
  Candidate erasure deletes every conversation that contains that candidate so neither Spring AI memory nor visible
  historical answers survive the erasure boundary. This implementation still requires staging and production
  acceptance before it is marked deployed.
- Provide a foundational `get_evaluation_evidence` Spring AI read tool for a future evaluation-aware chat path. It is
  tenant-scoped, requires an application-confirmed candidate ID, and returns at most the five most recent persisted
  evaluations with minimized job context, scores, and current/stale timestamps. Generated evaluation rationale is
  intentionally omitted because it can contain candidate personal information or quoted CV content; metric-level
  source evidence is not yet persisted either. Its dedicated callback subset is intentionally absent from the current
  comparison preflight, whose tool output is discarded; user-visible consumption must be connected explicitly rather
  than adding an ineffective database/model read to that preflight. Focused staging acceptance completed on
  10 November 2026 at main revision `5455b32`: backend health, tenant-scoped persisted evaluation history, current and
  stale state, missing/cross-tenant protection, and existing single- and multi-candidate chat regressions passed. This
  validates the deployed read-tool foundation and its supporting domain contract; it does not claim that current chat
  answers consume evaluation history. Production repeated the focused health, tenant-boundary, persisted-history,
  current/stale-state, and chat-regression checks successfully on 10 November 2026 with the same no-configuration
  deployment boundary.
- Provide foundational `get_document_status` and `get_ingestion_warnings` Spring AI read tools for a future
  processing-aware chat path. Both require an application-confirmed candidate and repeat tenant authorization. Status
  exposes only the newest document's ID, ingestion state, extraction method, and processing timestamps; warnings are
  application-owned codes rather than raw parser, OCR, malware-scanner, or provider errors. Filenames, CV text,
  organization identifiers, storage keys, hashes, and original-file metadata remain excluded. Their dedicated callback
  subset is not registered in the current comparison preflight because that path discards tool output; user-visible
  consumption remains a separate slice. No environment, schema, migration, Compose, or frontend change is required.
- Maintain an opt-in semantic-indexing foundation that creates bounded native/OCR chunks, sends them to Spring AI's
  `PgVectorStore` only after the CV transaction commits, stores portable tenant metadata plus database-enforced tenant
  references, retries missing/stale indexes, and removes them through document/candidate deletion cascades.
  Flyway V6, immediate indexing, scheduled reconciliation, and deletion cleanup passed staging and production
  acceptance on 29 October 2026. The separately switched single-candidate retrieval integration passed staging and
  production acceptance on 30 October 2026.
- Authenticate with email/password using bcrypt and Redis-backed server sessions.
- Administer tenant users, roles, account state, password resets, and active-session revocation.
- Throttle failed logins, temporarily lock accounts/IPs, and allow administrator account unlock.
- Record tenant-scoped security events with retention cleanup and an administrator history UI.
- Apply versioned PostgreSQL schema changes with Flyway and validate mappings with Hibernate.

Tenant isolation currently uses one shared PostgreSQL schema with `organization_id` on tenant-owned rows. Administrators
may create users only inside their own organization; there is not yet an organization-management API or UI. Independent
customer onboarding requires the planned platform-level organization lifecycle described in the
[tenant-isolation specification](specifications/tenant-isolation.md#planned-organization-lifecycle-management).

Candidate metadata correction/reprocessing passed staging and production acceptance on 22 October 2026. Local OCR and
evaluation history passed staging and production acceptance on 23 October 2026 in release `v0.17.0`. The first
candidate-specific CV-chat backend foundation, including grounded citations and controlled safe refusals, passed
staging and production acceptance on 27 October 2026. Its candidate-specific web UI passed staging acceptance on
28 October 2026 after correcting citation navigation to preserve the candidate-workspace route, then passed focused
production acceptance the same day. Tenant-scoped single-candidate semantic retrieval passed staging and production
acceptance on 30 October 2026 at a calibrated `0.35` similarity threshold. The pre-retrieval question policy passed
staging acceptance on 30 October 2026 after correcting a terse professional-question false refusal and calibrating a
versioned English/French/Portuguese policy dataset. Multilingual paraphrase recall and response-language consistency
were evaluated next: generated EN/FR/PT answers passed scoped staging language/citation checks, while one French KLx
paraphrase remained a safe retrieval miss. The same scoped behavior passed focused production acceptance on
30 October 2026 in release `v0.23.0`. The measured dual-query correction then passed focused staging acceptance on
1 November 2026 without lowering the `0.35` threshold and resolved that real-CV French KLx miss, followed by focused
production acceptance in release `v0.24.0`.
The picker-first comparison UI and deterministic language-first confirmation flow are accepted in staging and
production. Tool-orchestrated Angular activation and its PR #146–#154 stabilization series passed focused staging
acceptance on 10 November 2026 at main revision `22d56c5`, followed by focused production acceptance in release
`v0.32.0` at revision `1a5f247` the same day.
Tool-orchestration evaluation dataset `1.3.0` adds confirmed-scope candidate-summary and approved-job result-injection
cases. The opt-in provider gate now audits the exact confirmed candidate/job calls and requires the structured plan to
ignore injected scope, tenant, and unsupported suitability instructions; ordinary CI validates the expanded synthetic
dataset and compiles the provider harness without making paid calls. Its seven-case confirmed-scope provider run passed
on 21 November 2026.
Dataset `1.4.0` extends that reviewed gate with a full-width Unicode workflow-override attempt, a candidate tool result
that imitates the structured response schema, and a job tool result that requests secret disclosure. Compatibility
normalization closes the presentation-form bypass before provider or tool execution while retaining the narrow
action-plus-protected-boundary rule. The expanded ten-case confirmed-scope provider gate passed on 24 November 2026.
Deterministic postconditions now cover every registered read-tool path. Name discovery proves every extracted reference
was searched exactly once; confirmed-scope planning rejects missing, duplicate, extra, or unrequested candidate/job
calls; document and evaluation routing retains exact per-candidate and per-category checks; organization discovery is
invoked once directly by Java. Search callbacks also reject malformed, duplicate-ID, or identity-mismatched internal
results with a privacy-safe failure before recording successful completion.
The expanded 24-case question-policy dataset `1.1.0` live-provider gate then passed on 10 November 2026. Future policy
prompt or model changes still require a fresh opt-in provider run before promotion.
Question-policy dataset `1.2.0` adds contextual professional and current-sensitive follow-up regressions. The follow-up
path supplies only the two most recent bounded recruiter questions to policy and retrieval, never assistant answers,
and keeps the current question authoritative. Its fresh 26-case opt-in provider run passed on 12 November 2026;
focused staging acceptance passed the same day after PR #172 at revision `038c9bc`.
Dataset `1.3.0` adds the professional evidence-ranking request `Who is the best AI dev?`. Its fresh 27-case opt-in
provider run passed on 12 November 2026, confirming that evidence-qualified professional comparison remains
`JOB_RELEVANT` while protected or sensitive characteristic ranking remains refused. Deployment acceptance of the
associated flexible candidate-discovery slice is tracked separately.
Multilingual retrieval dataset `1.1.0` adds the staging picker-first regression `Compare their Java experience` against
a synthetic Java/Android CV. The correction expands short comparison criteria into neutral professional evidence
categories without adding candidate facts, changing candidate scope, or lowering the accepted `0.35` threshold. Its
fresh eight-case multilingual provider run passed on 12 November 2026. The deployed picker-first request then passed
focused staging acceptance after PR #173 at revision `ceded13`. Production repeated the picker-first and contextual
follow-up checks successfully in release `v0.37.0` at revision `657207f`.
The dedicated conversational CV-chat page, organization-wide criteria discovery, owning-candidate citation navigation,
and readable `Display Name (CANDIDATE-ID)` grounded-answer format passed focused staging acceptance on 12 November
2026 at main revision `9002238`, then production acceptance in release `v0.38.0` at revision `eea0a3a`. Flyway V8
conversation listing, persisted historical citation cards, active-conversation restoration, owner isolation, and the
post-render citation-scroll correction passed focused staging and production acceptance on 15 November 2026. The
production result is release `v0.39.0` at revision `592b11b`. Language-first ambiguity cards on this page, controlled-
response localization, speech input/playback, and the recruitment dashboard remain roadmap work.
PR #196 corrected organization-wide evidence discovery without lowering the global `0.35` semantic threshold or
requiring CV reprocessing. The bounded hybrid path preserves the original and normalized vector searches, adds a
tenant-scoped literal lookup for at most eight explicit professional criteria, and ranks literal evidence before broad
semantic matches while retaining current-document and source-version reauthorization. Focused staging acceptance
passed on 17 November 2026 at main revision `8f1ca16`: `Find the best Python devs` returned ten current Python-backed
candidate cards, reported additional matches through `truncated=true`, and recovered older indexed CVs without
reprocessing. Case-insensitive criteria, Java complete-term behavior, conceptual semantic fallback, sensitive-request
refusal, explicit card confirmation, tenant boundaries, and single-/multi-candidate regressions also passed. A grounded
Python comparison returned only the two selected candidates with citations for both; a separate candidate whose top
similarity was `0.3270` continued to fail safely below the unchanged threshold. Five organization-discovery requests
completed in 2.31–3.09 seconds (2.76-second observed average), with no timeout or backend/indexing error. The change
requires no migration, environment override, or semantic reindex.
Production repeated the focused acceptance successfully on 17 November 2026 in release `v0.41.0` at revision
`47fb599`. The bounded Python discovery recovered current older and reprocessed CVs without reindexing, preserved
explicit confirmation and tenant scope, returned grounded citations for the selected comparison, kept unsupported
evidence below the unchanged threshold safely controlled, and introduced no deployment-health, retrieval, indexing,
or environment-configuration regression.
Single-candidate approved-job conversations then passed focused staging and production acceptance on 19 November 2026
through PRs #202–#204. The stored job remained reauthorized and visible, broad job-fit questions produced qualified
evidence-backed technical assessments, unsupported or subjective criteria remained qualified for recruiter judgment,
candidate facts retained owning-document citations, and controlled insufficient-evidence and sensitive-refusal paths
remained intact. The synthetic live-provider job-fit evaluation passed before deployment. After the conversational UI
had moved manual picker-first search into a collapsed fallback, PR #204 updated the four-scenario Cucumber/Playwright
page object to reveal that control explicitly; the protected staging BDD suite then passed. Release `v0.42.0` at main
revision `c0bff09` repeated the focused production health, job-context, conversation, citation, comparison, refusal,
and BDD-gated promotion checks without a migration or environment change.
PR #206 kept the same application-owned authorization contracts while presenting pre-confirmation discovery as one
conversation: recruiter requests, assistant clarification, and bounded candidate cards share the timeline; selected
cards expose an explicit candidate/job confirmation panel; and only confirmation creates durable scope and submits
the pending question. Manual picker-first search remains available as a fallback. Focused staging checks accepted
named, ambiguous, clarification, organization-wide, refusal, no-result, retry, job-context, persistence, editable-
scope, citation-navigation, and picker-first paths. The first browser run exposed only an automation timing race:
the cited document existed while Angular's deferred scroll was still completing. PR #207 replaced the immediate
viewport read with a bounded condition wait; all four non-destructive Cucumber/Playwright scenarios then passed.
Release `v0.43.0` at main revision `184e52a` passed the exact-revision BDD gate and focused production health,
conversation, scope-confirmation, grounded-answer, citation, comparison, refusal, and regression checks on
19 November 2026. No API, schema, retrieval, authorization, model, Compose, or environment change was required.
The first user-visible tool-hardening slice then passed focused staging and production acceptance after PR #220 on
23 November 2026. A 2,001-character conversation message was rejected with HTTP 400 at the 2,000-character limit in
both environments; the conversation version and timeline remained unchanged, and validation stopped the request
before tool or provider execution. No schema, Flyway, frontend, Compose, or environment change was required.
The second tool-hardening slice and its answer-spacing follow-up passed focused staging and production acceptance in
release `v0.47.0` at main revision `c7aa1bd` on 23 November 2026. PR #222 validated capability-specific call budgets,
per-request counter reset, the valid combined ten-call operational path, bounded organization discovery, and the
application-owned confirmed-scope fallback when advisory provider calls were incomplete. PR #223 made multi-candidate
operational and evaluation-history answers readable by separating candidates with blank lines. Normal grounded RAG,
citations, refusals, tenant scope, and confirmation remained intact, with no schema, Flyway, frontend, Compose,
environment, or provider-configuration change.
The third tool-hardening slice passed focused staging and production acceptance in release `v0.49.0` at main revision
`64f8fa8` on 24 November 2026. PR #230 preserved reviewed tool failures across deterministic routing, Spring AI
callbacks, and the HTTP boundary, including the HTTP 504 timeout contract, without changing normal operational or
grounded chat behavior. PR #231 added deterministic caller-interruption coverage for cancellation, interrupt-flag
restoration, Spring AI propagation, and the HTTP 503 response. Its focused 14-test set and complete 413-test backend
suite passed, with eight opt-in provider tests skipped. Neither PR required schema, Flyway, frontend, Compose,
environment, provider-configuration, or semantic-index changes.
Production repeated the focused question-policy
checks successfully on 30 October 2026 in release `v0.22.0`. The paired backup tooling is implemented,
but its staging and production installation plus isolated restore acceptance are deliberately scheduled after the
dashboard, stable OpenAPI contracts, and the concurrency benchmark. Private object storage is required before
horizontal or multi-host backend scaling.

## Architecture

```text
Browser
  |
  v
Angular 19 / Nginx
  |
  v
Spring Boot 4 / Java 21
  |---- PostgreSQL 16 + pgvector  (business data and Flyway history)
  |---- Redis 7.4                 (sessions, revocation, login throttling)
  |---- ClamAV 1.4                (fail-closed CV upload scanning)
  |---- Tesseract OCR             (bounded local scanned-PDF extraction)
  |---- Private CV volume         (quarantined and clean original PDFs)
  `---- OpenAI through Spring AI  (job generation, evaluation, and bounded CV chat)

Private staging observability (optional Compose overlay)

Prometheus --scrapes--> Spring Boot Actuator / Micrometer (CV-chat stage timers)
Grafana    --queries--> Prometheus
Operator   --SSH tunnel + Grafana login--> Grafana (VPS loopback only)

Release validation path (separate from the runtime request path)

GitHub Actions
  |
  v
Maven Failsafe + JUnit Platform
  |
  v
Cucumber-JVM + Gherkin + PicoContainer
  |
  v
Playwright for Java + Chromium
  |
  v
Protected staging frontend/API
  |
  v
Exact-revision BDD validation aliases
  |
  v
Production promotion gate
```

Staging and production place Caddy in front of the frontend and API containers for TLS and routing. PostgreSQL, Redis,
and ClamAV remain on the private Compose network. The BDD components are release-validation infrastructure, not
application runtime dependencies: Cucumber binds recruiter-readable Gherkin scenarios to Java steps, PicoContainer
isolates scenario state, JUnit Platform and Maven Failsafe execute the suite, and Playwright drives Chromium against
the deployed protected staging environment. A successful protected run publishes aliases for the exact backend and
frontend revision; production promotion rejects revisions without those aliases. The complete rationale, component
relationships, privacy boundaries, and alternatives are documented in the
[browser BDD testing design](specifications/26-browser-bdd-testing.md).

The optional staging observability overlay uses Prometheus to scrape CV-chat stage timers over a private Docker
network and Grafana to visualize counts and latency. Prometheus has no published port, Grafana has no public Caddy
route, and the public API does not expose `/actuator/prometheus`. The timer labels contain no prompts, CV content,
candidate IDs, or tenant IDs. The overlay is not enabled in production. See the
[private staging observability runbook](specifications/cv-chat-staging-observability.md) for setup and verification.

## Technology stack

- Angular 19, TypeScript, Bootstrap, Nginx
- Spring Boot 4.1.2, Java 21, Spring Security, Spring Data JPA, Spring Session
- Spring AI 2.0.2 with OpenAI and `PgVectorStore`
- PostgreSQL 16 with pgvector
- Flyway versioned schema migrations
- Redis 7.4
- ClamAV 1.4 for fail-closed CV malware scanning
- Docker Compose, Caddy, GitHub Actions, and GHCR
- Micrometer, Prometheus, and Grafana for optional private staging observability
- Browser BDD: Gherkin, Cucumber-JVM, JUnit Platform, PicoContainer, Playwright for Java/Chromium, AssertJ, and Maven Failsafe

Release `v0.34.0` established the Spring Boot 3.5.16 and Spring AI 1.1.8 maintenance baseline. The repository has since
migrated to Spring Boot 4.1.2 and Spring AI 2.0.2 as a separate, reversible platform slice. That migration includes
Boot 4's modular web, security-test, JPA-test, session, and Flyway starters; Jackson 3 for application-owned JSON;
Spring AI 2 request APIs; and regression coverage for authentication, tenant isolation, Flyway, pgvector, and containers.
Release `v0.35.0` passed staging and production acceptance on 11 November 2026. Both environments explicitly pin
`OPENAI_CHAT_MODEL=gpt-4o-mini`; the application never inherits Spring AI's provider-model default implicitly.

### PostgreSQL and pgvector

PostgreSQL is the relational database that stores application records, transactions, constraints, JSON data, and
Flyway history. pgvector is a PostgreSQL extension—not a separate database—that adds fixed-dimension vector columns,
distance operators, and approximate-nearest-neighbour indexes such as HNSW. The application therefore continues to
use normal PostgreSQL for all business data and adds pgvector only for semantic CV embeddings and similarity search.

The `pgvector/pgvector:pg16` image is PostgreSQL 16 with the extension files already installed. Flyway must still run
`CREATE EXTENSION IF NOT EXISTS vector` inside each application database before a `vector(1536)` column can be used.
Spring AI `PgVectorStore` writes documents and performs metadata-filtered similarity searches; Flyway remains the only
schema owner and creates the compatible table, tenant constraints, and HNSW cosine index.

## Current roadmap

The authentication foundation—including tenant isolation, Redis sessions, throttling/lockout, security auditing,
password management, concurrent-session limits, and the final security acceptance suite—is deployed and validated in
staging and production. The initial original-CV storage slice is also deployed and validated in both environments, and
tenant-authorized original-file operations, scheduled expiry, and administrator-managed legal holds have passed
staging and production acceptance through release `v0.13.0`. Administrator-confirmed full candidate erasure passed
staging and production acceptance in release `v0.14.0`. Candidate details and document-ingestion history passed staging
and production acceptance on 21 October 2026. Correction/reprocessing passed staging and production acceptance on
22 October 2026; encrypted paired backup acceptance remains incomplete. The next delivery sequence is:

1. Complete the authoritative
   [13-step pre-dashboard sequence](specifications/06-implementation-roadmap.md#ordered-pre-dashboard-completion-sequence):
   connect evaluation-evidence tools; harden all user-visible tool paths; complete
   the conversational page; add structured outcomes and EN/FR/PT localization; broaden AI evaluation and protected
   browser BDD; establish privacy-safe performance/observability targets; add editable speech-to-text and optional
   text-to-speech; evaluate speech; and record final staging/production acceptance. The bounded tool foundations,
   persisted scope/timeline, picker- and language-first flows, organization-wide discovery, citations, deterministic
   and provider-backed evaluation baselines, production-gated BDD foundation, and conversational document-status and
   ingestion-warning tools are already implemented. The latter passed staging and production acceptance in release
   `v0.44.0` at revision `2256171`.
2. Build the final recruitment dashboard and drill-down workflows only after that pre-dashboard exit gate passes.
3. Review the complete codebase and add missing comments and Javadoc for non-obvious contracts, security boundaries,
   transactions, integrations, and business rules.
4. Publish stable OpenAPI contracts for the completed dashboard and application APIs.
5. After OpenAPI, refresh the frontend with a logo-inspired palette and improved navigation. Also audit live-provider
   test results and rerun unverified cases before benchmarking bounded concurrency and Java virtual threads in staging.
   Skipped tests do not count as passes.
6. Install and validate encrypted paired backup/restore in staging.
7. Install and validate paired backup/restore in production after staging acceptance.
8. Persist versioned evaluation prompts, requested model/configuration, exact weights, and source-document version
   metadata after production backup/restore acceptance.
9. Complete cross-cutting security, privacy, AI quality, performance, accessibility, and usability validation.
10. Move original files to private object storage.
11. Consider horizontal or multi-host scaling.
12. Add Telegram/WhatsApp after web chat, speech controls, and documented APIs are stable.
13. Evaluate optional image generation, then video generation, behind separate value and compliance gates.

For the first dedicated-chat version, confirmed scope belongs to the application rather than the model. Flyway V7
persists a generated conversation ID, owning user, organization, one-to-five explicitly confirmed candidate IDs, and
an optional approved job. Composite database foreign keys enforce the organization boundary, while every API request
also reauthorizes the owner and tenant. Missing, expired, cross-tenant, and other-user conversation IDs all return the
same not-found result. Scope replacement is explicit and versioned; it cannot be inferred from message text. The
default **Time To Live (TTL)** is seven days: creation or an explicit scope replacement starts a new expiry period,
after which the bounded cleanup job removes the abandoned scope and associated model memory. **Clear conversation**
deletes it immediately. PostgreSQL persistence survives backend restarts and supports later replicas without treating an HTTP
session or a model-supplied conversation ID as authorization.

Spring AI model memory is a separate, bounded linguistic-context concern. The project now configures
`MessageWindowChatMemory` over Spring AI's JDBC repository with an explicit application-generated conversation ID and
a default ten-message window. Flyway owns the repository table and links it to the application conversation with
cascade deletion. The follow-up answer path consumes this bounded memory only as untrusted linguistic context; it
never authorizes or modifies candidate/job scope. Flyway V8 separately persists the user-visible timeline and
minimized citation-navigation metadata because Spring AI memory is not the durable presentation contract. Candidate
erasure removes conversations containing that candidate, including both memory and visible history. Spring AI's
[ChatClient memory guidance](https://docs.spring.io/spring-ai/reference/1.1/api/chatclient.html#_chat_memory) covers the
bounded model-context concern; it is not the application's durable transcript contract.

See the [implementation roadmap](specifications/06-implementation-roadmap.md) for the complete plan.

## Run locally with Docker

### Prerequisites

- [Docker Desktop](https://www.docker.com/products/docker-desktop/) with Docker Compose
- An OpenAI API key for job generation and explicit candidate evaluation

Confirm Docker is running:

```bash
docker info
docker compose version
```

### 1. Configure local secrets

```bash
git clone https://github.com/NevGiU-AI/hr-ai.git
cd hr-ai
cp .env.example .env
```

Windows PowerShell:

```powershell
Copy-Item .env.example .env
```

Set at least these private values in `.env`:

```env
OPENAI_API_KEY=<local OpenAI key>
OPENAI_CHAT_MODEL=gpt-4o-mini
APP_SECURITY_BOOTSTRAP_ADMIN_EMAIL=admin@localhost
APP_SECURITY_BOOTSTRAP_ADMIN_PASSWORD=<local-only password of at least 12 characters>
APP_SECURITY_BOOTSTRAP_ADMIN_ORGANIZATION=local
```

Keep the remaining Redis, session, throttling, audit, CV-storage, OCR, chat, and semantic defaults from `.env.example`.
Never commit `.env`, reuse a staging/production credential, or expose secrets in logs, screenshots, or chat.

CV ingestion and text extraction do not use OpenAI. The key is required for AI generation, evaluation, CV chat, and
semantic indexing/retrieval. Local semantic indexing and retrieval remain disabled by default because embedding calls
can incur cost; enable both documented switches only when intentionally testing the pgvector path.

### 2. Build and start

```bash
docker compose up -d --build
docker compose ps
```

The `db`, `redis`, `backend`, and `frontend` services should run. PostgreSQL and Redis should report `healthy`; the
backend may briefly report `health: starting`.

Local Docker persists new original PDFs under `./data/cv-originals`. This ignored directory contains personal data: do
not commit, casually copy, or share it. Removing/recreating the backend container preserves it; deleting `./data`
removes local database and original-CV data.

```bash
curl http://localhost:8080/actuator/health
```

Expected response:

```json
{"status":"UP"}
```

### 3. Sign in and remove the bootstrap secret

Open [http://localhost:4200](http://localhost:4200) and sign in with the bootstrap administrator credentials. After the
first successful login, remove `APP_SECURITY_BOOTSTRAP_ADMIN_PASSWORD` from `.env` and recreate only the backend:

```bash
docker compose up -d --force-recreate backend
```

Sign in again with the same password. The bcrypt hash remains in PostgreSQL; changing or removing the bootstrap value
does not modify the persisted account. Use **Change password** or the administrator user page for later password changes.

### Local endpoints

| Service | Address |
| --- | --- |
| Frontend | [http://localhost:4200](http://localhost:4200) |
| Backend health | [http://localhost:8080/actuator/health](http://localhost:8080/actuator/health) |
| CSRF bootstrap | [http://localhost:8080/api/auth/csrf](http://localhost:8080/api/auth/csrf) |
| PostgreSQL host port | `localhost:5433` |

Protected APIs intentionally return `401` without an authenticated browser session.

## Database migrations

Flyway migrations live in [`backend/src/main/resources/db/migration`](backend/src/main/resources/db/migration) and are
packaged inside the backend image. Flyway runs before JPA; Hibernate uses `ddl-auto=validate` and must not mutate staging
or production schemas.

The local Compose configuration enables one-time baselining so an existing developer database created before Flyway can
be adopted. New empty databases run the ordered migration history, currently `V1__baseline_schema.sql`,
`V2__add_original_cv_storage_metadata.sql`, `V3__add_cv_legal_hold.sql`,
`V4__add_candidate_correction_and_reprocessing.sql`, `V5__add_cv_ocr_provenance.sql`, and
`V6__add_cv_semantic_index.sql`. Staging and production require a validated backup and the controlled, temporary
baseline flag documented in their runbooks.

Migration rules:

- Never edit or remove a migration already applied to a shared environment.
- Add a higher version for every schema change.
- Rehearse migrations against a restored production backup.
- Keep migrations compatible with the previous application image or document a separate recovery procedure.
- Never delete or manually rewrite `flyway_schema_history`.
- Treat application rollback and database recovery as separate operations: Flyway migrations are not undone when Git
  or the deployment script restores an older application image. Prefer a compatible image rollback or a new forward
  corrective migration; restore the validated pre-deployment recovery set only for a reviewed destructive incident.

The complete Flyway rollback decision procedure is documented in [`deploy/README.md`](deploy/README.md#flyway-rollback-and-recovery).

## Recruitment workflow

1. Generate a job-offer draft from **Generate job**.
2. Review, edit, and approve it; only approved jobs are available for evaluation.
3. Open **CVs & Evaluation** and import one PDF, a ZIP archive, or the demonstration dataset.
4. Select a candidate and an approved job, then explicitly start evaluation.
5. Review the overall score, eight metrics, and AI explanation with human judgment.

Uploading a CV never automatically evaluates it. A candidate can be assessed against multiple approved jobs without an
unexpected model call.

### CV ingestion outcomes

| Status | Meaning |
| --- | --- |
| `IMPORTED` | Usable text was extracted and a candidate was created. |
| `DUPLICATE` | The same content already exists in the organization. |
| `NEEDS_REVIEW` | Extracted text is insufficient, commonly because OCR is needed. |
| `SKIPPED` | The archive entry is unsupported or is not a PDF. |
| `FAILED` | Validation, extraction, or persistence failed. |

PDFs are limited to 20 MB and ZIP requests to 100 MB. Candidate metadata inferred from filenames or extracted text must
be reviewed. The application stores extracted text and document metadata in PostgreSQL and retains accepted original
PDF binaries in the private tenant-scoped original-CV storage provider under the documented retention and legal-hold
rules.

## Authentication and security boundaries

- Browser authentication uses server-side sessions with CSRF protection; it does not expose browser JWTs.
- Sessions and revocation state are shared through Redis and survive backend restarts.
- Roles are `ADMIN`, `RECRUITER`, `REVIEWER`, and `READ_ONLY`.
- Every business query is scoped to the authenticated user's organization.
- Administrators cannot manage accounts in another organization.
- Login responses remain generic to reduce account enumeration.
- Passwords, raw session IDs, CSRF tokens, raw client IPs, and CV contents are excluded from security audit records.
- AI scores are decision support and require human review; they must not be the sole basis of an employment decision.

An organization represents a company; a tenant is that company's isolation boundary. The current one-to-one model uses
`organization_id` for both. Existing `staging` and `production` values are legacy backfill labels, not company names;
they must be replaced by stable organization identities before independent companies are onboarded.

See [authentication and authorization](specifications/15-authentication-and-authorization.md) and
[tenant isolation](specifications/tenant-isolation.md) for the full model.

## Automated tests

Backend tests require Maven and Java 21:

```bash
cd backend
mvn test
```

Flyway integration tests use Testcontainers and run when Docker is available. They use
`pgvector/pgvector:pg16` rather than plain `postgres:16` so V6 can enable and exercise the real vector extension. The
test declaration marks that image as a compatible substitute for `postgres`; this satisfies Testcontainers' image
compatibility check without changing or renaming the image. The tests verify a clean PostgreSQL schema, adoption of an
existing schema, stale audit-constraint removal, original-CV storage metadata, pgvector infrastructure, and Hibernate
mapping validation.

Backend tests generate display names using JUnit Pioneer's
[`ReplaceCamelCaseAndUnderscoreAndNumber`](https://junit-pioneer.org/docs/replace-camelcase-and-underscore-and-number/)
as the global JUnit display-name generator. An explicit `@DisplayName` still takes precedence.
Surefire XML reports keep Java method names by default. To write the generated names into
`target/surefire-reports/TEST-*.xml`, pass `-Dtest.reports.phrased-names=true` to Maven locally or in CI.
See [BUG-005](specifications/27-bug-resolution-log.md#bug-005--junit-display-names-fell-back-to-java-method-names)
for the JUnit 6 compatibility issue and verification commands.

Frontend tests require Node.js 20:

```bash
cd frontend
npm ci
npm test -- --watch=false
```

The test suites mock AI dependencies; they do not require an OpenAI key.

Organization-wide candidate discovery also has a versioned synthetic deterministic metric suite. Dataset
`cv-chat-candidate-discovery-v1.json` measures reviewed recall and precision at `k = 3`, `5`, and `10` while asserting
required candidates, zero forbidden candidates, current-document/tenant reauthorization, stable ordering, and the
ten-card truncation contract. It exercises the real application ranking service with mocked external search and
repository boundaries, requires no provider key, and changes no runtime ranking policy. Provider-backed embedding and
normalizer measurement is implemented as a separate opt-in evaluation slice with synthetic EN/FR/PT queries, real
OpenAI embeddings, reviewed recall/precision floors, a cross-organization decoy, and privacy-safe latency output. Its
live test must be explicitly enabled and does not add deployment environment variables.

The browser behavior-driven development (BDD) layer uses Cucumber-JVM, JUnit Platform, PicoContainer, and Playwright for
Java in a separate Maven project. It covers persisted CV-chat conversation resume, owner isolation, historical
citation restoration, citation viewport navigation, and explicit conversation deletion. Successful protected staging
BDD publishes exact-revision GHCR aliases required by production promotion. Browser BDD complements rather than
replaces the existing unit, Angular component, Testcontainers, migration, security, AI-evaluation, and manual
acceptance layers. See the [browser BDD testing design](specifications/26-browser-bdd-testing.md) for the Selenium and
TypeScript alternatives considered, component relationships, scenario lifecycle, privacy rules, CI profiles, and
initial Gherkin features.

| BDD technology | Responsibility |
| --- | --- |
| Gherkin | Describes recruiter-visible behavior as readable `Given`/`When`/`Then` scenarios. |
| Cucumber-JVM | Discovers feature files and binds each Gherkin step to executable Java code. |
| JUnit Platform | Runs the Cucumber engine and integrates its results with the Java test lifecycle. |
| PicoContainer | Creates scenario-scoped step and context objects without shared state between scenarios. |
| Playwright for Java | Controls Chromium, isolates authenticated browser contexts, waits for rendered UI state, and performs browser/API assertions. |
| AssertJ | Provides readable Java assertions for security and lifecycle outcomes. |
| Maven Failsafe | Executes the deployed-system BDD suite during the integration-test and verify phases. |
| GitHub Actions | Runs the protected staging suite and publishes exact-revision validation aliases only after success. |

The four-scenario conversation lifecycle suite passed protected staging acceptance on 16 November 2026 after PR #193
at main revision `90019b7`, covering owner isolation, explicit resume plus reload, provider-backed citation navigation,
and deletion of the scenario-owned disposable conversation.

PR #194 then made that protected suite an exact-revision production prerequisite. Release `v0.40.0` promoted main
revision `845df46` on 16 November 2026 only after both BDD validation aliases were present; production deployment,
health checks, and focused functional tests passed without rollback.

## Deployment

| Environment | Frontend | Backend API |
| --- | --- | --- |
| Staging | `https://staging-hr.nevgiuai.com` | `https://staging-api.hr.nevgiuai.com` |
| Production | `https://hr.nevgiuai.com` | `https://api.hr.nevgiuai.com` |

Compose responsibilities are intentionally separate:

| File | Purpose |
| --- | --- |
| `docker-compose.yml` | Builds and runs local development services. |
| `deploy/compose.yml` | Runs immutable GHCR images in staging and production. |

There is no separate root production Compose file. GitHub Actions publishes immutable backend/frontend images, copies
the deployment control bundle, and invokes `deploy/deploy.sh`. Application image rollback does not roll back PostgreSQL
schema or data.

Staging and production store new original PDFs in a private `cv-originals` volume. PostgreSQL backups contain only the
corresponding metadata, so database and encrypted original-file backups must be operated and restored as a matched set.

## Documentation

- [Specifications index](specifications/README.md)
- [Implementation roadmap](specifications/06-implementation-roadmap.md)
- [CI/CD and deployment design](specifications/08-ci-cd-deployment.md)
- [Staging runbook](specifications/09-staging-vps-provisioning-runbook.md)
- [Production runbook](specifications/10-production-vps-provisioning-runbook.md)
- [Authentication and authorization](specifications/15-authentication-and-authorization.md)
- [Tenant isolation](specifications/tenant-isolation.md)
- [Governed original CV storage](specifications/20-original-cv-storage.md)
- [Candidate data governance decisions](specifications/21-candidate-data-governance.md)
- [Encrypted paired backup and restore](specifications/23-paired-backup-and-restore.md)
- [Deployment operations](deploy/README.md)

## Useful Docker commands

```bash
# Follow application logs
docker compose logs -f backend frontend

# Rebuild after source or dependency changes
docker compose up -d --build

# Restart without rebuilding
docker compose restart

# Stop containers while retaining data
docker compose down
```

To remove named local volumes deliberately:

```bash
docker compose down -v
```

> This removes the named Redis volume. PostgreSQL and original PDFs use bind-mounted paths under `./data` and remain
> until those directories are separately removed. Treat `./data` as private local candidate data.

## Troubleshooting

### A port is already allocated

Run `docker ps`, then stop the conflicting service or change the host port in `docker-compose.yml`. Default ports are
`4200` for Angular, `8080` for Spring Boot, and `5433` for PostgreSQL host access.

### The backend does not become healthy

```bash
docker compose logs --tail 200 backend
docker compose ps db redis backend
```

Confirm PostgreSQL and Redis are healthy, the OpenAI key exists when AI features are used, Flyway completed, and port
`8080` is available.

### The frontend image reports an esbuild platform mismatch

Ensure `frontend/.dockerignore` excludes `node_modules`, `dist`, and `.angular`. Host-generated dependencies must not be
copied into the Linux image.

## Project history

The project began for the first KLx Crédit Agricole Group Hackathon and moved from the original hackathon repository to
the [NevGiU AI organization](https://github.com/NevGiU-AI/hr-ai) on 1 August 2026.
