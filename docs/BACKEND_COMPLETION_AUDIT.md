# Pearl Society — Backend & Database Completion Audit

> **Audit Basis:** Direct inspection of all 47 main Java source files, 14 test classes, Flyway migrations `V000`–`V008`, Spring configuration profiles (`application.yml`, `application-local.yml`, `application-cloud.yml`), `pom.xml`, `Dockerfile`, `docker-compose.yml`, `.env.example`, `.gitignore`, and `docs/*.md` as of **2026-11-30**.
> **Baseline Test Run:** `./mvnw test-compile test` -> **80 tests run, 0 failures, 0 errors, 0 skipped** (all unit/WebMvcTest with mocked `JdbcTemplate`/services; no live MySQL/Testcontainers/SMTP/Gemini calls).

---

## 1. Backend Modules & Current Endpoint Inventory

The backend is a **Spring Boot 3.3.6 / Java 21** REST API (`in.pearlsociety`) using **Spring Security** (stateless JWT filter + JSON 401/403 handlers), **JdbcTemplate** (no JPA repositories/entities; Hibernate `ddl-auto: validate` is configured alongside Flyway), **Flyway**, **Apache PDFBox 3.0.8**, **Google Cloud Storage 2.79.0**, and **Java `HttpClient`** for Gemini REST calls.

### 1.1 Module Summary

| Package | Classes | Responsibility |
|---|---|---|
| `in.pearlsociety` | `PearlSocietyApplication` | Spring Boot entry point with `@EnableScheduling` |
| `in.pearlsociety.common` | `ApiResponse`, `RequestIdFilter` | Standard `{success, data, error, meta}` envelope and `X-Request-Id` MDC propagation |
| `in.pearlsociety.config` | `SecurityConfig`, `CorsConfig`, `OpenApiConfig` | Stateless security filter chain, CORS, SpringDoc OpenAPI |
| `in.pearlsociety.health` | `HealthController` | Liveness and JDBC readiness probes |
| `in.pearlsociety.auth` | `AuthController`, `AuthService`, `AuthDtos`, `AuthException`, `AuthExceptionHandler`, `JwtAuthFilter`, `JwtService`, `OtpMailer`, `OtpCleanupJob`, `UserController`, `AdminHashGenerator` | Resident OTP signup/login, Admin Argon2id + OTP 2-step login, HMAC-SHA256 OTPs, JWT access + rotating `ps_refresh` cookie, global `@RestControllerAdvice` |
| `in.pearlsociety.society` | `PublicDirectoryController`, `SocietyController`, `SocietyStructureController`, `MembershipService`, `SocietyStructureService`, `JoinRequestDto` | Public signup directory, join requests, membership approvals, treasurer promotion, building & flat CRUD |
| `in.pearlsociety.invoice` | `InvoiceAdminController`, `ResidentInvoiceController`, `InvoiceService`, `InvoiceDtos` | Invoice creation, idempotent monthly generation, admin dashboard & flat summary, resident dashboard & invoices |
| `in.pearlsociety.bank` | `BankAdminController`, `BankImportService`, `BankStatementParser` | CSV & PDF bank statement import, deterministic + Gemini assistive PDF parsing, `retry-reconcile`, import & tx listing |
| `in.pearlsociety.payment` | `PaymentController`, `PaymentSubmissionService`, `ReconciliationService`, `UtrNormalizer`, `PaymentDtos` | Proof upload (`X-Idempotency-Key`, SHA-256 dedup), reconciliation, `admin_approval_requests` queue, atomic `FOR UPDATE` approval, invoice allocation, advance credits, rejection, ledgers, audit logs |
| `in.pearlsociety.ai` | `PaymentExtractor`, `GeminiPaymentExtractor`, `BankPdfAssistiveExtractor`, `GeminiMatchProposer`, `GeminiHttpSupport` | Server-side Gemini REST transport (rate-limit, timeout, retries) for proof OCR, ambiguous PDF row parsing, and match proposals |
| `in.pearlsociety.storage` | `ProofStorage`, `LocalProofStorage`, `GcsProofStorage`, `FileSniffer` | Magic-byte file validation (5 MB proof / 10 MB statement), local dev & private GCS storage |
| `in.pearlsociety.notification` | `NotificationController`, `NotificationService` | In-app notification inbox, mark-read, mark-all-read |

### 1.2 Endpoint Inventory

All endpoints are prefixed with `/api/v1` unless noted. **Society Scoping** indicates whether data access is strictly scoped by `societyId` + verified membership/role on the server.

#### Public & Health Endpoints (`permitAll` in `SecurityConfig`)

| Method | Path | Auth | Role / Gate | Society-Scoped | Controller |
|---|---|---|---|---|---|
| `GET` | `/api/v1/health` | No | Public | N/A | `HealthController` |
| `GET` | `/api/v1/health/ready` | No | Public (checks `DataSource.isValid(3)`) | N/A | `HealthController` |
| `GET` | `/api/v1/public/societies` | No | Public (active societies: `id`, `name`, `slug`) | Active only | `PublicDirectoryController` |
| `GET` | `/api/v1/public/societies/{societyId}/buildings` | No | Public (active buildings: `id`, `name`) | Yes (`societyId`) | `PublicDirectoryController` |
| `GET` | `/api/v1/public/societies/{societyId}/flats` | No | Public (active flats: `id`, `building_id`, `building_name`, `unit_number`) | Yes (`societyId`) | `PublicDirectoryController` |
| `POST` | `/api/v1/auth/signup` | No | Public (legacy signup; generic `202`) | No | `AuthController` |
| `POST` | `/api/v1/auth/resident/signup` | No | Public (stores in `pending_resident_signups`; generic `202`) | Validates `society_id` + `flat_id` | `AuthController` |
| `POST` | `/api/v1/auth/admin/login` | No | Admin/Treasurer password check -> sends `admin_login` OTP (`202`) | Yes (`society_id` in body) | `AuthController` |
| `POST` | `/api/v1/auth/otp/request` | No | Generic `200`; throttled 60s / 3 per 15m | No | `AuthController` |
| `POST` | `/api/v1/auth/otp/verify` | No | Verifies OTP, issues 15m JWT + `ps_refresh` cookie | Optional `society_id` for `admin_login` | `AuthController` |
| `POST` | `/api/v1/auth/refresh` | Cookie | Rotates `ps_refresh` cookie, issues new JWT | No | `AuthController` |
| `POST` | `/api/v1/auth/logout` | Cookie | Revokes `auth_sessions` row, clears cookie | No | `AuthController` |

#### Authenticated User, Directory & Notification Endpoints

| Method | Path | Auth | Role / Gate | Society-Scoped | Controller |
|---|---|---|---|---|---|
| `POST` | `/api/v1/auth/admin/change-password` | JWT | Active `admin` or `treasurer` in `body.society_id` | Yes (`body.society_id`) | `AuthController` |
| `GET` | `/api/v1/users/me` | JWT | Any active verified user | Returns user's memberships | `UserController` |
| `GET` | `/api/v1/societies` | JWT | Any active verified user | Active societies | `SocietyController` |
| `GET` | `/api/v1/societies/{societyId}/flats` | JWT | Any active verified user (**no membership check**) | Active society | `SocietyController` |
| `POST` | `/api/v1/societies/{societyId}/join-requests` | JWT | Email-verified active user | Yes (`societyId`) | `SocietyController` |
| `GET` | `/api/v1/notifications` | JWT | Own notifications (`user_id = auth`) | User-scoped | `NotificationController` |
| `PATCH` | `/api/v1/notifications/{notificationId}/read` | JWT | Own notification (`user_id = auth`) | User-scoped | `NotificationController` |
| `POST` | `/api/v1/notifications/read-all` | JWT | Own notifications (`user_id = auth`) | User-scoped | `NotificationController` |

#### Resident Endpoints

| Method | Path | Auth | Role / Gate | Society-Scoped | Controller |
|---|---|---|---|---|---|
| `GET` | `/api/v1/resident/societies/{societyId}/dashboard` | JWT | Active verified member (`resident`/`treasurer`/`admin`) | Yes (`societyId` + own `flat_members`) | `ResidentInvoiceController` |
| `GET` | `/api/v1/resident/societies/{societyId}/invoices` | JWT | Active verified member (own `flat_members` only) | Yes (`societyId` + flat ownership) | `ResidentInvoiceController` |
| `POST` | `/api/v1/resident/societies/{societyId}/payments/submissions` | JWT | Active verified member with active flat | Yes (`societyId` + flat ownership) | `PaymentController` |
| `GET` | `/api/v1/resident/societies/{societyId}/payments/submissions` | JWT | Active verified member (own `user_id` only) | Yes (`societyId` + `user_id`) | `PaymentController` |
| `GET` | `/api/v1/resident/societies/{societyId}/payments/submissions/{submissionId}` | JWT | Active verified member (own `user_id` only) | Yes (`societyId` + `user_id`) | `PaymentController` |
| `GET` | `/api/v1/resident/societies/{societyId}/ledger` | JWT | Active verified member (own `flat_members` only) | Yes (`societyId` + `flat_members`) | `PaymentController` |
| `GET` | `/api/v1/resident/societies/{societyId}/society-ledger` | JWT | Active verified member + `resident_society_ledger_enabled = TRUE` | Yes (`societyId`, redacted fields) | `PaymentController` |
| `GET` | `/api/v1/societies/{societyId}/payments/submissions/{submissionId}/proof` | JWT | Submitting active member OR active `admin`/`treasurer` | Yes (`societyId`) | `PaymentController` |

#### Admin & Treasurer Endpoints

| Method | Path | Auth | Enforced Role in Code | Society-Scoped | Controller |
|---|---|---|---|---|---|
| `GET` | `/api/v1/admin/societies/{societyId}/memberships` | JWT | `admin` only | Yes | `SocietyController` |
| `GET` | `/api/v1/admin/societies/{societyId}/join-requests` | JWT | `admin` only | Yes | `SocietyController` |
| `POST` | `/api/v1/admin/societies/{societyId}/memberships/{membershipId}/approve` | JWT | `admin` only | Yes | `SocietyController` |
| `POST` | `/api/v1/admin/societies/{societyId}/memberships/{membershipId}/reject` | JWT | `admin` only | Yes | `SocietyController` |
| `POST` | `/api/v1/admin/societies/{societyId}/memberships/{membershipId}/treasurer` | JWT | `admin` only | Yes | `SocietyController` |
| `GET` | `/api/v1/admin/societies/{societyId}/buildings` | JWT | `admin` only | Yes | `SocietyStructureController` |
| `POST` | `/api/v1/admin/societies/{societyId}/buildings` | JWT | `admin` only | Yes | `SocietyStructureController` |
| `GET` | `/api/v1/admin/societies/{societyId}/flats` | JWT | `admin` only | Yes | `SocietyStructureController` |
| `POST` | `/api/v1/admin/societies/{societyId}/flats` | JWT | `admin` only | Yes | `SocietyStructureController` |
| `PATCH` | `/api/v1/admin/societies/{societyId}/flats/{flatId}` | JWT | `admin` only | Yes | `SocietyStructureController` |
| `POST` | `/api/v1/admin/societies/{societyId}/invoices` | JWT | **`admin` only** (see §3.1) | Yes | `InvoiceAdminController` |
| `POST` | `/api/v1/admin/societies/{societyId}/invoices/generate` | JWT | **`admin` only** (see §3.1) | Yes | `InvoiceAdminController` |
| `GET` | `/api/v1/admin/societies/{societyId}/invoices` | JWT | **`admin` only** (see §3.1) | Yes | `InvoiceAdminController` |
| `GET` | `/api/v1/admin/societies/{societyId}/dashboard` | JWT | **`admin` only** (contradicts `API_CONTRACT.md`) | Yes | `InvoiceAdminController` |
| `GET` | `/api/v1/admin/societies/{societyId}/flats/summary` | JWT | **`admin` only** (contradicts `API_CONTRACT.md`) | Yes | `InvoiceAdminController` |
| `POST` | `/api/v1/admin/societies/{societyId}/bank-statements/import` | JWT | `admin` or `treasurer` | Yes | `BankAdminController` |
| `GET` | `/api/v1/admin/societies/{societyId}/bank-statements` | JWT | `admin` or `treasurer` | Yes | `BankAdminController` |
| `GET` | `/api/v1/admin/societies/{societyId}/bank-transactions` | JWT | `admin` or `treasurer` | Yes | `BankAdminController` |
| `POST` | `/api/v1/admin/societies/{societyId}/bank-statements/{importId}/retry-reconcile` | JWT | `admin` or `treasurer` | Yes | `BankAdminController` |
| `GET` | `/api/v1/admin/societies/{societyId}/submissions` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `GET` | `/api/v1/admin/societies/{societyId}/submissions/{submissionId}` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `POST` | `/api/v1/admin/societies/{societyId}/submissions/{submissionId}/approve` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `POST` | `/api/v1/admin/societies/{societyId}/submissions/{submissionId}/reject` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `GET` | `/api/v1/admin/societies/{societyId}/approval-requests` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `POST` | `/api/v1/admin/societies/{societyId}/approval-requests/{requestId}/approve` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `POST` | `/api/v1/admin/societies/{societyId}/approval-requests/{requestId}/reject` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `GET` | `/api/v1/admin/societies/{societyId}/ai-proposals` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `GET` | `/api/v1/admin/societies/{societyId}/ledger` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `GET` | `/api/v1/admin/societies/{societyId}/decisions` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |
| `GET` | `/api/v1/admin/societies/{societyId}/audit-logs` | JWT | `admin` or `treasurer` | Yes | `PaymentController` |

---

## 2. MySQL Schema & Migration Inventory (`V000`–`V008`)

All tables use `ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci`, UTC `DATETIME(6)` timestamps, `DECIMAL(12,2)` for monetary amounts, and composite `(id, society_id)` unique keys to enforce cross-table society isolation at the foreign-key level.

### 2.1 Migration Inventory

| Version | File | Objects Created / Altered | Live MySQL Status |
|---|---|---|---|
| `V000` | `V000__baseline.sql` | Empty baseline | Previously verified locally (pre-V008) |
| `V001` | `V001__identity_membership_and_otp.sql` | `users`, `societies`, `society_memberships`, `buildings`, `flats`, `flat_members`, `email_otps`, `email_otp_limits`, `auth_sessions`, `audit_logs`, `notifications` | Previously verified locally |
| `V002` | `V002__invoices.sql` | `invoices` | Previously verified locally |
| `V003` | `V003__bank_imports.sql` | `bank_statement_imports`, `bank_transactions` | Previously verified locally |
| `V004` | `V004__payment_submissions.sql` | `payment_submissions` | Previously verified locally |
| `V005` | `V005__decisions_and_ledger.sql` | `admin_decisions`, `ledger_entries`, `payment_allocations`, `advance_credits`, `ALTER TABLE bank_transactions` (FK to `ledger_entries` + consumption `CHECK`) | Previously verified locally |
| `V006` | `V006__role_auth_and_pending_signups.sql` | `ALTER email_otps` / `email_otp_limits` (`admin_login` enum), `pending_resident_signups`, `admin_credentials` | Previously verified locally |
| `V007` | `V007__bank_import_provenance_and_privacy.sql` | `societies.resident_society_ledger_enabled`, `bank_statement_imports.(parser_mode, gemini_model)`, `bank_transactions.(source_line_number, parse_source, raw_row_text, gemini_model)` | Previously verified locally |
| `V008` | `V008__ai_match_proposals_and_approval_requests.sql` | `payment_submissions.(gemini_model, ai_processing_status, ai_error_message)`, `bank_transactions.(source_page_number, extraction_confidence)`, `ai_match_proposals`, `admin_approval_requests` | **Written only — NOT yet executed against a live MySQL instance** |

### 2.2 Key Database-Level Integrity Constraints

- **Society Isolation FKs:** `flats`, `flat_members`, `invoices`, `bank_transactions`, `payment_submissions`, `admin_decisions`, `ledger_entries`, `payment_allocations`, `advance_credits`, `admin_credentials`, `pending_resident_signups`, `ai_match_proposals`, and `admin_approval_requests` all enforce composite `(entity_id, society_id)` foreign keys.
- **No Double-Crediting / Double-Consumption:**
  - `bank_transactions`: `UNIQUE (society_id, normalized_utr)` and `chk_bank_tx_consumption` (`is_consumed` iff `consumed_by_ledger_id` and `consumed_at` are non-null).
  - `ledger_entries`: `UNIQUE (submission_id)` and `UNIQUE (bank_transaction_id)`.
  - `admin_approval_requests`: `UNIQUE (submission_id)` and `UNIQUE (society_id, submission_id, bank_transaction_id)`.
  - `payment_allocations`: `UNIQUE (ledger_entry_id, invoice_id)`.
- **Monetary & Workflow Checks:**
  - `invoices`: `chk_invoice_balance` (`balance_amount = total_amount - paid_amount`), `UNIQUE (society_id, flat_id, billing_period)`.
  - `admin_decisions`: `chk_rejection_reason` requires non-blank `reason` when `decision = 'rejected'`.
  - `payment_submissions`: `chk_submission_file_size` (`1` to `5,242,880` bytes), `UNIQUE (society_id, user_id, idempotency_key)`.

---

## 3. Gaps, Contradictions, Risky Assumptions & Undocumented Behavior

### 3.1 High-Priority Findings

1. **Treasurer Role Blocked from Admin Dashboard, Flat Summary & Invoices (`InvoiceService.java:334-344`)**
   - *Observation:* `InvoiceService.requireSocietyAdmin()` checks `sm.role = 'admin'`, excluding `'treasurer'`. `PaymentSubmissionService` and `BankImportService` allow `IN ('admin', 'treasurer')`.
   - *Contradiction:* `docs/API_CONTRACT.md` (§6.1, §10.2, §12 Role Matrix) specifies both `admin` and `treasurer` for `GET /admin/.../dashboard` and `GET /admin/.../flats/summary`.
   - *Decision Needed:* Should `treasurer` have read access to `/dashboard`, `/flats/summary`, and `/invoices` (and/or invoice creation), or remain restricted to payment/bank endpoints?

2. **Long-Running External Gemini HTTP Calls Held Inside `@Transactional` Database Locks**
   - *Observation:* `PaymentSubmissionService.uploadSubmission()` (`PaymentSubmissionService.java:62-214`) is `@Transactional` and executes `extractor.extract(...)` (up to 25s timeout × retries) while holding a MySQL connection and uncommitted `payment_submissions` insert. Similarly, `BankImportService.importStatement()` (`BankImportService.java:58-249`) is `@Transactional` and runs PDF parsing + `BankPdfAssistiveExtractor` + `GeminiMatchProposer` while holding DB locks (`FOR UPDATE` in `reconcileSocietyAfterImport`).
   - *Risk:* Under slow Gemini responses or rate limiting, HikariCP's pool (`maximum-pool-size: 10` in `application-cloud.yml`) can exhaust quickly, and `FOR UPDATE` row locks on `payment_submissions` / `bank_transactions` will block concurrent approvals/uploads.

3. **`ReconciliationService.reconcileSocietyAfterImport()` Has No `@Transactional` Boundary (`ReconciliationService.java:202`)**
   - *Observation:* `reconcileSocietyAfterImport` executes `SELECT ... FOR UPDATE` on `payment_submissions` and `bank_transactions`, relying on callers (`BankImportService`) having `@Transactional`. Calling it directly without an active transaction will silently disable `FOR UPDATE` locking.

4. **`AuthService.verifyOtp()` Optional `society_id` for `admin_login` (`AuthService.java:431`)**
   - *Observation:* `AND (? IS NULL OR sm.society_id = ?)` allows verifying an `admin_login` OTP without specifying `society_id` if an admin belongs to multiple societies, returning whichever row matches `LIMIT 1`.

5. **`GET /api/v1/societies/{societyId}/flats` Lacks Membership Check (`SocietyController.java:27-30`)**
   - *Observation:* Any authenticated user can query active flats of any active society via `/api/v1/societies/{societyId}/flats`, duplicating `/api/v1/public/societies/{societyId}/flats` (which is intentionally public for signup).

### 3.2 Medium-Priority Findings

6. **`advance_credits` Are Recorded on Overpayment but Never Applied or Exposed**
   - *Observation:* `PaymentSubmissionService.approveSubmission()` (`PaymentSubmissionService.java:498-505`) inserts excess funds into `advance_credits`. However, `InvoiceService.createInvoice()` and `generateMonthlyInvoices()` never query or apply `advance_credits`, and no endpoint exposes remaining advance credits to residents or admins.
   - *Decision Needed:* Confirm how `advance_credits` should be surfaced and auto-applied when future invoices are generated.

7. **Missing `overdue` Scheduler & Invoice Edit/Cancel Endpoints**
   - *Observation:* `invoices.status` includes `'overdue'` and `'cancelled'`, but no `@Scheduled` job transitions past-due `unpaid`/`partially_paid` invoices to `'overdue'`, and no API endpoint cancels/voids an invoice.

8. **Email Notifications Beyond OTP Are Not Implemented**
   - *Observation:* `notifications` schema (`V001:188`) supports `channel ENUM('in_app', 'email')` and `docs/API_CONTRACT.md §15` describes email alerts for approvals, rejections, matches, and invoices. Only `in_app` rows are created in code; `OtpMailer` handles OTP emails only.

9. **Daily Resident Submission Limit Not Enforced**
   - *Observation:* `docs/PAYMENT_RULES.md §15 #4` and `docs/API_CONTRACT.md §13` reference `Max uploads per resident per day: 10 (TBD)`, which is not implemented in `PaymentSubmissionService`.

10. **Null `extracted_date` Handling Asymmetry**
    - *Observation:* `ReconciliationService.evaluate()` (`ReconciliationService.java:92-94`) and `validatePair()` (`ReconciliationService.java:383-386`) reject submissions missing `extracted_date` to `pending_review`, whereas `PaymentSubmissionService.approveSubmission()` (`PaymentSubmissionService.java:393-398`) skips the `> 5 days` check when `subDate == null` without requiring `notes`. Also `reconcileSocietyAfterImport()` (`ReconciliationService.java:203-216`) does not filter `extracted_date IS NOT NULL`, sending date-less submissions to `GeminiMatchProposer` only to reject them in `validatePair()`.

11. **PDF Multi-Line Wrapping & 50-Line Ambiguous Cap (`BankStatementParser.java:260-292`)**
    - *Observation:* `parsePdf()` scans line-by-line and skips lines without a date match (`!dateMatcher.find()`). Multi-line bank statement entries where date and amount/UTR span separate lines are skipped; ambiguous lines sent to Gemini are capped at 50 per PDF.
    - *Note on `bank_transactions` Uniqueness:* `UNIQUE (society_id, normalized_utr)` assumes UTRs are globally unique within a society across all time and all banks.

12. **Documentation Drift (Audited & Partially Remediated)**
    - `docs/API_CONTRACT.md` lists legacy non-society-scoped paths (`/resident/dashboard`, `/payments/submissions`, `/admin/dashboard`, `/admin/bank-statements/import`), signed GCS `proof_url`s (actual API streams bytes via `/api/v1/societies/{societyId}/payments/submissions/{submissionId}/proof`), and omits `application/pdf` from §13 proof MIME types.
    - `docs/DATABASE_DESIGN.md` header and ER diagram predate `V002`–`V008` (`auth_sessions`, `pending_resident_signups`, `admin_credentials`, `advance_credits`, `ai_match_proposals`, `admin_approval_requests`).
    - `docs/PHASE_PLAN.md` Phase 1 checklist items and test counts (`25` / `63` vs actual `80`) are out of date.
    - `docs/SETUP_AND_OPERATIONS.md` §5 previously stated scanned PDFs return `422 PDF_NOT_READABLE` (updated in this audit to match `BankImportService` + `API_CONTRACT.md` behavior: `201` with `completed_with_warnings` and `unreadable_pdf: true`).

### 3.3 Low-Priority / Operational Findings

13. **Gemini Transport & Rate Limiting (`GeminiHttpSupport.java`)**
    - Rate limiter (`ArrayDeque`, default 30/min) is per-instance and per-bean (3 separate `GeminiHttpSupport` instances: proof extraction, PDF assistive parse, match proposer), so multi-instance Cloud Run can exceed 30/min globally.
    - API key is passed as URL query parameter (`?key=...`, `GeminiHttpSupport.java:93`) rather than `x-goog-api-key` request header.

14. **Cloud / Secret / Storage Configuration (`application.yml`, `application-cloud.yml`)**
    - No hardcoded secrets or real credentials exist in tracked files; `.env.example` uses placeholders only and `.gitignore` ignores `.env*`, `backend/target/`, `*.log`, `*.pem`, `*.key`, and `tmp/`.
    - `GcsProofStorage` uses Application Default Credentials (`StorageOptions.getDefaultInstance()`), requiring `GCS_BUCKET` and `roles/storage.objectUser` on the Cloud Run service account.
    - `OtpCleanupJob` runs at `03:20 UTC` daily (`@EnableScheduling` is active on `PearlSocietyApplication`).

---

## 4. Prioritized Implementation Work to Finish Backend & Deploy

### P0 — Must Fix Before Live Integration / Production Deploy
1. **Run & Verify Flyway `V000`–`V008` on Real MySQL 8.0:** Execute full migration chain + Hibernate `ddl-auto: validate` startup check against a clean MySQL 8.0 container (including `V008` FK/enum definitions).
2. **Resolve Treasurer Access Scope (`InvoiceService` vs `API_CONTRACT.md`):** Decide and align `requireSocietyAdmin` vs `requireAdminOrTreasurer` on `/admin/societies/{societyId}/dashboard`, `/flats/summary`, and `/invoices`.
3. **Decouple Gemini HTTP Calls from Long `@Transactional` DB Locks:** Persist `payment_submissions` (`received`/`processing`) and `bank_statement_imports` (`processing`), execute Gemini HTTP calls outside the DB transaction, then open a short transaction to persist results and run reconciliation. Add `@Transactional` to `ReconciliationService.reconcileSocietyAfterImport()` for standalone callers.
4. **Provision & Smoke-Test Cloud Dependencies:**
   - Google Secret Manager entries (`DB_PASSWORD`, `JWT_SECRET`, `OTP_PEPPER`, `SMTP_USERNAME`, `SMTP_PASSWORD`, `SMTP_FROM`, `GEMINI_API_KEY`).
   - Private GCS bucket (`Uniform Bucket-Level Access`, `Public Access Prevention`, `GCS_BUCKET` env var).
   - Google SMTP (`smtp.gmail.com:587`) live OTP delivery test.
   - Live `GEMINI_API_KEY` verification with sample UPI proof + bank PDF.

### P1 — Should Complete for Full Feature Readiness
5. **Apply `advance_credits` to New Invoices (or Surface Credit Balance):** Implement advance credit deduction in `InvoiceService` (if Team Decision #2/#3 confirms Option B) and expose balance on resident/admin dashboards.
6. **Overdue Invoice Job & Invoice Cancellation:** Add daily `@Scheduled` overdue transition and admin invoice cancel/void endpoint.
7. **Sync `docs/API_CONTRACT.md`, `docs/DATABASE_DESIGN.md`, and `docs/PHASE_PLAN.md`:** Update paths, schemas, and checklists to match `V008` and current controllers.
8. **Pass Gemini Key via `x-goog-api-key` Header:** Move key out of query string in `GeminiHttpSupport.java:93`.

### P2 — Hardening & Future Scope
9. **Async Email Notifications (`NotificationService` + `OtpMailer`):** Send non-blocking email alerts for `submission_approved`, `submission_rejected`, `submission_matched`, and `membership_approved`.
10. **Daily Upload Rate Limit & Multi-Line PDF Parser Improvements:** Enforce configurable daily submission cap per resident and improve multi-line PDF bank statement grouping.
11. **Enforce `society_id` on `admin_login` OTP Verification:** Require `society_id` in `verifyOtp` when `purpose = 'admin_login'` if multi-society admins exist.

---

## 5. Test & Verification Matrix

Current automated coverage: **80 tests across 14 test classes** (all mocked `JdbcTemplate` / `@WebMvcTest`). Missing controller tests: `NotificationController`, `SocietyStructureController`, `BankAdminController`, `PublicDirectoryController`, `HealthController`.

| Layer | Current Coverage | Required / Proposed Verification | Target Environment |
|---|---|---|---|
| **Unit Tests** | 71 tests (`AuthServiceTest`, `JwtServiceTest`, `MembershipServiceTest`, `InvoiceServiceTest`, `BankStatementParserTest`, `BankImportAndMatchingWorkflowTest`, `PaymentSubmissionServiceTest`, `ReconciliationServiceTest`, `FileSnifferAndStorageTest`, `BankPdfAssistiveExtractorTest`, `GeminiAiWorkflowTest`) | Add unit tests for `NotificationService`, `SocietyStructureService`, `GcsProofStorage` (mocked `Storage`), `OtpCleanupJob`, and `ReconciliationService` standalone transaction behavior | `./mvnw test` (no external deps) |
| **API WebMvc Tests** | 9 tests (`AuthControllerWebTest`, `InvoiceControllerWebTest`, `PaymentControllerWebTest`) | Add `@WebMvcTest` for `BankAdminController`, `SocietyStructureController`, `NotificationController`, `PublicDirectoryController`, and `HealthController` | `./mvnw test` |
| **Real MySQL + Flyway Integration** | **0 tests** | Testcontainers `mysql:8.0` suite: apply `V000`–`V008`, verify Hibernate `ddl-auto: validate`, test concurrent double-approval race (`FOR UPDATE` + `UNIQUE`), duplicate `idempotency_key`, `CHECK` constraints, and cross-society FK rejection | CI / Local Docker (`mysql:8.0`) |
| **Gemini AI (Mocked & Live)** | Mocked `HttpClient` in `GeminiAiWorkflowTest`, `BankPdfAssistiveExtractorTest` | Live staging smoke test with 1 real UPI screenshot + 1 text PDF + 1 scanned PDF; verify `ai_match_proposals`, `gemini_model`, and fallback to `pending_review` on invalid key/timeout | Staging with `GEMINI_API_KEY` |
| **Google SMTP** | Mocked `JavaMailSender` in `AuthServiceTest` | Send live `signup_verification`, `login`, and `admin_login` OTPs to controlled test inbox; verify TLS/STARTTLS, SPF/DKIM, and 5-minute expiry | Staging with `SMTP_*` |
| **File Storage (Local & GCS)** | `FileSnifferAndStorageTest` (`LocalProofStorage` + magic bytes) | Integration test `GcsProofStorage` upload/download/delete against private staging GCS bucket; verify unauthenticated bucket access returns 403 | Staging GCS bucket |
| **Deployment Smoke Tests** | Not yet run | Cloud Run deploy (`SPRING_PROFILES_ACTIVE=cloud`): `GET /api/v1/health`, `GET /api/v1/health/ready`, CORS preflight from frontend origin, admin login + OTP + cookie refresh, end-to-end submission -> bank import -> approval -> ledger | Cloud Run staging |
