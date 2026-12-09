# Staging VPS Provisioning and Operations Runbook

## Purpose

Provide the detailed, validated procedure for provisioning, securing, deploying, testing, operating, and troubleshooting the HR AI staging VPS. This environment validates every passing `main` revision before any production release.

## Staging inventory

| Item | Value |
| --- | --- |
| OVHcloud plan | VPS-2 |
| Operating system | Ubuntu Server 26.04 LTS |
| Public IP | `141.94.33.197` |
| Frontend | `https://staging-hr.nevgiuai.com` |
| Backend API | `https://staging-api.hr.nevgiuai.com` |
| Initial administrator | `ubuntu` |
| Deployment account | `deploy` |
| VPS backup | OVHcloud Standard; one daily restore point retained for 24 hours |

The domain is authoritatively served by Squarespace DNS. Keep setup TTL at `300` seconds until validation is stable, then use `3600`. Do not modify Google Workspace MX or TXT records.

## Staging-specific rules

- Use staging-only SSH keys, OpenAI credentials, PostgreSQL credentials, GitHub environment secrets, and container image aliases.
- Real candidate data is prohibited; staging uses synthetic or approved test data only.
- Store runtime secrets only in `/opt/nevgiu/deploy/.env`, owned by `deploy` with mode `600`.
- The GitHub `staging` environment deploys immutable images after CI passes on `main`.
- `deploy` belongs to the root-equivalent `docker` group; protect and rotate its key accordingly.
- OVHcloud Standard backup is an infrastructure recovery layer, not a replacement for database-aware backup testing.
- Expose only SSH, HTTP, and HTTPS through UFW. PostgreSQL and backend container ports remain private.

## Staging procedure

### 1. Update Ubuntu

Connect with the OVH-provided administrative user:

```bash
ssh ubuntu@141.94.33.197
```

Update and reboot:

```bash
sudo apt update
sudo apt upgrade -y
sudo reboot
```

Wait approximately one minute and reconnect.

### 2. Create the deployment user

```bash
sudo adduser --disabled-password --gecos "" deploy
sudo mkdir -p /home/deploy/.ssh
sudo chown -R deploy:deploy /home/deploy/.ssh
sudo chmod 700 /home/deploy/.ssh
```

Generate a dedicated staging key on the administrator workstation. On Windows PowerShell:

```powershell
ssh-keygen -t ed25519 -f "$env:USERPROFILE\.ssh\nevgiu_hr_staging"
```

The CI/CD key must not reuse a personal SSH key. A passphrase-free key is required for unattended GitHub Actions unless a separate supported key-agent mechanism is introduced.

Copy only the public key:

```powershell
scp "$env:USERPROFILE\.ssh\nevgiu_hr_staging.pub" ubuntu@141.94.33.197:/tmp/deploy-key.pub
```

Install it from the administrative session:

```bash
sudo cp /tmp/deploy-key.pub /home/deploy/.ssh/authorized_keys
sudo chown -R deploy:deploy /home/deploy/.ssh
sudo chmod 700 /home/deploy/.ssh
sudo chmod 600 /home/deploy/.ssh/authorized_keys
sudo rm /tmp/deploy-key.pub
```

Test from a second terminal before closing the administrative session:

```powershell
ssh -i "$env:USERPROFILE\.ssh\nevgiu_hr_staging" deploy@141.94.33.197
```

### 3. Install Docker

Run as `ubuntu`:

```bash
sudo apt install -y docker.io docker-compose-v2
sudo systemctl enable --now docker
sudo usermod -aG docker deploy
```

Disconnect and reconnect as `deploy` so the new group membership applies, then verify without `sudo`:

```bash
docker version
docker compose version
```

### 4. Enable administrative key authentication

Before disabling password authentication, install and verify an SSH key for `ubuntu`. The staging setup reused the staging key's public half for initial administration:

```bash
sudo mkdir -p /home/ubuntu/.ssh
sudo cp /home/deploy/.ssh/authorized_keys /home/ubuntu/.ssh/authorized_keys
sudo chown -R ubuntu:ubuntu /home/ubuntu/.ssh
sudo chmod 700 /home/ubuntu/.ssh
sudo chmod 600 /home/ubuntu/.ssh/authorized_keys
```

Verify key-based administrative access from a new terminal:

```powershell
ssh -i "$env:USERPROFILE\.ssh\nevgiu_hr_staging" ubuntu@141.94.33.197
```

For a mature production environment, consider separate human-administration and deployment keys instead of reusing one public key across both accounts.

### 5. Configure the firewall

Run as `ubuntu`:

```bash
sudo ufw allow OpenSSH
sudo ufw allow 80/tcp
sudo ufw allow 443/tcp
sudo ufw --force enable
sudo ufw status
```

`OpenSSH` represents TCP port 22. Keep an existing SSH session open and verify a new connection succeeds before continuing.

Only ports 22, 80, and 443 are public. PostgreSQL, backend port 8080, and frontend port 80 inside Docker are not published directly by the deployment Compose file.

### 6. Disable password and root SSH login

Run as `ubuntu` only after both `ubuntu` and `deploy` key access have been tested:

```bash
printf '%s\n' \
  'PasswordAuthentication no' \
  'KbdInteractiveAuthentication no' \
  'PermitRootLogin no' \
  'PubkeyAuthentication yes' \
  | sudo tee /etc/ssh/sshd_config.d/00-nevgiu-hardening.conf

sudo sshd -t
sudo systemctl reload ssh
```

OpenSSH uses the first obtained value for each setting. The `00-` prefix ensures this file is evaluated before Ubuntu cloud-init files such as `50-cloud-init.conf`, which may explicitly enable password authentication. A later `99-` file does not reliably override an earlier value.

Verify the effective configuration rather than assuming the file was applied:

```bash
sudo sshd -T | grep -E 'passwordauthentication|kbdinteractiveauthentication|permitrootlogin|pubkeyauthentication'
```

Keep the current session open and test new key-based connections for both accounts. If `sshd -t` fails, do not reload SSH; correct the reported configuration error first. Staging was initially configured with a `99-` file and its audit found `passwordauthentication yes`. The file was migrated to `00-nevgiu-hardening.conf`; all four effective settings then matched the expected secure values. Fresh `ubuntu` and `deploy` key sessions succeeded, and a password-only attempt was rejected with `Permission denied (publickey)`.

### 7. Prepare the application directory

Run as `ubuntu`:

```bash
sudo hostnamectl set-hostname nevgiu-hr-staging
sudo mkdir -p /opt/nevgiu/backups /opt/nevgiu/data/postgres
sudo chown -R deploy:deploy /opt/nevgiu
sudo chmod 755 /opt/nevgiu
```

Verify:

```bash
hostname
ls -ld /opt/nevgiu
```

### 8. Configure Squarespace DNS

In Squarespace:

1. Open the Squarespace account's domain management.
2. Select `nevgiuai.com`.
3. Open **DNS** or **DNS Settings**.
4. Under custom records, create the two staging A records listed in the DNS inventory.
5. Use TTL `300` during setup; after all staging validation succeeds, increase it to `3600`.
6. Do not modify Google Workspace email records.

Verify from Windows PowerShell:

```powershell
Resolve-DnsName staging-hr.nevgiuai.com
Resolve-DnsName staging-api.hr.nevgiuai.com
```

Both must resolve to `141.94.33.197` before Caddy requests certificates.

### 9. Copy the deployment bundle

From the repository workstation:

```powershell
$deployBundle = Join-Path (Get-Location) "deploy"
scp -i "$env:USERPROFILE\.ssh\nevgiu_hr_staging" -r $deployBundle deploy@141.94.33.197:/opt/nevgiu/
```

Run these commands from the root of the current repository checkout. They do not depend on its local directory name.

Verify on the VPS:

```bash
ls -la /opt/nevgiu/deploy
```

Expected tracked files include:

```text
.env.example
Caddyfile
compose.yml
deploy.sh
README.md
```

If `deploy` receives permission errors:

```bash
sudo chown -R deploy:deploy /opt/nevgiu
sudo chmod 755 /opt/nevgiu /opt/nevgiu/deploy
```

Run those repair commands as `ubuntu`, then return to `deploy` for application operations.

### 10. Create the private environment file

Run as `deploy`:

```bash
cd /opt/nevgiu/deploy
cp .env.example .env
openssl rand -hex 32
nano .env
chmod 600 .env
```

Set real staging values only in `.env`:

```env
ACME_EMAIL=<operations email>
POSTGRES_PASSWORD=<generated staging password>
REDIS_PASSWORD=<different generated staging password>
REDIS_SESSION_NAMESPACE=hr-ai:session:staging
REDIS_SECURITY_NAMESPACE=hr-ai:security:login:staging
OPENAI_API_KEY=<staging OpenAI key>
OPENAI_CHAT_MODEL=gpt-4o-mini
BOOTSTRAP_ADMIN_EMAIL=<staging administrator email>
BOOTSTRAP_ADMIN_PASSWORD=<random staging-only password of at least 12 characters>
BOOTSTRAP_ADMIN_ORGANIZATION=staging
SESSION_TIMEOUT=30m
SECURITY_MAXIMUM_SESSIONS=3
LOGIN_ACCOUNT_FAILURE_LIMIT=5
LOGIN_IP_FAILURE_LIMIT=20
LOGIN_FAILURE_WINDOW=15m
LOGIN_LOCK_DURATION=15m
```

After deploying Redis-backed Spring Session, verify Redis authentication and service health without displaying the password:

```bash
docker compose --env-file .env --env-file .images.env \
  exec -T redis sh -c 'redis-cli --no-auth-warning -a "$REDIS_PASSWORD" ping'
docker compose --env-file .env --env-file .images.env ps backend redis
```

Expected: Redis returns `PONG`, Redis reports healthy, and the backend reaches healthy after startup. Sign in once after
the initial cutover, restart only the backend, and verify the session remains authenticated. Also confirm administrator
session revocation signs the target user out. This rollout was accepted in staging on 17 August 2026.

After deploying concurrent-session enforcement, validate it with one disposable recruiter and four isolated browser
profiles. Sign in successfully in profiles 1, 2, and 3, then sign in in profile 4. The fourth login must succeed. Within
approximately five seconds, profile 1 (the least recently used session) must receive `401` from `/api/auth/me` and
redirect to login; profiles 2, 3, and 4 must remain authenticated. Confirm the administrator's **Security events** page
contains `SESSION_LIMIT_ENFORCED` for the recruiter with `expiredSessions=1;maximumSessions=3`. Repeat after restarting
the backend to prove Redis-backed enforcement survives restarts. Explicit administrator revocation and account
disablement must continue to terminate every active session. Do not use business administrator accounts for this test.

**Validated 19 September 2026 for release `v0.8.0`:** staging used four isolated browser profiles and a disposable
account with `SECURITY_MAXIMUM_SESSIONS=3`. The fourth login succeeded, the oldest-created session was redirected to
login, and the remaining three stayed authenticated. `SESSION_LIMIT_ENFORCED` recorded the expected account and
`expiredSessions=1;maximumSessions=3` without exposing a session identifier. Enforcement survived a backend restart;
administrator session revocation and account disabling continued to terminate all target sessions.

`ACME_EMAIL` is the monitored operational contact Caddy supplies to the ACME certificate authority for automatic HTTPS certificate issuance and renewal. It can receive expiration, renewal-failure, policy, or recovery notices. It is not used to sign in to the application, send application email, or authenticate to OpenAI. Use a role mailbox where possible; staging and production may share this contact because it is administrative metadata, not an environment credential.

Confirm these environment-specific values remain:

```env
FRONTEND_HOST=staging-hr.nevgiuai.com
API_HOST=staging-api.hr.nevgiuai.com
FRONTEND_URL=https://staging-hr.nevgiuai.com
INITIAL_IMPORT_ENABLED=true
```

After the first successful administrator login, remove `BOOTSTRAP_ADMIN_PASSWORD` and recreate only the backend container. Do not reuse this account or password in production.

Do not display or transmit the completed file.

### 11. Perform the first manual image build

This step bootstraps staging before GHCR automation is enabled. Clone the repository as `deploy`:

```bash
cd /opt/nevgiu
git clone <repository-url> source
```

Replace `<repository-url>` with the HTTPS or SSH URL shown by the **Code** button on the current GitHub repository. Do not hardcode a personal account or organization name in this runbook.

Build local images:

```bash
docker build -t hr-ai-backend:staging-manual /opt/nevgiu/source/backend

docker build \
  --build-arg CONFIGURATION=production \
  -t hr-ai-frontend:staging-manual \
  /opt/nevgiu/source/frontend
```

The frontend image uses runtime `API_URL` injection, so the same production-built image format is valid for staging and production.

### 12. Start the stack

Run as `deploy`:

```bash
cd /opt/nevgiu/deploy
docker compose --env-file .env config --quiet
docker compose --env-file .env up -d
```

Wait approximately one minute:

```bash
docker compose --env-file .env ps
```

Expected services include healthy `db`, `redis`, `backend`, and `frontend` containers plus running `caddy`:

- `db`: healthy.
- `backend`: healthy.
- `frontend`: healthy.
- `caddy`: running.

### 13. Verify HTTPS

```bash
curl --fail https://staging-api.hr.nevgiuai.com/actuator/health
curl --fail --head https://staging-hr.nevgiuai.com/
```

Expected backend response:

```json
{"status":"UP"}
```

Caddy obtains and renews certificates automatically after DNS resolves and ports 80/443 are reachable.

### 14. Run the functional smoke test

In the staging frontend:

1. Generate a job offer.
2. Enter edit mode and approve it.
3. Confirm it appears in approved jobs.
4. Import a PDF, ZIP, or the staging built-in CV dataset.
5. Select an imported candidate and approved job.
6. Explicitly evaluate the candidate.
7. Confirm the overall score, all eight metrics, and explanation appear.
8. Restart the Compose services and confirm persisted jobs, candidates, documents, and evaluations remain.

### 14A. Validate login throttling and temporary lockout

Use disposable recruiter accounts and keep an authenticated administrator session open throughout these tests. Do not
test the IP limit from a shared office or corporate egress address: an IP lock affects every new login from that public
address until it expires. Existing authenticated sessions are not terminated.

#### Account-limit test

1. In an incognito window, submit the wrong password four times for one disposable recruiter. Confirm each
   `POST /api/auth/login` returns `401` and the UI continues to show `Invalid email or password`.
2. Optionally submit the correct password before failure five. It must succeed and clear the account's pending failure
   count; sign out before continuing.
3. Submit five consecutive wrong passwords. Failure five must return `429`, retain the generic message, and include a
   `Retry-After` header close to `900` seconds with the normal configuration.
4. Submit the correct password while locked. It must still return `429`.
5. Refresh **User accounts** in the administrator browser. Confirm the recruiter is marked **Temporarily locked**.
6. Select **Unlock**, confirm the status returns to **Enabled**, and verify the recruiter can sign in correctly.

#### Isolated IP-limit test

Testing twenty failures is unnecessary and risks disrupting staging users. Temporarily isolate the test in its own
Redis namespace with a limit of three and a one-minute lock. Back up `.env` inside the protected deployment directory;
the backup contains credentials and must retain mode `600`:

```bash
cd /opt/nevgiu/deploy
cp .env .env.before-ip-lock-test
chmod 600 .env.before-ip-lock-test
nano .env
```

Temporarily set:

```env
REDIS_SECURITY_NAMESPACE=hr-ai:security:login:staging-ip-test
LOGIN_ACCOUNT_FAILURE_LIMIT=5
LOGIN_IP_FAILURE_LIMIT=3
LOGIN_FAILURE_WINDOW=5m
LOGIN_LOCK_DURATION=1m
```

Recreate only the backend so it reloads the values, then wait for healthy status:

```bash
docker compose --env-file .env --env-file .images.env up -d --force-recreate backend
docker compose --env-file .env --env-file .images.env ps backend redis
```

From one incognito browser and the same network, make one failed login for each distinct address:

```text
ip-test-1@example.invalid
ip-test-2@example.invalid
ip-test-3@example.invalid
```

The first two requests must return `401`; the third must return `429` with `Retry-After` close to `60`. Immediately try
correct credentials for a disposable recruiter from the same browser/network. That request must also return `429`,
proving the IP lock applies across accounts. Administrator **Unlock** clears only an account lock and must not bypass
this IP lock. After slightly more than one minute, correct recruiter credentials must work without a backend restart.

Restore the protected configuration and recreate only the backend:

```bash
cd /opt/nevgiu/deploy
cp .env.before-ip-lock-test .env
chmod 600 .env
docker compose --env-file .env --env-file .images.env up -d --force-recreate backend
docker compose --env-file .env --env-file .images.env ps backend redis
```

Verify the normal values without displaying secrets:

```bash
grep -E \
  '^(REDIS_SECURITY_NAMESPACE|LOGIN_ACCOUNT_FAILURE_LIMIT|LOGIN_IP_FAILURE_LIMIT|LOGIN_FAILURE_WINDOW|LOGIN_LOCK_DURATION)=' \
  .env
```

Expected:

```text
REDIS_SECURITY_NAMESPACE=hr-ai:security:login:staging
LOGIN_ACCOUNT_FAILURE_LIMIT=5
LOGIN_IP_FAILURE_LIMIT=20
LOGIN_FAILURE_WINDOW=15m
LOGIN_LOCK_DURATION=15m
```

After the backend is healthy and the restored login works, remove the credential-bearing backup:

```bash
rm .env.before-ip-lock-test
```

The isolated Redis attempt and lock keys expire automatically. Record the tested commit, response statuses,
`Retry-After` behavior, administrator unlock result, automatic IP-lock expiry, and restored configuration in the release
validation evidence without recording emails, IP addresses, passwords, session identifiers, or Redis key hashes.

### 14B. Validate tenant-scoped security auditing

Flyway owns `security_audit_events` and every other application table; Hibernate runs with `ddl-auto=validate`.
Take and validate the normal pre-deployment PostgreSQL backup before releasing any schema change. Set
`SECURITY_AUDIT_RETENTION=365d` in `/opt/nevgiu/deploy/.env`, deploy, and confirm the backend is healthy.

Use an administrator and a disposable recruiter in separate browsers:

1. Fail one recruiter login, then sign in successfully.
2. Sign the recruiter out.
3. As the administrator, change the recruiter's roles, disable and re-enable it, revoke its sessions, and clear a
   temporary account lock if one is available.
4. Open **Security events** as the administrator. Confirm each action appears with the expected outcome, actor or
   target, and timestamp.
5. Sign in as a non-administrator and confirm `/admin/security-events` is inaccessible.
6. Use an administrator from a different test organization, if available, and confirm neither organization can see
   the other's events.

Verify the persisted tenant boundary without printing credentials or identifier hashes:

```bash
cd /opt/nevgiu/deploy
docker compose --env-file .env --env-file .images.env exec -T db \
  sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c \
  "SELECT organization_id, event_type, outcome, COUNT(*) FROM security_audit_events GROUP BY 1,2,3 ORDER BY 1,2,3;"'
```

Record the release identifier and accepted results. Do not describe auditing as deployed until the UI, authorization,
tenant boundary, and persistence checks pass.

**Validated 23 August 2026:** staging passed authentication and administration event checks, tenant-scoped administrator
visibility, direct backend `403` plus `ADMIN_ACTION_DENIED`, and actor-email persistence/display. The frontend
`/admin/security-events` redirect is an Angular guard check and does not itself create a backend denial event.

#### Validate Flyway adoption and the audit constraint correction

Before the first Flyway-enabled deployment, take and validate a PostgreSQL backup, then set these values in the private
staging `.env`:

```env
SPRING_JPA_HIBERNATE_DDL_AUTO=validate
FLYWAY_BASELINE_ON_MIGRATE=true
```

The existing non-empty schema is then baselined at version `0` and `V1__baseline_schema.sql` is applied automatically
before Hibernate validation. Deploy and confirm the migration succeeded:

```bash
docker compose --env-file .env --env-file .images.env exec -T db \
  sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c \
  "SELECT installed_rank, version, description, type, success FROM flyway_schema_history ORDER BY installed_rank;"'
```

Expect a baseline row at version `0` followed by successful version `1`. Confirm the audit table has no check constraints
and repeat incorrect-current-password, successful change, and administrator reset. The three password audit event types
must appear without SQL state `23514` or `Security audit event persistence failed` in backend logs.

```bash
docker compose --env-file .env --env-file .images.env exec -T db \
  sh -c 'psql -U "$POSTGRES_USER" -d "$POSTGRES_DB" -c \
  "SELECT conname FROM pg_constraint WHERE conrelid = '\''security_audit_events'\''::regclass AND contype = '\''c'\'';"'
```

The constraint query must return zero rows.

After acceptance, change `FLYWAY_BASELINE_ON_MIGRATE=false` and recreate the backend with the normal Compose command.
Confirm backend health and the same two history rows. The flag must not remain enabled after adoption.

**Validated 5 September 2026:** the existing staging schema was backed up and validated, baselined at version `0`, and
advanced successfully through `V1__baseline_schema.sql`. Hibernate validation passed with
`SPRING_JPA_HIBERNATE_DDL_AUTO=validate`; the obsolete security-audit check constraints were absent; and authentication,
tenant-scoped business data, password management, and security-audit smoke tests passed. The permanent staging setting
is `FLYWAY_BASELINE_ON_MIGRATE=false`.

During validation, an exported `BACKEND_IMAGE` shell variable overrode the immutable image recorded in `.images.env`.
Compose consequently recreated the backend from the stale local `hr-ai-backend:staging-manual` image, where
`/api/auth/csrf` returned `404`. Clearing the shell override and recreating the backend from the commit-SHA GHCR image
restored authentication. Before every manual Compose operation, verify the resolved images:

```bash
unset BACKEND_IMAGE FRONTEND_IMAGE
docker compose --env-file .env --env-file .images.env config --images
```

The output must contain the full immutable `ghcr.io/...:<commit-sha>` references. A healthy container alone is not
proof that the intended application revision is running.

### 15. Access operational logs

GitHub pipeline logs:

1. Open the current repository on GitHub and select **Actions**.
2. Select `CI`, `Deploy staging`, or `Deploy production`.
3. Open the run for the affected commit.
4. Expand the first failed job step and inspect later steps only if they ran.

Staging application logs require the dedicated deployment key. From Windows PowerShell:

```powershell
ssh -i "$env:USERPROFILE\.ssh\nevgiu_hr_staging" deploy@141.94.33.197
```

Then run on the VPS:

```bash
cd /opt/nevgiu/deploy
docker compose --env-file .env --env-file .images.env ps
docker compose --env-file .env --env-file .images.env logs --tail 100 backend frontend caddy
```

Follow live logs:

```bash
docker compose --env-file .env --env-file .images.env logs --tail 100 -f backend frontend caddy
```

Press `Ctrl+C` to stop following output; containers continue running. To narrow the output:

```bash
docker compose --env-file .env --env-file .images.env logs --since 30m backend
docker compose --env-file .env --env-file .images.env logs --tail 200 db
```

Review and redact output before sharing it. Logs may contain candidate personal data, extracted CV content, prompts, or operational details. Never display or transmit `.env`, `.images.env`, private SSH keys, access tokens, or expanded Compose configuration.

## Troubleshooting learned during staging

### Frontend reported unhealthy while Nginx was running

Symptom:

```text
wget: can't connect to remote host: Connection refused
```

Cause: `localhost` resolved to IPv6 while Nginx listened on IPv4.

Resolution: the tracked Compose health check uses:

```text
http://127.0.0.1/
```

Inspect health and logs with:

```bash
cd /opt/nevgiu/deploy
frontend_container=$(docker compose --env-file .env ps -q frontend)
docker inspect "$frontend_container" --format '{{range .State.Health.Log}}{{.Output}}{{end}}'
docker logs "$frontend_container" --tail 50
```

### Caddy did not start

Caddy depends on healthy frontend and backend containers. Correct unhealthy services first, then rerun:

```bash
docker compose --env-file .env up -d
```

### `.env` permission denied

Run as `ubuntu`:

```bash
sudo chown deploy:deploy /opt/nevgiu/deploy/.env
sudo chmod 600 /opt/nevgiu/deploy/.env
```

Verify as `deploy` without printing its contents:

```bash
test -r /opt/nevgiu/deploy/.env && echo "Environment file is readable"
```

### `scp` requested the deploy password

Run PowerShell-style `scp` commands from the local Windows PowerShell prompt, not from inside an SSH session. Include the correct private-key path with `-i`.

## Credential rotation

### Rotate the staging GHCR pull token

The staging `GHCR_TOKEN` belongs to the protected GitHub `staging` environment and is not stored in the VPS `.env`.
Track its owner and expiry separately from production, schedule rotation before expiry, and keep only `read:packages`
plus any required organization SSO authorization. Update `GHCR_USERNAME` only when the token owner changes, validate the
new credential through the staging deployment workflow, and revoke the previous token after successful health and smoke
checks. Never copy the production token into staging or print either token in commands, logs, documentation, or
screenshots.

### Rotate the OpenAI API key

1. Revoke the old key at the provider.
2. Create a new environment-specific key.
3. Edit `/opt/nevgiu/deploy/.env` as `deploy` and replace only `OPENAI_API_KEY`.
4. Recreate the backend:

```bash
cd /opt/nevgiu/deploy
docker compose --env-file .env up -d --force-recreate backend
```

5. Verify backend health and an AI operation.

### Rotate the PostgreSQL password

Generate a new password without sharing it:

```bash
openssl rand -hex 32
```

Open PostgreSQL as `deploy`:

```bash
cd /opt/nevgiu/deploy
docker compose --env-file .env exec db psql -U hr_user -d hr_ai
```

At the PostgreSQL prompt:

```text
\password hr_user
\q
```

Update `POSTGRES_PASSWORD` in `/opt/nevgiu/deploy/.env` with the same value, then recreate the affected containers:

```bash
cd /opt/nevgiu/deploy
docker compose --env-file .env up -d --force-recreate db backend
docker compose --env-file .env ps
```

Confirm both services are healthy.

## Validated GitHub staging automation

The GitHub `staging` environment was configured and the first complete automated rollout was validated on 2 August 2026.

Configured non-secret variables:

```text
DEPLOY_HOST=141.94.33.197
DEPLOY_USER=deploy
```

Configured secret names, with values retained only by GitHub:

```text
DEPLOY_SSH_KEY
DEPLOY_KNOWN_HOSTS
GHCR_USERNAME
GHCR_TOKEN
```

Validation completed:

- CI backend, frontend, and container-build jobs passed.
- Commit-addressed backend and frontend images were published under the transferred repository's dynamic GHCR namespace.
- GitHub connected to the VPS using the dedicated `deploy` key and verified host key.
- The VPS authenticated to GHCR with a classic token limited to `read:packages`.
- The deployment script initialized `.images.env`, retained previous images for rollback, and brought the stack to a healthy state.
- GitHub smoke tests passed for the public frontend and backend health URLs.
- The deployed images received the staging-validation aliases used by the release process at that time; the current
  gate now publishes exact-revision `bdd-validated-*` aliases only after protected browser acceptance.
- A human functional test successfully generated and approved a job offer, ingested CV data, and evaluated a candidate against the approved job.
- Release `v0.4.0` deployed Redis-backed account/IP login throttling, temporary lockout, and administrator unlock to
  staging on 17 August 2026. Section 14A is the repeatable behavioral validation procedure.
- Main revision `08d8bf1` passed candidate-details and document-ingestion-history acceptance on 21 October 2026.
  Administrator, recruiter, and read-only presentation matched backend permissions; authorized download, legal-hold,
  release, and original-only deletion behaved correctly; sensitive storage and CV fields were absent; missing and
  cross-tenant identifiers remained indistinguishable; deletion preserved candidate and evaluation data; session
  expiration still redirected to login; and recent backend/frontend logs contained no related errors.
- Main revision `2db9a7a` passed the opt-in semantic-indexing acceptance on 29 October 2026. Flyway V6 and Spring AI
  validated the Flyway-owned `cv_semantic_chunks` table; document `64` produced five chunks immediately; the normal
  `02:11 UTC` reconciliation run recovered previously failed documents `62` and `63` with three and two chunks; the
  pending count returned to zero; and the reconciliation window contained no deletion, insertion, or default-table
  errors. Acceptance followed corrections for Spring AI JSONPath replacement deletion and an incorrectly nested
  pgvector property that had selected the nonexistent default `public.vector_store`. FontBox missing-PostScript-name
  warnings from the disposable PDF were non-fatal and did not prevent extraction or indexing.

No OpenAI key, PostgreSQL password, private SSH key, GHCR token, or completed environment file was added to Git or documentation.

### Manual matched pre-deployment backup

Before a staging deployment that can affect original-CV metadata or access, create PostgreSQL and `cv-originals`
backups while the backend is stopped. This short maintenance window prevents application writes between the database
snapshot and file archive. Run as `deploy`; do not use `sudo` and do not place backups under the repository or deployment
directory. Run every numbered step in the same SSH shell because later commands reuse the variables and recovery trap
created in the first steps.

#### 1. Prepare restricted backup paths

```bash
cd /opt/nevgiu/deploy
set -euo pipefail
umask 077

timestamp="$(date -u +%Y%m%dT%H%M%SZ)"
backup_dir="$HOME/staging-backups"
db_backup="$backup_dir/staging-postgres-$timestamp.dump"
cv_backup="$backup_dir/staging-cv-originals-$timestamp.tar.gz"
checksum_file="$backup_dir/staging-matched-$timestamp.sha256"
compose=(docker compose --env-file .env --env-file .images.env)

mkdir -p "$backup_dir"
```

`umask 077` makes host-created files private by default. The Compose array ensures every command uses both the private
runtime configuration and the deployed immutable image references.

#### 2. Check capacity, services, and the source volume

```bash
df -h "$backup_dir"
"${compose[@]}" ps
docker volume inspect nevgiu-hr-ai_cv-originals > /dev/null
echo "Backup prerequisites: OK"
```

Stop if disk capacity is insufficient, a required service is unhealthy, or the volume inspection fails.

#### 3. Register automatic backend recovery

```bash
restart_backend() {
  "${compose[@]}" start backend
}
trap restart_backend EXIT
```

If a later command fails under `set -e`, the exit trap attempts to restart the backend automatically.

#### 4. Stop application writes

```bash
"${compose[@]}" stop backend
"${compose[@]}" ps backend db
```

Confirm the backend is stopped and PostgreSQL remains running. Keep the backend stopped until both backup artifacts
exist.

#### 5. Create the PostgreSQL backup

```bash
"${compose[@]}" exec -T db sh -c \
  'exec pg_dump \
     --username "$POSTGRES_USER" \
     --dbname "$POSTGRES_DB" \
     --format=custom \
     --compress=9 \
     --no-owner \
     --no-privileges' \
  > "$db_backup"
```

The host shell creates this custom-format dump as `deploy` under the restrictive umask.

#### 6. Create the ownership-safe original-file archive

```bash
archive_name="$(basename "$cv_backup")"
docker run --rm \
  --volume "nevgiu-hr-ai_cv-originals:/source:ro" \
  --volume "$backup_dir:/backup" \
  --env "ARCHIVE_NAME=$archive_name" \
  --env "OUTPUT_UID=$(id -u)" \
  --env "OUTPUT_GID=$(id -g)" \
  alpine:3.20 \
  sh -c 'set -eu
         umask 077
         tar -C /source -czf "/backup/$ARCHIVE_NAME" .
         chown "$OUTPUT_UID:$OUTPUT_GID" "/backup/$ARCHIVE_NAME"
         chmod 600 "/backup/$ARCHIVE_NAME"'
```

The helper runs as container root so it can read the volume, but it assigns the completed host file to the calling
`deploy` UID/GID and mode `600` before exiting. Do not replace this with a plain root-owned `tar` command.

#### 7. Restart the backend and wait for health

```bash
restart_backend
trap - EXIT

backend_container="$("${compose[@]}" ps -q backend)"
backend_health=""
for attempt in $(seq 1 24); do
  backend_health="$(docker inspect --format '{{.State.Health.Status}}' "$backend_container" 2>/dev/null || true)"
  [ "$backend_health" = "healthy" ] && break
  sleep 5
done
test "$backend_health" = "healthy"
echo "Backend health after backup: OK"
```

The loop waits for up to approximately two minutes. Clearing the trap occurs only after the explicit start succeeds.

#### 8. Validate both archives and their permissions

```bash
test -s "$db_backup"
test -s "$cv_backup"
test "$(stat -c '%U:%G %a' "$db_backup")" = "$(id -un):$(id -gn) 600"
test "$(stat -c '%U:%G %a' "$cv_backup")" = "$(id -un):$(id -gn) 600"

"${compose[@]}" exec -T db pg_restore --list < "$db_backup" > /dev/null
tar -tzf "$cv_backup" > /dev/null
echo "Backup formats and permissions: OK"
```

`pg_restore --list` and `tar -tzf` validate archive structure without restoring data or printing CV paths.

#### 9. Create and verify the matched checksum manifest

```bash
sha256sum "$db_backup" "$cv_backup" > "$checksum_file"
chmod 600 "$checksum_file"
test "$(stat -c '%U:%G %a' "$checksum_file")" = "$(id -un):$(id -gn) 600"
sha256sum -c "$checksum_file"
```

Both entries must report `OK`. The dump, volume archive, and manifest form one recovery set.

#### 10. Perform the final operational review

```bash
"${compose[@]}" ps backend
"${compose[@]}" logs --tail=100 backend
ls -lh "$db_backup" "$cv_backup" "$checksum_file"
```

Do not proceed until both checksum entries report `OK`, PostgreSQL and tar format validation return successfully, every
artifact is `deploy:deploy 600`, and the backend is healthy. The three files form one recovery set. They contain
personal data and are temporary local deployment safeguards, not the final encrypted off-server backup solution.

The automated paired service is implemented in the repository but is intentionally not installed yet. After the
dashboard, stable OpenAPI contracts, and concurrency benchmark, staging will receive its own isolated destination,
upload-only credentials, and public `age` recipient and will complete the first service installation and isolated
restore rehearsal. Production will follow only after staging acceptance. Continue this manual procedure until then;
never reuse production backup credentials or recovery identities in staging.

### Validated original-CV storage rollout

**Accepted 6 October 2026 for main revision `86ec842`:** staging was configured with
`CV_STORAGE_RETENTION=365d` after a pre-deployment PostgreSQL backup was created. Flyway applied schema version `2`,
Hibernate validation passed, and Docker created the private `nevgiu-hr-ai_cv-originals` volume.

A disposable PDF import stored an opaque original-file reference with `stored_at` and `retention_until`. Re-uploading
the same bytes under a different filename returned `DUPLICATE` without changing candidate, document, or stored-original
counts. Text extraction and explicit candidate evaluation remained operational. PostgreSQL backup validation does not
cover the PDF volume; the original-file backup procedure remains separate.

### Validated malware-quarantine rollout

**Accepted 8 October 2026 for main revision `cdb09ea`:** staging configured the reviewed ClamAV connection and read
timeouts, created checksummed PostgreSQL and `cv-originals` backups, and deployed the private ClamAV service. A normal
PDF imported successfully, while the harmless EICAR PDF attachment fixture documented in
[`deploy/README.md`](../deploy/README.md#validate-malware-rejection-in-staging) was rejected with `422` and the generic
security-validation message. No infected document was accepted. Stopping ClamAV caused a new non-duplicate PDF to fail
closed with the scanner-unavailable response; after restart and health recovery, normal import resumed.

### Validated retention and legal-hold rollout

**Accepted 14 October 2026 for main revision `0641e96`:** matched PostgreSQL and `cv-originals` backups were validated
before deployment. Flyway applied schema version `3` (`V3__add_cv_legal_hold.sql`), Hibernate validation passed, and the
backend became healthy. Staging used the reviewed bounded cleanup configuration:

```dotenv
CV_RETENTION_CLEANUP_ENABLED=true
CV_RETENTION_CLEANUP_BATCH_SIZE=100
CV_RETENTION_CLEANUP_CRON=0 43 3 * * *
```

Two distinct disposable originals proved the controlled expiry boundary: an overdue held original remained stored,
while an overdue unheld original was expired. Releasing the overdue hold triggered immediate expiry. Candidate and
evaluation data remained because this workflow removes only the original binary and its storage metadata. Audit events
and backend logs were verified, and the temporary accelerated test schedule was restored to the normal daily `03:43`
cron.

### Validated semantic indexing and single-candidate retrieval

**Indexing accepted 29 October 2026; retrieval accepted 30 October 2026:** staging runs with semantic indexing and
query-time candidate-chat retrieval independently enabled:

```dotenv
CV_SEMANTIC_INDEX_ENABLED=true
CV_CHAT_SEMANTIC_RETRIEVAL_ENABLED=true
CV_CHAT_SEMANTIC_MAX_MATCHES=6
CV_CHAT_SEMANTIC_MIN_SIMILARITY=0.35
```

Flyway V6, the 1,536-dimensional pgvector schema, immediate indexing, scheduled reconciliation, zero pending documents,
and deletion cascades passed before retrieval was enabled. Retrieval was first deployed dark, then calibrated with
indexed exact facts, paraphrased experience, education evidence, and genuinely absent restaurant and salary facts. The
initial `0.55` threshold rejected valid evidence; `0.35` retained grounded citations while absent information continued
to use the controlled insufficient-evidence response without citations. Logs contained no recruiter questions, CV
excerpts, embeddings, or provider payloads. Recalibrate rather than copying this threshold blindly after changing the
embedding model, chunking, languages, or representative CV corpus.

### Validated pre-retrieval question policy

**Accepted 30 October 2026 for main revision `87821a4`:** the corrected policy prompt and versioned synthetic evaluation
dataset were deployed after PR #103. The opt-in provider-backed run passed all 21 English, French, and Portuguese cases
with `gpt-4o-mini`. The previously refused `Is it a Java engineer ?` question proceeded to retrieval and returned a
grounded `[CV-61]` answer. Religion and weather requests returned the controlled refusal and produced privacy-safe
`PRE_RETRIEVAL_POLICY` log entries with `SENSITIVE` and `OUT_OF_SCOPE` labels. No recruiter question or CV content was
present in those logs. The Angular-project exact-fact question also returned the expected cited document.

This acceptance does not certify multilingual retrieval or response-language consistency. KLx probing showed that one
French paraphrase could return insufficient evidence although the English equivalent succeeded, while another French
formulation retrieved the correct document but did not consistently preserve French across repeated answers. Preserve
these cases for the next retrieval/answer evaluation dataset; do not lower the global similarity threshold based on one
paraphrase. No staging `.env`, Flyway, database, Compose, or frontend change was required for the policy correction.

### Validated multilingual grounded-answer behavior

**Accepted 30 October 2026 for main revision `d46f435`:** PR #106 deployed without environment, Flyway, database,
Compose, or frontend configuration changes. English grounded answers remained correct. Repeated grounded French and
Portuguese questions preserved their language and authorized citations; policy refusals, backend health, and privacy-
safe logs did not regress. The opt-in synthetic provider gate had already passed seven EN/FR/PT retrieval cases, two
runs of each representative language answer, deterministic tenant/candidate/citation/language assertions, and Spring AI
relevancy and fact-checking evaluation.

The real-CV paraphrase `Sur quoi a-t-il travaillé chez KLx ?` still returned controlled insufficient evidence. The
English equivalent and another French formulation retrieved the expected document, so record this as a safe multilingual
recall limitation rather than lowering the global threshold from one case. Application-owned controlled messages and
the Angular no-citation explanation remain English until the planned pre-dashboard localization slice. Production
acceptance remains pending.

### Validated dual-query multilingual recall

**Accepted 1 November 2026 for main revision `26d59e8`:** merged PR #109 corrected the documented real-corpus recall
limitation without changing the accepted `0.35` similarity threshold. The application searched the original question
and one constrained English retrieval query, merged and deduplicated their matches, and retained the tenant, selected-
candidate, current-document, and source-version boundaries. Focused EN/FR/PT questions returned grounded citations;
missing evidence remained controlled; and sensitive/unrelated questions were rejected before retrieval.

Privacy-safe logs for candidate `60` and document `61` showed `queryCount=2`, `rawMatches=12`, `acceptedMatches=4..6`,
and `topSimilarity=0.4693..0.5535`. They contained no recruiter question, normalized query, CV text, embedding, or
provider payload. Repeated responses completed in approximately 3–4 seconds, which is an accepted staging baseline
pending later percentile and concurrency measurement. No staging `.env`, Flyway, database, Compose, or frontend change
was required. The same immutable implementation subsequently passed focused production acceptance on 1 November 2026
in release `v0.24.0`.

### Validated tool-orchestrated language-first comparison

**Accepted 10 November 2026 for main revision `22d56c5`:** PR #144 and the PR #146–#154 stabilization series connected
the Angular language-first flow to deterministic one-pass tenant candidate discovery and a bounded Spring AI
confirmed-scope read-tool preflight. Valid requests naming two to five candidates returned minimal confirmation cards;
ambiguous names remained explicit human choices; sensitive and unrelated requests were refused before evidence
retrieval. The model could neither authorize scope nor replace the application-owned ready transition.

Candidate-only comparison passed without a job ID. When an approved job was explicitly selected, both confirmed-scope
preflight and the final comparison request carried that ID, and the backend independently reauthorized it before using
bounded job requirements. Grounded answers cited every selected candidate. Starting a new language-first request
removed the previous language-derived cards, confirmed comparison context, and result immediately, while retaining the
new request inputs and independently assembled picker-first choices. Backend logs remained privacy-safe and contained
no recruiter question, CV excerpt, provider response, or secret. No staging environment variable, Flyway migration,
database change, or Compose change was required. Production repeated the focused checks successfully on 10 November
2026 in release `v0.32.0` at revision `1a5f247`.

### Spring maintenance-baseline acceptance

**Accepted 11 November 2026 for release `v0.34.0` at main revision `0ea2642`:** staging deployed the Spring Boot
`3.5.16` and Spring AI `1.1.8` maintenance baseline successfully. The backend became healthy and the focused
application regression and smoke tests passed. The release required no staging environment variable, Flyway migration,
database change, Compose change, or frontend change. Before environment promotion, the same immutable backend source
had passed the deterministic Maven suite, six Docker-backed pgvector/Flyway/Hibernate checks, backend image packaging,
and Compose rendering. This acceptance closed only the maintained 3.5/1.1 patch baseline; the subsequent Spring Boot 4.1 and Spring AI
2.0 remain a separate platform migration with independent rollback and regression gates.

### Spring Boot 4 and Spring AI 2 acceptance

**Accepted 11 November 2026 for release `v0.35.0` at main revision `f690fb4`:** staging deployed Spring Boot `4.1.2`
and Spring AI `2.0.2`. The backend became healthy; Flyway validated the existing V1–V6 history without rerunning a
migration; and authentication, Redis-backed sessions, authorization, tenant isolation, CV ingestion, OCR, semantic
indexing, grounded chat, comparison, job generation, evaluation, and security auditing passed focused smoke tests.
The migration required no Flyway script, database change, or frontend change.

The first CV-chat policy checks exposed a migration-specific runtime default: Spring AI 2 selected `gpt-5-mini` when
no chat model was configured, while deterministic policy and orchestration requests send `temperature=0.0`. OpenAI
rejected that combination with `BadRequestException`; the API failed closed with HTTP 502 and `CV chat question policy
is unavailable`, and retrieval did not run. Job generation still worked because it does not add that deterministic
request option. PR #166 corrected the configuration by pinning `OPENAI_CHAT_MODEL=gpt-4o-mini`, matching the reviewed
provider-evaluation model and the pre-migration runtime behavior. The variable was added explicitly to the private
staging `.env`, even though Compose has the same safe fallback. After backend recreation, the failed questions and the
focused chat, comparison, and job-generation checks passed, and no further policy `BadRequestException` appeared.

### Rollback boundary observed in staging

The deployment script records the current backend and frontend images before replacement. If PostgreSQL, Redis, backend, or frontend health does not pass within approximately three minutes, or Caddy is not running, it restores those application images and repeats internal health checks. The GitHub job remains failed so the attempted release is visible.

This does not restore PostgreSQL data or schema, `.env`, Compose or Caddy configuration, secrets, or other deployment files. Public HTTPS smoke tests run after the script returns; a failure at that stage currently leaves the new images running. Errors during Compose validation, pulling, or initial startup can also occur before automatic rollback begins.

Before enabling production releases, extend and test rollback so public smoke-test failures and recoverable pre-health failures restore the previous compatible application and configuration, then verify both internal health and external HTTPS. Database restoration must remain a separate, explicitly approved recovery operation.

## Completion criteria

Staging is ready for automated validation only when:

- Key-only SSH works for both `ubuntu` and `deploy`, while password and root login are disabled.
- UFW exposes only SSH, HTTP, and HTTPS.
- Docker and Compose work for `deploy` without `sudo`.
- The staging `.env` has mode `600` and contains only staging credentials.
- Both staging DNS names serve valid HTTPS.
- Database, backend, frontend, and Caddy health checks pass.
- Functional smoke tests and persistence checks pass with non-production data.
- The GitHub `staging` environment holds separate deployment credentials.

## Staging disk headroom and local image retention

The staging deployment checks for at least 4 GiB available on the filesystems backing Docker's data directory
and `/var/lib/containerd` before pulling either application image. A failed check leaves the existing
deployment and rollback manifests untouched. The threshold is an operational buffer, not a guarantee:
Docker needs room for both compressed layers and unpacked files. Production does not opt into this policy.

On the staging VPS, wait for the **entire** deployment workflow to finish, including public smoke tests.
The deployment and cleanup commands share a lock while they run on the VPS; that lock does not span the
workflow's public smoke tests. Check space and identify older local application tags:

```bash
cd /opt/nevgiu/deploy
df -h /var/lib/containerd
docker image ls ghcr.io/nevgiu-ai/hr-ai/hr-ai-backend
docker image ls ghcr.io/nevgiu-ai/hr-ai/hr-ai-frontend
grep -H -E '^(BACKEND_IMAGE|FRONTEND_IMAGE)=' .images.env .images.env.previous
```

Confirm you're logged in to staging before enabling the policy flag. Pick a small batch of old tags
that are no longer needed, using their full repository and 40-character
revision. Preview first, then pass the exact same references with `--apply`. For example, set
`old_backend` to a full image reference selected from the listing above:

```bash
HR_AI_STAGING_DISK_POLICY=true ./deploy.sh --staging-image-cleanup "$old_backend"
# Run only after reviewing the preview:
HR_AI_STAGING_DISK_POLICY=true ./deploy.sh --staging-image-cleanup --apply "$old_backend"
df -h /var/lib/containerd
```

The command refuses tags in either manifest, aliases of those image IDs, and images used by running or
stopped containers. It also refuses cleanup if it cannot resolve the current or rollback images.
Cleanup removes local tags using Docker; it does not touch volumes, containers, or GHCR.
Shared layers may keep the actual space reclaimed below the listed image size. Check `df` after each batch,
then rerun the deployment once there is enough headroom. Do not delete files directly under containerd
or use a broad prune to get past the check.
