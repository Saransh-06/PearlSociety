# Pearl Society — Phase Plan

> **Phase 1 — Foundation Review Draft**
> Status: DRAFT — pending team review before implementation.

---

## Team Roster

| Member | Ownership | Key Responsibilities |
|--------|-----------|---------------------|
| **Member 1** — Frontend & UI | Next.js app | Pages, components, API client, responsive design, auth screens, accessibility, removing demo controls |
| **Member 2** — MySQL & Auth Design (You) | Schema & data integrity | MySQL schema, Flyway migrations, ER model, OTP/auth contract design, synthetic fixtures, data isolation review |
| **Member 3** — Java Backend & Auth | Spring Boot service | Auth/OTP implementation, REST controllers, validation, authorization, persistence layer, Cloud Run config |
| **Member 4** — Payments & Reconciliation | Payment domain | Upload orchestration, storage adapter, AI extraction adapter, bank import, reconciliation, atomic ledger, audit |

---

## Phase 1 — Foundation & Contracts

**Goal:** Freeze architecture and interfaces so all four members can work without conflicting assumptions.

**Duration:** 1–2 weeks

### Deliverables

| # | Deliverable | Owner | Acceptance Criteria |
|---|------------|-------|---------------------|
| 1.1 | Repository inventory report | Member 2 | Demo paths, mock data, hardcoded identities, credential files identified |
| 1.2 | `docs/ARCHITECTURE.md` | Member 2 | Service boundaries, data flows, failure paths, deployment model documented |
| 1.3 | `docs/DATABASE_DESIGN.md` | Member 2 | Mermaid ER diagram, all table DDL, indexes, constraints, unresolved questions marked |
| 1.4 | `docs/API_CONTRACT.md` | Member 2 + Member 3 | All endpoints listed with method, path, role, request/response examples, error codes |
| 1.5 | `docs/PAYMENT_RULES.md` | Member 2 + Member 4 | Submission states, transitions, matching rules, approval/rejection behavior, edge cases |
| 1.6 | `docs/PHASE_PLAN.md` | Member 2 | This document — phases, ownership, dependencies, acceptance criteria |
| 1.7 | Java Spring Boot skeleton | Member 3 (reviewed by Member 2) | Health endpoint responds; Flyway connects to local MySQL; Docker Compose works; OpenAPI generates |
| 1.8 | `.env.example` sanitized | Member 2 | All real credential values replaced with placeholders; rotation documented |
| 1.9 | ADR / decision checklist | All | Java/Spring/MySQL versions, OTP model, session strategy, storage, Cloud Run region confirmed |
| 1.10 | Team review meeting | All | All four members have read and approved docs; disputes resolved; Phase 2 tickets created |

### Decision Checklist (Phase 1 Gate)

All must be confirmed before proceeding to Phase 2:

- [ ] Java version: **21** (recommended)
- [ ] Spring Boot version: **3.3.x** (recommended)
- [ ] MySQL version: **8.0** (recommended)
- [ ] MySQL hosting: Cloud SQL / PlanetScale / other
- [ ] Migration tool: **Flyway** (recommended)
- [x] OTP model: both email verification and passwordless login (selected for this implementation)
- [x] Password auth: OTP-only (selected for this implementation)
- [x] Session strategy: 15-minute HS256 access JWT + 7-day rotating opaque refresh cookie
- [x] Admin bootstrap method: verified user provisioned out-of-band by a trusted database operator; no public first-user promotion
- [ ] Object storage: GCS / Supabase Storage / other
- [ ] AI extraction provider: **Gemini Vision** (confirmed)
- [ ] Cloud Run region: **asia-south1** (recommended)
- [ ] GCP project ID: TBD
- [ ] Frontend hosting: Vercel / Cloud Run / Firebase / other
- [ ] CORS allowed origins
- [x] Multi-society per user: yes
- [x] Multi-flat per user: schema supports multiple flat memberships per society membership
- [ ] Partial payment allocation: oldest-first / user-selected
- [ ] Overpayment handling: advance credit / reject / ignore
- [ ] Bank statement PDF support: Phase 4 / MVP / defer

### Dependencies

```mermaid
flowchart TD
    A["1.1 Inventory"] --> B["1.2 Architecture"]
    A --> C["1.3 Database Design"]
    A --> D["1.5 Payment Rules"]
    B --> E["1.4 API Contract"]
    C --> E
    D --> E
    E --> F["1.7 Spring Boot Skeleton"]
    C --> F
    B --> G["1.9 Decision Checklist"]
    F --> H["1.10 Team Review"]
    G --> H
    E --> H
    A --> I["1.8 .env.example Sanitized"]
```

### Exit Criteria

- [ ] Java backend starts locally with `docker-compose up`
- [ ] MySQL container starts; Flyway applies empty baseline migration
- [ ] `GET /api/v1/health` returns 200
- [ ] `GET /api/v1/health/ready` returns 200 (DB connection verified)
- [ ] API contract reviewed by all members
- [ ] ER diagram reviewed by all members
- [ ] OTP/auth/session decisions recorded
- [ ] Cloud Run deployment approach documented
- [ ] No runtime path silently uses mock financial data
- [ ] `.env.example` contains only placeholder values
- [ ] Credential rotation initiated for exposed keys

---

## Phase 2 — Identity, Membership & Email OTP

**Status update:** Backend foundation, Flyway `V001` local MySQL smoke test, first-admin bootstrap SQL check, and 26 unit/web tests are complete, but Phase 2 is **not yet complete** end-to-end:
- **Completed:** `V001__identity_membership_and_otp.sql` (verified on fresh local Homebrew MySQL), `/api/v1/health/ready` verified, first-admin bootstrap SQL verified with synthetic data, `AuthService`, `AuthController`, `JwtService`, `JwtAuthFilter`, `OtpMailer`, `OtpCleanupJob`, `SecurityConfig` (JSON 401/403), `AuthExceptionHandler`, `UserController`, `SocietyController`, `MembershipService`, `.env.example` placeholders, `docs/SETUP_AND_OPERATIONS.md`, and unit/web tests (`./mvnw test`).
- **Remaining:** Docker `mysql:8.0` container smoke test (Docker daemon not running on current host), Google SMTP credential provisioning & test send, frontend auth/OTP/join-request screens (Member 1), synthetic dev fixtures, and end-to-end staging verification.

**Goal:** Users can sign up, verify email, log in, join a society, and have role-based access enforced.

**Duration:** 2–3 weeks

### Deliverables

| # | Deliverable | Owner | Dependencies | Status |
|---|------------|-------|-------------|--------|
| 2.1 | Flyway migration `V001__identity_membership_and_otp.sql`: `users`, `email_otps`, `email_otp_limits`, `auth_sessions`, `societies`, `buildings`, `flats`, `society_memberships`, `flat_members`, `audit_logs`, `notifications` | Member 2 | Phase 1 ER approved | ✅ SQL written (pending live MySQL run) |
| 2.2 | OTP generation, HMAC-SHA256 hashing, storage, verification service | Member 3 | 2.1, OTP decisions confirmed | ✅ Implemented & unit-tested |
| 2.3 | Google SMTP email sending service (`OtpMailer` + env config) | Member 3 | SMTP credentials provisioned | ✅ Wired (pending live SMTP creds) |
| 2.4 | `POST /auth/otp/request`, `/verify`, `/signup`, `/refresh`, `/logout` | Member 3 | 2.1, 2.2, 2.3 | ✅ Implemented & web-tested |
| 2.5 | Rate limiting (60s cooldown, 3/15m window, 5 verify attempts) | Member 3 | 2.2 | ✅ Implemented & unit-tested |
| 2.6 | Session/token issuance (15m HS256 JWT + 7d rotating refresh cookie) and validation filter | Member 3 | Session strategy decided | ✅ Implemented & tested |
| 2.7 | Society membership: listing, flats, join request, admin approve/reject, treasurer assignment | Member 3 + Member 2 | 2.1, 2.6 | ✅ Implemented & tested |
| 2.8 | `GET /users/me` with memberships and flat links | Member 3 | 2.6, 2.7 | ✅ Implemented & tested |
| 2.9 | Authorization & society scope checks + JSON 401/403 error handling | Member 3 | 2.6 | ✅ Implemented & tested |
| 2.10 | Frontend auth screens: signup, OTP input, login, society selection | Member 1 | 2.4 API available | ⏳ Pending |
| 2.11 | Synthetic development fixtures (non-financial) | Member 2 | 2.1 | ⏳ Pending |
| 2.12 | Tests: OTP lifecycle, rate limits, session rotation/replay, role enforcement | Member 3 | 2.1–2.9 | ✅ 25 unit/web tests passing |

### Acceptance Criteria

- [ ] New user signs up → receives OTP email → verifies → account created
- [ ] Verified user logs in via OTP → receives access token
- [ ] User requests to join society → admin approves → user becomes resident
- [ ] Admin provisions treasurer role for verified user
- [ ] Resident cannot access admin endpoints (403)
- [ ] Admin cannot see another society's data (empty result / 403)
- [ ] OTP: hashed at rest, single-use, expires in 5 min, max 5 attempts, max 3 resends/15 min
- [ ] No OTP values in logs
- [ ] Session tokens expire and refresh correctly
- [ ] CORS headers correct for frontend origin

---

## Phase 3 — Society & Invoice Management

**Status update:** Backend foundation implemented (`V002__invoices.sql`, building/flat management, invoice creation, idempotent monthly generation, admin dashboard/flat summary, resident dashboard/invoices, and 9 unit/web tests passing). Frontend integration (3.7, 3.8) remains pending.

**Goal:** Societies, buildings, flats, and monthly invoices are managed through the API.

**Duration:** 1–2 weeks

### Deliverables

| # | Deliverable | Owner | Dependencies |
|---|------------|-------|-------------|
| 3.1 | Flyway migration: `invoices` | Member 2 | Phase 2 tables exist |
| 3.2 | Society CRUD endpoints (admin) | Member 3 | Phase 2 auth |
| 3.3 | Building/flat management endpoints (admin) | Member 3 | 3.1 |
| 3.4 | Monthly invoice generation (admin action or scheduled) | Member 3 + Member 4 | 3.1, 3.3 |
| 3.5 | Resident dashboard endpoint: flat, invoices, outstanding | Member 3 | 3.1, Phase 2 auth |
| 3.6 | Admin dashboard endpoint: society totals, flat summaries | Member 3 | 3.1, 3.3 |
| 3.7 | Frontend: resident dashboard, invoice view, flat profile | Member 1 | 3.5 API available |
| 3.8 | Frontend: admin society management, flat list, invoice generation | Member 1 | 3.2, 3.3, 3.4 APIs |

### Acceptance Criteria

- [ ] Admin creates/edits buildings and flats
- [ ] Admin generates invoices for a billing period (all flats or selected)
- [ ] Resident sees their flat's invoices and outstanding balance
- [ ] Admin sees society-wide totals and per-flat breakdown
- [ ] Invoice `UNIQUE(society_id, flat_id, billing_period)` enforced
- [ ] Resident cannot see another flat's invoices

---

## Phase 4 — Payment Proof Intake & Bank Reconciliation

**Status update:** Backend services, Flyway migrations (`V003`–`V005`), and unit/web tests are implemented, but Phase 4 remains **incomplete end-to-end**:
- **Completed:** `V003`–`V005`, `V007`, `V008__ai_match_proposals_and_approval_requests.sql`, and `V009__phase2_database_and_transaction_hardening.sql` (all `V000`–`V009` migrations + Hibernate `ddl-auto: validate` verified on a disposable MySQL database via `EndToEndMySqlIntegrationTest`), `ProofStorage` (`LocalProofStorage` + private `GcsProofStorage`), `FileSniffer` magic-byte validation, `GeminiPaymentExtractor` + `GeminiHttpSupport` (timeout, rate-limit, retry, `x-goog-api-key` header, usage logging), `BankStatementParser` (CSV + PDFBox page/line PDF + `BankPdfAssistiveExtractor`), `GeminiMatchProposer` + strict backend `ReconciliationService` (external AI calls decoupled from DB locks), `BankImportService` (including `completed_with_warnings` for scanned PDFs + `retry-reconcile`), `PaymentSubmissionService` (idempotent upload, dedicated `admin_approval_requests` queue, atomic `FOR UPDATE` approval, oldest-first `payment_allocations`, `advance_credits` overpayment, rejection, audit logs), `NotificationService`, `ProductionConfigValidator`, and **106 backend unit/web/E2E-MySQL tests passing** (`./mvnw test package`).
- **Remaining:** Real GCS bucket provisioning, live `GEMINI_API_KEY` verification, frontend UI integration (4.16–4.19), Docker `mysql:8.0` container smoke test, and Cloud Run deployment.

**Goal:** Residents upload payment proofs, admins import bank statements, the system matches and routes to admin decision queue, and approved payments credit the ledger atomically.

**Duration:** 3–4 weeks (largest phase)

### Deliverables

| # | Deliverable | Owner | Dependencies |
|---|------------|-------|-------------|
| 4.1 | Flyway migrations: `bank_statement_imports`, `bank_transactions`, `payment_submissions`, `admin_decisions`, `ledger_entries`, `payment_allocations` | Member 2 | Phase 3 tables exist |
| 4.2 | GCS storage adapter (upload, signed URL generation) | Member 4 | GCS bucket provisioned |
| 4.3 | AI extraction adapter (Gemini Vision) | Member 4 | Gemini API key provisioned |
| 4.4 | `POST /payments/submissions` (upload, extract, validate, match) | Member 4 | 4.1, 4.2, 4.3, Phase 2 auth |
| 4.5 | `GET /payments/submissions/{id}` with proof signed URL | Member 4 | 4.4 |
| 4.6 | Duplicate detection (hash + UTR) | Member 4 | 4.1 |
| 4.7 | Bank statement CSV import endpoint | Member 4 | 4.1 |
| 4.8 | Bank statement PDF import (text extraction attempt) | Member 4 | 4.7 |
| 4.9 | Reconciliation engine (UTR + amount + date matching) | Member 4 | 4.1, 4.4, 4.7 |
| 4.10 | `POST /admin/submissions/{id}/approve` (atomic ledger credit) | Member 4 + Member 2 | 4.1, 4.9, Phase 2 auth |
| 4.11 | `POST /admin/submissions/{id}/reject` | Member 4 | 4.1 |
| 4.12 | Admin review queue endpoint | Member 4 | 4.1 |
| 4.13 | Notification service (in-app + email for matched/review/approved/rejected) | Member 3 | 4.4, 4.10, 4.11 |
| 4.14 | Idempotency key support on upload | Member 4 | 4.4 |
| 4.15 | Concurrency controls (FOR UPDATE locks, unique constraints) | Member 4 + Member 2 | 4.10 |
| 4.16 | Frontend: screenshot uploader, extraction viewer | Member 1 | 4.4, 4.5 APIs |
| 4.17 | Frontend: admin review queue, approve/reject actions | Member 1 | 4.10, 4.11, 4.12 APIs |
| 4.18 | Frontend: bank statement import UI | Member 1 | 4.7 API |
| 4.19 | Frontend: ledger view (resident + admin) | Member 1 | 4.10, resident/admin ledger APIs |
| 4.20 | Audit log entries for all payment actions | Member 4 | 4.1 |

### Acceptance Criteria

- [ ] Resident uploads screenshot → AI extracts → system matches UTR + amount against bank feed → status = `matched`
- [ ] Admin sees matched submission in review queue with extraction data and bank transaction details
- [ ] Admin approves → ledger entry created, invoice balance reduced, bank tx consumed — atomically
- [ ] Admin rejects → no ledger change, reason recorded, resident notified
- [ ] Duplicate image hash → 409 immediately
- [ ] Duplicate UTR → 409 or pending_review depending on context
- [ ] Missing UTR / low confidence → pending_review
- [ ] Amount mismatch → pending_review
- [ ] Date discrepancy > 5 days → pending_review
- [ ] Two admins cannot approve the same submission or consume the same bank tx (concurrency safe)
- [ ] Bank CSV import: new transactions inserted, duplicates skipped, counts reported
- [ ] Bank PDF import: text-based PDFs parsed; scanned PDFs rejected with clear message
- [ ] Notifications created for admins on match/review; for residents on approve/reject
- [ ] All monetary values use DECIMAL; no floating point
- [ ] Proof files stored in GCS private bucket; signed URLs generated for viewing

---

## Phase 5 — Frontend Integration & End-to-End Acceptance

**Status update:** Frontend integration and local API E2E acceptance walkthrough are complete:
- **Completed:** Replaced mock/demo API calls, role switcher, and simulation buttons with the typed Java REST client (`lib/api-client.ts`), in-memory access token + `HttpOnly` refresh cookie rotation, role-first `AuthScreen` (Resident email OTP login / DB-backed society-building-flat signup + Society Admin Argon2id password & `admin_login` OTP + forced temporary password change), `OnboardingScreen` (pending/rejected status & join request), role-scoped resident & admin/treasurer portals (`app/page.tsx`), private proof inspection modal (`ScreenshotModal.tsx`), `V006__role_auth_and_pending_signups.sql`, `AdminHashGenerator`, `tsc --noEmit`, 25 Vitest tests, 63 Maven tests, `next build`, and an 11-step local backend+MySQL E2E acceptance walkthrough.
- **Remaining:** Browser UI testing with live Google SMTP and live `GEMINI_API_KEY` before Phase 6 Cloud Run deployment.

**Goal:** Connect all UI screens to the Java API; remove demo controls; run complete resident/admin scenarios.

**Duration:** 2 weeks

### Deliverables

| # | Deliverable | Owner | Dependencies |
|---|------------|-------|-------------|
| 5.1 | Frontend API client updated to Java backend base URL | Member 1 | All Phase 2–4 APIs |
| 5.2 | Remove role switcher, demo scenarios, mock data UI | Member 1 | — |
| 5.3 | Auth flow integration (OTP screens → token storage → API calls) | Member 1 | Phase 2 auth |
| 5.4 | End-to-end: resident signup → join → upload → matched → admin approve → ledger credited | All | Phases 2–4 |
| 5.5 | End-to-end: bank CSV import → submissions auto-match → admin reviews | All | Phases 2–4 |
| 5.6 | Authorization edge cases: wrong role, wrong society, expired session | Member 3 + Member 1 | Phase 2 |
| 5.7 | Error state UI (network errors, 429, 403, 500) | Member 1 | — |
| 5.8 | Responsive / mobile testing | Member 1 | — |
| 5.9 | Accessibility audit | Member 1 | — |
| 5.10 | Performance review (API response times, file upload UX) | All | Staging environment |

### Acceptance Criteria

- [ ] No demo data, demo login, or role switcher in production build
- [ ] All screens connected to live Java API
- [ ] Defined resident and admin scenarios pass against staging with synthetic data
- [ ] Error states displayed properly (not raw JSON)
- [ ] Session refresh works transparently
- [ ] Mobile-responsive on common screen sizes

---

## Phase 6 — Cloud Run Deployment & Operations

**Goal:** Deploy to production Cloud Run with managed MySQL, secure secrets, monitoring, and documented operations.

**Duration:** 1–2 weeks

### Deliverables

| # | Deliverable | Owner | Dependencies |
|---|------------|-------|-------------|
| 6.1 | Cloud Run service configuration (Dockerfile, service.yaml) | Member 3 | Phase 1 skeleton |
| 6.2 | Cloud SQL MySQL instance provisioned | Member 2 + ops | GCP project confirmed |
| 6.3 | GCS bucket provisioned (private, correct IAM) | Member 4 + ops | GCP project confirmed |
| 6.4 | Google Secret Manager: DB password, SMTP password, JWT secret, Gemini key | Member 3 + ops | — |
| 6.5 | Flyway migrations run against Cloud SQL | Member 2 | 6.2 |
| 6.6 | Domain + TLS + CORS configuration | Member 3 | Domain registered |
| 6.7 | Health checks configured for Cloud Run | Member 3 | — |
| 6.8 | Structured logging → Cloud Logging | Member 3 | — |
| 6.9 | Alerting: health check failures, error rate spikes | Member 3 + ops | — |
| 6.10 | Backup/restore documentation for Cloud SQL | Member 2 | 6.2 |
| 6.11 | Rollback procedure documented | Member 3 | — |
| 6.12 | Frontend deployed and pointed to production API | Member 1 | 6.6 |
| 6.13 | Smoke test with controlled test society/accounts | All | 6.1–6.12 |

### Acceptance Criteria

- [ ] `curl https://api.pearlsociety.in/api/v1/health` returns 200
- [ ] Flyway migrations create a clean database from scratch
- [ ] No credentials in code, environment defaults, or Git history
- [ ] SMTP sends real emails (test only to team accounts)
- [ ] File uploads stored in GCS; Cloud Run restarts don't lose data
- [ ] Database backups configured; tested restore documented
- [ ] Monitoring alerts configured and tested
- [ ] Only test society data exists; no demo/mock data in production

---

## Dependency Summary

```mermaid
flowchart LR
    P1["Phase 1<br/>Foundation"] --> P2["Phase 2<br/>Identity & Auth"]
    P2 --> P3["Phase 3<br/>Society & Invoices"]
    P3 --> P4["Phase 4<br/>Payments & Reconciliation"]
    P4 --> P5["Phase 5<br/>Frontend Integration"]
    P5 --> P6["Phase 6<br/>Cloud Run Deploy"]

    P1 -->|"skeleton, config"| P3
    P2 -->|"auth filter"| P4
    P1 -->|"Docker Compose"| P2
```

---

## Risk Register

| Risk | Likelihood | Impact | Mitigation |
|------|-----------|--------|------------|
| PDF bank statements are mostly scanned images | High | Medium | Prioritize CSV; PDF is best-effort with clear error messages |
| Gemini Vision hallucinating UTR values | Medium | High | Never auto-credit; admin reviews all matches |
| Concurrent approvals creating duplicate credits | Medium | Critical | FOR UPDATE locks + UNIQUE constraints + application checks |
| GCP project/billing not provisioned in time | Medium | High | Development proceeds with Docker Compose locally; deployment deferred |
| Team disagreement on partial payment / overpayment rules | Medium | Medium | Document options in PAYMENT_RULES.md; decide in Phase 1 review meeting |
| SMTP rate limits from Google | Low | Medium | Queue emails; use Google Workspace SMTP relay with higher limits |
| Credential rotation delays | Medium | High | Start rotation immediately; track in issue tracker |
