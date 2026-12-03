# Pearl Society — Setup, SMTP & Admin Provisioning Guide

> **Phase 2 — Local Development, Google SMTP & Trusted First-Admin Provisioning**

---

## 1. Local MySQL & Backend Setup

### Prerequisites
- **Java 21** (JDK)
- **Docker & Docker Compose**
- **Node.js 18+** (for the Next.js frontend)

### Environment Variables

Copy `.env.example` to `.env` (never commit `.env`) and set local values:

| Variable | Description | Local Default / Example |
|---|---|---|
| `DB_HOST` | MySQL host | `localhost` |
| `DB_PORT` | MySQL port | `3306` |
| `DB_NAME` | Database name | `pearl_society` |
| `DB_USER` | Database user | `pearl_dev` |
| `DB_PASSWORD` | Database password | `pearl_dev_password` |
| `JWT_SECRET` | Base64-encoded random secret (≥ 32 decoded bytes) | Generate with `openssl rand -base64 32` |
| `OTP_PEPPER` | Server-side HMAC pepper (≥ 32 characters) | Generate with `openssl rand -hex 32` |
| `ACCESS_TOKEN_MINUTES` | Access JWT lifetime | `15` |
| `REFRESH_TOKEN_DAYS` | Refresh session lifetime | `7` |
| `REFRESH_COOKIE_SECURE` | `Secure` flag on `ps_refresh` cookie (`true` in HTTPS/cloud) | `false` |
| `REFRESH_COOKIE_SAME_SITE` | `SameSite` attribute (`Lax` local, `None` cross-origin HTTPS) | `Lax` |
| `CORS_ALLOWED_ORIGINS` | Comma-separated allowed frontend origins | `http://localhost:3000` |
| `SMTP_HOST` | Google SMTP host | `smtp.gmail.com` |
| `SMTP_PORT` | Google SMTP STARTTLS port | `587` |
| `SMTP_USERNAME` | Google account or Workspace email | `noreply@yourdomain` |
| `SMTP_PASSWORD` | 16-character Gmail App Password (from Secret Manager in cloud) | *(required when sending mail)* |
| `SMTP_FROM` | Sender address (`From:` header) | Defaults to `SMTP_USERNAME` |

### Start Local MySQL & Apply Flyway Migrations

```bash
cd backend
docker compose up -d mysql
docker compose ps   # wait until mysql is healthy

# Export required auth secrets for local run
export JWT_SECRET="$(openssl rand -base64 32)"
export OTP_PEPPER="$(openssl rand -hex 32)"

# Start Spring Boot API (Flyway applies V000 and V001 automatically)
./mvnw spring-boot:run -Dspring-boot.run.profiles=local
```

Verify health:
```bash
curl http://localhost:8080/api/v1/health
curl http://localhost:8080/api/v1/health/ready
```

### 1.1 Connecting to TiDB Cloud Starter (TLS, Safe `zsh` Runbook)

Both HikariCP and Flyway share the exact same `spring.datasource` variables (`DB_HOST`, `DB_PORT`, `DB_NAME`, `DB_USER`, `DB_PASSWORD`).
- **Cloud / TiDB profile (`SPRING_PROFILES_ACTIVE=cloud`)**: Flyway locations `classpath:db/migration,classpath:db/migration-tidb`, `DB_PORT` defaults to `4000`, `DB_NAME` defaults to `pearl_society`, and JDBC enforces `sslMode=VERIFY_IDENTITY&enabledTLSProtocols=TLSv1.2,TLSv1.3&serverTimezone=UTC`.
- **Local MySQL profile (`SPRING_PROFILES_ACTIVE=local`)**: Flyway locations `classpath:db/migration,classpath:db/migration-mysql`, `DB_PORT` defaults to `3306`, no Docker required.

> [!IMPORTANT]
> Run all `export` and `read -rs` commands in the **same terminal session** where you run `flyway:repair` and `./mvnw spring-boot:run`. Never embed passwords in JDBC URLs or double-quoted shell strings where `$` or `!` can expand.

**Step 1 — Read-only TiDB verification (run in TiDB Cloud SQL Editor before repairing):**
```sql
SELECT installed_rank, version, description, checksum, success
FROM flyway_schema_history
ORDER BY installed_rank;

SELECT table_name, column_name, column_type, is_nullable, column_default
FROM information_schema.columns
WHERE table_schema = DATABASE()
  AND (
    (table_name = 'societies' AND column_name = 'resident_society_ledger_enabled')
    OR (table_name = 'bank_statement_imports' AND column_name IN ('parser_mode', 'gemini_model'))
    OR (table_name = 'bank_transactions' AND column_name IN ('source_line_number', 'parse_source', 'raw_row_text', 'gemini_model'))
  )
ORDER BY table_name, ordinal_position;
```
Confirm `V000`–`V006` have `success = 1` and `V007` has `success = 0` before running `flyway:repair`.

**Step 2 — Stop any running backend & export credentials safely in `zsh`:**
```zsh
cd /Users/harshitsingh/Desktop/PearlSociety/PearlSociety/backend

# Stop any running local backend instance
pkill -f 'pearl-society-api|spring-boot:run' || true

export SPRING_PROFILES_ACTIVE='cloud'
export DB_HOST='<tidb-host-from-connect-panel>'
export DB_PORT='4000'
export DB_NAME='pearl_society'
export DB_USER='<prefixed-username-from-tidb-connect-panel>'

# Enter password without echoing, shell history, or special-char expansion
IFS= read -rs 'DB_PASSWORD?Enter TiDB password: ' && echo ""
export DB_PASSWORD

# Temporary local smoke-test secrets (replace with Secret Manager in Cloud Run)
export JWT_SECRET="$(openssl rand -base64 32)"
export OTP_PEPPER="$(openssl rand -hex 32)"

# Use 'local' for a TiDB DB smoke test without GCS, or 'gcs' + GCS_BUCKET in Cloud Run
export PROOF_STORAGE_PROVIDER='local'
export REFRESH_COOKIE_SECURE='true'
export CORS_ALLOWED_ORIGINS='http://localhost:3000'

# Preflight check (never prints secrets, usernames, or hosts)
./scripts/db-preflight.sh
```

**Step 3 — Repair failed `V007` (only after Step 1 confirms `V007` is `success = 0`) and start with `cloud` profile:**
```zsh
./mvnw flyway:repair \
  -Dflyway.locations="classpath:db/migration,classpath:db/migration-tidb" \
  -Dflyway.url="jdbc:mysql://${DB_HOST}:${DB_PORT}/${DB_NAME}?sslMode=VERIFY_IDENTITY&enabledTLSProtocols=TLSv1.2,TLSv1.3&serverTimezone=UTC" \
  -Dflyway.user="${DB_USER}" \
  -Dflyway.password="${DB_PASSWORD}"

./mvnw spring-boot:run -Dspring-boot.run.profiles=cloud
```

**Step 4 — Verify readiness & migration history:**
```zsh
curl -i http://localhost:8080/api/v1/health/ready
```
And in TiDB Cloud SQL Editor, confirm `V000`–`V009` all show `success = 1` in `flyway_schema_history`.

> [!CAUTION]
> **If an unexpected migration failure occurs on `V008` or `V009`:** Do **not** blindly run `flyway:repair` and retry. Stop the backend, run `SELECT installed_rank, version, description, success FROM flyway_schema_history` plus `SHOW CREATE TABLE` on the affected table(s), and resolve any partially applied DDL before repairing.

### 1.2 TiDB Cloud Troubleshooting

| Symptom / Error | Likely Cause | Fix |
|---|---|---|
| `Missing user name prefix` | `DB_USER` is missing the TiDB cluster prefix | Copy the exact prefixed username shown in the **TiDB Cloud Console → Connect** panel into `DB_USER`. |
| `Access denied for user ... (using password: YES)` | Wrong password, special characters (`$`, `!`, `\`) mangled by double quotes, or stale env var in another terminal | Re-enter `DB_PASSWORD` using `IFS= read -rs 'DB_PASSWORD?Enter TiDB password: '` in the same terminal session, or reset the password in TiDB Cloud Console. |
| Connection timeout / `Communications link failure` | Current public IP not allowlisted | Add your current IPv4 address (or Cloud Run NAT/egress IP) under **TiDB Cloud Console → Networking / IP Access List**. |
| TLS / `SSLHandshakeException` / hostname mismatch | `DB_HOST` does not match the server certificate SAN or an insecure proxy is intercepting TLS | Keep `sslMode=VERIFY_IDENTITY` (never disable TLS) and verify `DB_HOST` matches the exact hostname in TiDB Connect. |
| `Unknown database 'pearl_society'` | Schema not created yet on TiDB Cloud | In TiDB Cloud SQL Editor, run `CREATE DATABASE IF NOT EXISTS pearl_society CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci;` or set `DB_NAME` to your existing schema. |
| `Unsupported modify column: this column has primary key flag` (on `V006`) | TiDB forbids `MODIFY COLUMN` on PK columns (`email_otp_limits.purpose`) | Resolved in `V006` via `email_otp_limits_v6` rebuild (`VARCHAR(32)` + `CHECK`). |

---

## 2. Google SMTP Configuration (Email OTP Delivery)

Google SMTP is used **only as a mail transport**. OTP generation, HMAC-SHA256 hashing, expiry, single-use enforcement, and rate limiting are owned by the Java backend (`AuthService`).

### 2.1 Option A — Gmail App Password (Development / Staging)
1. Use a dedicated sender Google account (never a personal account).
2. Enable **2-Step Verification** on the Google account.
3. Go to **Google Account → Security → App Passwords** and generate a 16-character App Password for **Mail**.
4. Set environment variables (never commit these values):
   - `SMTP_HOST=smtp.gmail.com`
   - `SMTP_PORT=587`
   - `SMTP_USERNAME=<dedicated-sender@gmail.com>`
   - `SMTP_PASSWORD=<16-char-app-password>`
   - `SMTP_FROM=<dedicated-sender@gmail.com>`

### 2.2 Option B — Google Workspace SMTP Relay (Production Recommended)
1. In Google Workspace Admin Console, configure **SMTP relay service** or use an approved Workspace sender account with an App Password / OAuth relay.
2. Ensure SPF and DKIM records are configured on the sending domain so OTP emails do not land in spam.

### 2.3 Cloud Run & Google Secret Manager
### 2.3 Cloud Run, IAM & Google Secret Manager
Store all sensitive runtime values in **Google Secret Manager**, never in `application-cloud.yml`, `Dockerfile`, or Git:
- `pearl-db-password` → `DB_PASSWORD`
- `pearl-jwt-secret` → `JWT_SECRET`
- `pearl-otp-pepper` → `OTP_PEPPER`
- `pearl-jwt-secret` → `JWT_SECRET` (Base64-encoded, ≥ 32 decoded bytes)
- `pearl-otp-pepper` → `OTP_PEPPER` (≥ 32 characters)
- `pearl-smtp-username` → `SMTP_USERNAME`
- `pearl-smtp-password` → `SMTP_PASSWORD`
- `pearl-smtp-from` → `SMTP_FROM`
- `pearl-gemini-api-key` → `GEMINI_API_KEY`

Mount them as environment variables in Cloud Run (`--set-secrets=...`) and run with `SPRING_PROFILES_ACTIVE=cloud`.
**Cloud Run Service Account IAM (Least Privilege):**
- `roles/secretmanager.secretAccessor` (on the 7 secrets above)
- `roles/cloudsql.client` (on the target Cloud SQL MySQL 8.0 instance)
- `roles/storage.objectUser` (on the private `GCS_BUCKET` only)
- `roles/logging.logWriter` (for Cloud Logging)

Mount secrets as environment variables in Cloud Run (`--set-secrets=...`) and run with `SPRING_PROFILES_ACTIVE=cloud`. On startup, `ProductionConfigValidator` fails fast—listing variable names only, never secret values—if any required secret, `GCS_BUCKET`, `REFRESH_COOKIE_SECURE=true`, or non-wildcard `CORS_ALLOWED_ORIGINS` is missing.

---

## 3. Trusted First-Admin Provisioning (Operator Process)

> [!CAUTION]
> **Never** expose a public `first-user-is-admin` endpoint, **never** accept `role` from public signup, and **never** commit admin credentials or demo users in Flyway migrations.

To bootstrap the initial `admin` for a newly created society:

1. **Create the society and flats** (operator SQL against the target database after Flyway migrations have run):
   ```sql
   INSERT INTO societies (name, slug, registration_number, upi_id, bank_name, bank_ifsc, active)
   VALUES ('Pearl Society', 'pearl-society', 'MAH/MUM/HSG/2021/8892', 'pearlsociety@hdfcbank', 'HDFC Bank', 'HDFC0000240', TRUE);
   ```
2. **Have the designated society admin sign up normally** via `POST /api/v1/auth/signup` and **verify their email** via `POST /api/v1/auth/otp/verify` using their real email address.
3. **Verify the user row exists and `email_verified = TRUE`**:
   ```sql
   SELECT id, email, email_verified, account_status
   FROM users
   WHERE normalized_email = 'admin@yourdomain.in';
   ```
4. **Generate an Argon2id password hash** (never put a plaintext password in migrations, seed files, source code, or committed SQL):
   ```bash
   cd backend
   ./mvnw -q compile exec:java -Dexec.mainClass="in.pearlsociety.auth.AdminHashGenerator"
   ```
   Paste the resulting `$argon2id$...` hash into the SQL below (set `must_change_password = TRUE` if issuing a temporary password):
5. **Provision the active `admin` membership and credential** in a single transaction with an audit entry:
   ```sql
   START TRANSACTION;

   INSERT INTO society_memberships (society_id, user_id, role, status, approved_at)
   SELECT s.id, u.id, 'admin', 'active', UTC_TIMESTAMP(6)
   FROM societies s
   JOIN users u ON u.normalized_email = 'admin@yourdomain.in'
   WHERE s.slug = 'pearl-society'
     AND u.email_verified = TRUE
     AND u.account_status = 'active';

   SET @admin_membership_id = LAST_INSERT_ID();

   INSERT INTO admin_credentials (society_id, membership_id, password_hash, must_change_password)
   SELECT s.id, @admin_membership_id, '$argon2id$v=19$m=16384,t=2,p=1$REPLACE_WITH_GENERATED_HASH', TRUE
   FROM societies s
   WHERE s.slug = 'pearl-society';

   INSERT INTO audit_logs (society_id, actor_user_id, action, entity_type, entity_id, details)
   SELECT s.id, NULL, 'membership.admin_bootstrapped', 'society_membership', @admin_membership_id,
          JSON_OBJECT('operator', 'manual_bootstrap', 'email', 'admin@yourdomain.in')
   FROM societies s
   WHERE s.slug = 'pearl-society';

   COMMIT;
   ```
5. Once bootstrapped, this admin can approve resident join requests and assign `treasurer` roles via the authenticated admin APIs (`POST /api/v1/admin/societies/{societyId}/memberships/{membershipId}/approve` and `/treasurer`).

---

## 4. Private Proof Storage (GCS & Local)

- **Local development (`SPRING_PROFILES_ACTIVE=local`)**: `PROOF_STORAGE_PROVIDER=local` stores files under `LOCAL_PROOF_STORAGE_ROOT` (default `${java.io.tmpdir}/pearl-society-proofs`).
- **Cloud Run (`SPRING_PROFILES_ACTIVE=cloud`)**: `application-cloud.yml` enforces `pearl.storage.provider=gcs` and `GCS_BUCKET`.
- **GCS IAM & Privacy**:
  - Create a **private** GCS bucket with **Uniform Bucket-Level Access** and **Public Access Prevention (`enforced`)**. Never grant `allUsers` or `allAuthenticatedUsers`.
  - Grant the Cloud Run runtime service account `roles/storage.objectUser` on that bucket only.
  - Proofs are never served directly from GCS; clients download via the authenticated backend endpoint `GET /api/v1/societies/{societyId}/payments/submissions/{submissionId}/proof`, which verifies either active `admin`/`treasurer` role or submitting resident ownership in the same society.
- **Supported Proof Formats & Validation**:
  - `PNG`, `JPEG`, `WEBP`, `PDF` up to **5 MB** (`5,242,880` bytes).
  - MIME type is detected from file magic bytes (`FileSniffer`), never trusted from the client's `Content-Type` header or filename.

---

## 5. Gemini AI Extraction & Bank Statement Limitations

- **Gemini Configuration**: Set `GEMINI_API_KEY` (via Google Secret Manager in Cloud Run), `GEMINI_MODEL` (default `gemini-3.5-flash-lite`), and `GEMINI_ENDPOINT`. If `GEMINI_API_KEY` is unset or Gemini fails/times out, the backend routes the submission to `pending_review` without fabricating data.
- **Gemini Configuration**: Set `GEMINI_API_KEY` (via Google Secret Manager in Cloud Run; sent in `x-goog-api-key` header, never in URL query strings), `GEMINI_MODEL` (default `gemini-3.5-flash-lite`), `GEMINI_ENDPOINT`, `GEMINI_TIMEOUT_SECONDS` (default `25`), `GEMINI_MAX_RETRIES` (default `2`), and `GEMINI_RATE_LIMIT_PER_MINUTE` (default `30`). If `GEMINI_API_KEY` is unset or Gemini fails/times out, the backend routes the submission to `pending_review` without fabricating data.
- **Bank Statement Import (CSV & PDF)**:
  - Max file size **10 MB**. Only clearly identified **credit** transactions are imported; debits/withdrawals are skipped, and ambiguous rows are flagged in `parse_warnings` without guessing.
  - Max file size **10 MB**. Only clearly identified **credit** transactions are imported; debits/withdrawals are skipped, and ambiguous rows (including multi-UTR PDF lines) are flagged in `parse_warnings` without guessing.
  - **Known PDF limitations**: Text-based PDFs are parsed with Apache PDFBox (plus optional Gemini assistive parsing for ambiguous rows). Scanned/image-based or encrypted PDFs without extractable text are preserved privately with `import_status = "completed_with_warnings"`, `unreadable_pdf = true`, `manual_review_required = true`, and `transactions_imported = 0`—admins can review warnings or export a CSV statement from their bank portal.

---

## 6. Retention, Migrations, Backup/Restore & Troubleshooting

### 6.1 Data Retention & Cleanup
- **Auth artifacts (`OtpCleanupJob`)**: Runs daily at `03:20 UTC` (`@EnableScheduling`) to purge expired `email_otps` (> 30 days), stale `email_otp_limits` (> 1 day), expired `pending_resident_signups` (> 1 day), and expired/revoked `auth_sessions` (> 30 days).
- **Financial proofs & bank statements**: Failed DB writes trigger immediate `storage.deleteQuietly(objectKey)`. Committed `payment_submissions` proofs and `bank_statement_imports` PDFs/CSVs are retained for society audit/tax compliance (configure GCS Bucket Lifecycle rules to transition objects to Nearline/Coldline after 365 days; delete only per society statutory retention policy).

### 6.2 Flyway Migrations & Cloud SQL Backups
- **Migrations**: Flyway applies `V000`–`V009` automatically on startup (`ddl-auto: validate` verifies Hibernate compatibility). Never edit an already-applied migration; always add a new forward-only `V0xx__*.sql` file.
- **Backups & Restore**: Enable Cloud SQL automated daily backups + Point-in-Time Recovery (PITR) binary logging. Before running a new migration in staging/production, take an on-demand Cloud SQL snapshot (`gcloud sql backups create`). To restore, restore into a new Cloud SQL instance/clone first, verify schema/ledger totals, then cut over `DB_HOST`.

### 6.3 Logs & Troubleshooting
- **Correlation**: Every HTTP response includes `X-Request-Id`, which is bound to SLF4J MDC (`[%X{requestId:-}]`) and written to `audit_logs.request_id`.
- **No-leak policy**: OTP codes, `JWT_SECRET`, `OTP_PEPPER`, `SMTP_PASSWORD`, `GEMINI_API_KEY`, and raw `MailException` bodies are never logged.
- **Common failures**:
  - `503 EMAIL_DELIVERY_FAILED` on OTP request: Check `SMTP_USERNAME`, `SMTP_PASSWORD` (App Password), `SMTP_FROM`, and Google SMTP 2FA/relay status; OTP rows are rolled back automatically.
  - Startup `IllegalStateException: Invalid cloud configuration`: Verify all missing variable names listed in the startup error are mounted from Secret Manager.
  - `500 STORAGE_ERROR` on proof upload/view: Verify `GCS_BUCKET` and `roles/storage.objectUser` on the Cloud Run service account.

---

## 7. Production Deployment Runbook (Cloudflare Pages + Render + TiDB + Brevo + R2)

### 7.1 Target Stack & Architecture
- **Frontend**: Next.js static export (`output: 'export'`, built to `out/`) hosted on **Cloudflare Pages**.
- **Backend**: Java 21 Spring Boot (`backend/Dockerfile`) hosted on **Render** as a Docker Web Service (`render.yaml`), binding `0.0.0.0:${PORT}` with readiness health check at `/api/v1/health/ready`.
- **Database**: Existing **TiDB Cloud Starter** MySQL-compatible cluster (`DB_PORT=4000`, `sslMode=VERIFY_IDENTITY`, Flyway locations `classpath:db/migration,classpath:db/migration-tidb`).
- **OTP Email**: **Brevo Transactional Email API** over HTTPS (`MAIL_PROVIDER=brevo`), avoiding SMTP port blocks on PaaS hosts while retaining `smtp` for local dev.
- **Proof & Statement Storage**: Private **Cloudflare R2** bucket via S3-compatible API (`PROOF_STORAGE_PROVIDER=r2`), served only through authenticated backend endpoints.
- **AI**: **Google Gemini API** called strictly from the backend (`GEMINI_API_KEY`).

### 7.2 Render Backend Environment Variables & Secrets
Configure these environment variables in the Render service dashboard (never commit values):
- **Core & Auth**: `SPRING_PROFILES_ACTIVE=cloud`, `PORT` (injected by Render), `JWT_SECRET` (Base64 >= 32 bytes), `OTP_PEPPER` (>= 32 chars), `ACCESS_TOKEN_MINUTES=15`, `REFRESH_TOKEN_DAYS=7`, `REFRESH_COOKIE_SECURE=true`, `REFRESH_COOKIE_SAME_SITE=None`
- **CORS**: `CORS_ALLOWED_ORIGINS=https://<your-pages-project>.pages.dev` (plus your custom domain if configured; comma-separated, never `*`)
- **TiDB Cloud**: `DB_HOST`, `DB_PORT=4000`, `DB_NAME=pearl_society`, `DB_USER`, `DB_PASSWORD`
- **Brevo**: `MAIL_PROVIDER=brevo`, `BREVO_API_KEY`, `BREVO_SENDER_EMAIL` (verified in Brevo), `BREVO_SENDER_NAME=Pearl Society`
- **Cloudflare R2**: `PROOF_STORAGE_PROVIDER=r2`, `R2_ENDPOINT` (or `R2_ACCOUNT_ID`), `R2_BUCKET`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_REGION=auto`
- **Gemini AI**: `GEMINI_EXTRACTION_ENABLED=true`, `GEMINI_API_KEY`, `GEMINI_MODEL=gemini-3.5-flash-lite`, `GEMINI_ENDPOINT=https://generativelanguage.googleapis.com/v1beta`, `GEMINI_TIMEOUT_SECONDS=25`, `GEMINI_MAX_RETRIES=2`, `GEMINI_RATE_LIMIT_PER_MINUTE=30`

### 7.3 TiDB Cloud Networking
- In TiDB Cloud Console -> Cluster -> **Networking / IP Access List**, add Render's outbound IP addresses (available in the Render service's **Outbound IPs** panel) or temporary CIDR during setup, and enforce TLS (`sslMode=VERIFY_IDENTITY`).
- Do **not** drop, reset, or modify applied Flyway migrations (`V000`–`V009`).

### 7.4 Brevo Transactional Email Setup
- Verify your sender email/domain in Brevo (**Senders, Domains & Dedicated IPs**) and create a v3 API key (`BREVO_API_KEY`).
- Set `MAIL_PROVIDER=brevo`, `BREVO_API_KEY`, `BREVO_SENDER_EMAIL`, and `BREVO_SENDER_NAME`.
- If Brevo fails (e.g. 401/429/5xx), `BrevoEmailSender` logs only the HTTP status and rolls back the pending OTP row so users are not locked out.

### 7.5 Private Cloudflare R2 Bucket Setup
- Create a **private** R2 bucket (`pearl-society-proofs` or similar); do **not** enable `r2.dev` public URLs or custom public domains.
- Create an **R2 API Token** with **Object Read & Write** scoped strictly to that single bucket.
- Copy the S3 endpoint (`https://<ACCOUNT_ID>.r2.cloudflarestorage.com`), Access Key ID, and Secret Access Key into Render secrets (`R2_ENDPOINT`, `R2_BUCKET`, `R2_ACCESS_KEY_ID`, `R2_SECRET_ACCESS_KEY`, `R2_REGION=auto`).

### 7.6 Gemini API Privacy & Cost Controls
- `GEMINI_EXTRACTION_ENABLED` defaults to `false`; when disabled or when `GEMINI_API_KEY` is unset, uploads succeed and route safely to `pending_review` for manual admin verification.
- `GEMINI_API_KEY` stays strictly on the Render backend; the frontend never calls Gemini directly, and raw model output, prompts, UTRs, and document contents are never logged or persisted.
- **Unpaid / Free Tier Prohibition for Real Financial Data**: Do **not** send real payment proofs, UTRs, or bank statements to Gemini's unpaid/free tier. Operators must use **only synthetic or redacted data** on the free tier and must review Google's current Gemini API data-use terms (and enable a paid billing-enabled tier with appropriate data-retention settings) before processing real financial documents.
- `ReconciliationService` omits resident/payer names (`payerName=null`) from candidate match payloads sent to `GeminiMatchProposer`.
- All AI outputs remain **advisory**: deterministic backend rules verify UTR equality, amount, date tolerance, society scope, and duplicate prevention before creating `admin_approval_requests`, and all failures safely fall back to manual review. Never auto-approve or auto-settle invoices from extraction alone.

### 7.7 Cloudflare Pages Frontend Setup
- Connect the repository in **Cloudflare Pages**:
  - **Build command**: `npm run build`
  - **Build output directory**: `out`
  - **Environment variable (Production & Preview)**: `NEXT_PUBLIC_API_URL=https://<your-render-service>.onrender.com/api/v1`
- Note: `NEXT_PUBLIC_API_URL` is baked into the static export at build time; re-trigger a Cloudflare Pages deployment if the backend URL changes.

### 7.8 Cross-Origin Auth & Cookies (`CORS_ALLOWED_ORIGINS`)
- Because Cloudflare Pages (`*.pages.dev`) and Render (`*.onrender.com`) are different sites, refresh-token cookies require `REFRESH_COOKIE_SECURE=true` and `REFRESH_COOKIE_SAME_SITE=None`, and `CORS_ALLOWED_ORIGINS` must list the exact `https://` frontend origin(s) with credentials enabled.
- Prefer attaching a custom domain (e.g., `app.pearlsociety.in` and `api.pearlsociety.in`) in production so cookies are same-site (`Lax` becomes viable).

### 7.9 Post-Deploy Smoke Test Checklist
1. `curl -i https://<render-url>/api/v1/health/ready` -> `200 OK` with `"status":"UP","database":"UP"`.
2. Open the Cloudflare Pages URL and confirm `/login` loads without console CORS errors.
3. Request an OTP for a test account -> verify Brevo delivery succeeds and `POST /api/v1/auth/verify-otp` sets the `HttpOnly` refresh cookie.
4. Submit a test payment proof -> verify it stores privately in R2 and downloads only when authenticated via `/api/v1/.../proof`.
5. Upload a sample bank CSV -> verify reconciliation runs and creates `admin_approval_requests` without auto-posting to `ledger_entries`.

### 7.10 Free-Tier Quotas & Cost Caveats
Free tiers are **not guaranteed zero-cost** and carry operational limits that can trigger overage charges or service pauses if exceeded:
- **Render Free Web Service**: Spins down after 15 minutes of inactivity (causing 30–60s cold starts on first request) and has monthly compute/bandwidth caps.
- **TiDB Cloud Starter**: Subject to RU (Request Unit) and storage quotas; exceeding free quotas requires upgrading or pauses/throttles traffic.
- **Brevo Free Plan**: Daily email sending cap (typically 300 emails/day); OTP bursts beyond the daily cap will fail with `429`/`503`.
- **Cloudflare R2 Free Tier**: Includes monthly storage and Class A/B operation allowances; usage beyond the included tier is billed per GB/operation.
- **Gemini API Free Tier**: Subject to strict RPM/RPD rate limits and data-use terms (for production privacy commitments, use a paid billing-enabled tier).
- **Cloudflare Pages**: Subject to monthly build limits and bandwidth/request terms.

---

## 8. Invitation-Gated Society Registration (Platform Operator Runbook)

### 8.1 Backend Secrets
Set both secrets in the **Render** service environment (at least 32 random characters each; never commit or expose to the frontend). If either is omitted, the registration endpoints return `503` and the rest of the application continues operating normally:
- `PLATFORM_OPERATOR_TOKEN`: protects `/api/v1/operator/society-invitations/**` via `X-Operator-Token`.
- `INVITATION_TOKEN_PEPPER`: HMAC-SHA256 pepper used to hash single-use invitation tokens in `society_registration_invitations.token_hash`.

### 8.2 Creating & Sharing a One-Time Invite
1. Generate an invite from a trusted terminal (the raw token is returned once and never stored in plaintext):
   ```bash
   curl -s -X POST "https://<render-url>/api/v1/operator/society-invitations" \
     -H "X-Operator-Token: $PLATFORM_OPERATOR_TOKEN" \
     -H "Content-Type: application/json" \
     -d '{"society_name_hint":"Pearl Heights CHS","expires_in_hours":48}'
   ```
2. Share the resulting `https://<pages-url>/?invite=<invite_token>` link securely with the onboarding society admin.

### 8.3 Client Registration & Verification
1. The client opens `https://<pages-url>/?invite=<invite_token>`.
2. They enter society details, building/wing names, flat unit numbers with monthly maintenance rates, and the first admin's name, email, and password (minimum 12 characters, hashed with Argon2id).
3. On submit, the backend creates the society, buildings, flats, unverified admin user, active admin membership, and `admin_credentials` atomically, consumes the invitation, and sends a 6-digit `signup_verification` email OTP.
4. The admin verifies the 6-digit OTP to activate `email_verified = true` and enters the admin portal. Subsequent sign-ins use the standard Admin Password + Email OTP flow.

### 8.4 Listing & Revoking Unused Invites
- List invitation metadata (`id`, `society_name_hint`, `expires_at`, `used_at`, `revoked_at`, `created_society_id`):
  ```bash
  curl -s "https://<render-url>/api/v1/operator/society-invitations" \
    -H "X-Operator-Token: $PLATFORM_OPERATOR_TOKEN"
  ```
- Revoke an unused invite by ID:
  ```bash
  curl -s -X POST "https://<render-url>/api/v1/operator/society-invitations/<id>/revoke" \
    -H "X-Operator-Token: $PLATFORM_OPERATOR_TOKEN"
  ```

### 8.5 Exact Migration & Deployment Order (TiDB -> Render -> Cloudflare Pages)
1. **TiDB Cloud**: Ensure Render's outbound IPs are allowlisted in TiDB Cloud Networking. Do not reset or drop existing tables.
2. **Render (Backend)**: Push code and deploy the Docker service (`render.yaml`). Spring Boot startup runs Flyway forward-only migrations (`V010`, `V011`) against TiDB and validates schema compatibility (`ddl-auto: validate`). Confirm `/api/v1/health/ready` returns `200 OK`.
3. **Cloudflare Pages (Frontend)**: Deploy with `npm run build` (`out/`) and `NEXT_PUBLIC_API_URL=https://<render-url>/api/v1` so the static export includes the invitation registration view (`/?invite=...`).

### 8.6 Admin Forgotten-Password Reset
- **Required Render Settings**: `MAIL_PROVIDER=brevo`, `BREVO_API_KEY`, `BREVO_SENDER_EMAIL`, and `OTP_PEPPER` (>= 32 chars). If email delivery is not configured, password reset returns `503` without affecting normal login.
- **Reset Steps**:
  1. On the **Society Admin** login tab, click **Forgot password?**, select the society, enter the provisioned admin email, and submit (`POST /api/v1/auth/admin/forgot-password`). The API always returns a generic `202` message to prevent account enumeration.
  2. Enter the 6-digit single-use reset code from email (5-minute TTL, max 5 attempts, stored only as `HMAC-SHA256`) and choose a new password (min 12 chars, hashed with Argon2id) via `POST /api/v1/auth/admin/reset-password`.
  3. All existing refresh sessions for that user are revoked, `auth.admin_password_reset` is audited, and the admin signs in with the new password + standard `admin_login` email OTP.
- **Note**: New society registration remains strictly invitation-only (`/?invite=<token>`). Password reset never creates accounts or modifies roles/memberships.
