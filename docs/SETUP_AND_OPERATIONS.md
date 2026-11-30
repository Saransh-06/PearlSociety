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

### 2.3 Cloud Run, IAM & Google Secret Manager
Store all sensitive runtime values in **Google Secret Manager**, never in `application-cloud.yml`, `Dockerfile`, or Git:
- `pearl-db-password` → `DB_PASSWORD`
- `pearl-jwt-secret` → `JWT_SECRET` (Base64-encoded, ≥ 32 decoded bytes)
- `pearl-otp-pepper` → `OTP_PEPPER` (≥ 32 characters)
- `pearl-smtp-username` → `SMTP_USERNAME`
- `pearl-smtp-password` → `SMTP_PASSWORD`
- `pearl-smtp-from` → `SMTP_FROM`
- `pearl-gemini-api-key` → `GEMINI_API_KEY`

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

- **Gemini Configuration**: Set `GEMINI_API_KEY` (via Google Secret Manager in Cloud Run; sent in `x-goog-api-key` header, never in URL query strings), `GEMINI_MODEL` (default `gemini-1.5-flash`), `GEMINI_ENDPOINT`, `GEMINI_TIMEOUT_SECONDS` (default `25`), `GEMINI_MAX_RETRIES` (default `2`), and `GEMINI_RATE_LIMIT_PER_MINUTE` (default `30`). If `GEMINI_API_KEY` is unset or Gemini fails/times out, the backend routes the submission to `pending_review` without fabricating data.
- **Bank Statement Import (CSV & PDF)**:
  - Max file size **10 MB**. Only clearly identified **credit** transactions are imported; debits/withdrawals are skipped, and ambiguous rows (including multi-UTR PDF lines) are flagged in `parse_warnings` without guessing.
  - **Known PDF limitations**: Text-based PDFs are parsed with Apache PDFBox (plus optional Gemini assistive parsing for ambiguous rows). Scanned/image-based or encrypted PDFs without extractable text are preserved privately with `import_status = "completed_with_warnings"`, `unreadable_pdf = true`, `manual_review_required = true`, and `transactions_imported = 0`—admins can review warnings or export a CSV statement from their bank portal.

---

## 6. Retention, Migrations, Backup/Restore & Troubleshooting

### 6.1 Data Retention & Cleanup
- **Auth artifacts (`OtpCleanupJob`)**: Runs daily at `03:20 UTC` (`@EnableScheduling`) to purge expired `email_otps` (> 30 days), stale `email_otp_limits` (> 1 day), expired `pending_resident_signups` (> 1 day), and expired/revoked `auth_sessions` (> 30 days).
- **Financial proofs & bank statements**: Failed DB writes trigger immediate `storage.deleteQuietly(objectKey)`. Committed `payment_submissions` proofs and `bank_statement_imports` PDFs/CSVs are retained for society audit/tax compliance (configure GCS Bucket Lifecycle rules to transition objects to Nearline/Coldline after 365 days; delete only per society statutory retention policy).

### 6.2 Flyway Migrations & Cloud SQL Backups
- **Migrations**: Flyway applies `V000`–`V009` automatically on startup (`ddl-auto: validate` verifies Hibernate compatibility). Never edit an already-applied migration; always add a new forward-only `V0xx__*.sql` file.
- **Automated E2E MySQL Verification**: `EndToEndMySqlIntegrationTest` runs the full `V000`–`V009` Flyway chain and end-to-end financial workflow against Testcontainers `mysql:8.0` in Docker-enabled CI (or a uniquely named disposable local MySQL schema `pearl_e2e_<uuid>` that is dropped in `@AfterAll`), with mocked `JavaMailSender`, `PaymentExtractor`, and `GeminiMatchProposer`.
- **Backups & Restore**: Enable Cloud SQL automated daily backups + Point-in-Time Recovery (PITR) binary logging. Before running a new migration in staging/production, take an on-demand Cloud SQL snapshot (`gcloud sql backups create`). To restore, restore into a new Cloud SQL instance/clone first, verify schema/ledger totals, then cut over `DB_HOST`.

### 6.3 Logs & Troubleshooting
- **Correlation**: Every HTTP response includes `X-Request-Id`, which is bound to SLF4J MDC (`[%X{requestId:-}]`) and written to `audit_logs.request_id`.
- **No-leak policy**: OTP codes, `JWT_SECRET`, `OTP_PEPPER`, `SMTP_PASSWORD`, `GEMINI_API_KEY`, and raw `MailException` bodies are never logged.
- **Common failures**:
  - `503 EMAIL_DELIVERY_FAILED` on OTP request: Check `SMTP_USERNAME`, `SMTP_PASSWORD` (App Password), `SMTP_FROM`, and Google SMTP 2FA/relay status; OTP rows are rolled back automatically.
  - Startup `IllegalStateException: Invalid cloud configuration`: Verify all missing variable names listed in the startup error are mounted from Secret Manager.
  - `500 STORAGE_ERROR` on proof upload/view: Verify `GCS_BUCKET` and `roles/storage.objectUser` on the Cloud Run service account.
