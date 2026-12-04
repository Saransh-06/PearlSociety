# Pearl Society — Architecture Design Document

> **Phase 1 — Foundation Review Draft**
> Status: DRAFT — pending team review before implementation.

---

## 1. System Overview

Pearl Society automates residential society maintenance-payment collection and reconciliation. Residents upload UPI payment screenshots; the system extracts transaction details with AI, matches them against trusted bank statement records, and routes matched submissions to an admin for a final approve/reject decision. Only an admin-approved submission backed by a matching uncredited bank transaction can create a ledger entry.

> [!IMPORTANT]
> A screenshot is a **claim**, not proof of payment. AI extraction output alone **never** credits a user's ledger. Only a matching, uncredited bank transaction confirmed by an authorized admin decision creates a ledger entry.

---

## 2. Service Boundaries

```mermaid
flowchart LR
    subgraph Client["Frontend — Next.js 14"]
        UI["React SPA<br/>(pages, components)"]
    end

    subgraph Backend["Backend — Java Spring Boot"]
        API["REST API<br/>/api/v1/*"]
        AUTH["Auth / OTP<br/>Service"]
        PAY["Payment /<br/>Reconciliation"]
        NOTIF["Notification<br/>Service"]
    end

    subgraph Data["Data & Storage"]
        DB["MySQL 8.0+<br/>(Flyway migrations)"]
        OBJ["Cloud Storage<br/>(GCS / S3-compat)"]
    end

    subgraph External["External Services"]
        SMTP["Google SMTP<br/>(email relay)"]
        AI["Gemini Vision AI<br/>(extraction)"]
    end

    UI -->|"HTTPS REST<br/>JSON + multipart"| API
    API --> AUTH
    API --> PAY
    API --> NOTIF
    AUTH --> DB
    PAY --> DB
    PAY --> OBJ
    PAY --> AI
    NOTIF --> SMTP
    NOTIF --> DB
    AUTH --> SMTP
```

| Layer | Technology | Owner | Deployment |
|-------|-----------|-------|------------|
| Frontend | Next.js 14 / TypeScript / Tailwind / Recharts | Member 1 | Static hosting or Vercel/Cloud Run |
| Backend API | Java 21 + Spring Boot 3.3+ | Members 2, 3, 4 | Google Cloud Run (containerized) |
| Database | MySQL 8.0+ with Flyway migrations | Member 2 (schema owner) | Cloud SQL or self-managed |
| Object Storage | Google Cloud Storage (private bucket) | Member 4 | GCS bucket, private ACL |
| Email Relay | Google SMTP (smtp.gmail.com:587) | Member 3 | SMTP credentials in Secret Manager |
| AI Extraction | Google Gemini Vision API | Member 4 | API key in Secret Manager |

---

## 3. What Each Layer Owns

### 3.1 Frontend (Next.js)

- **Owns:** UI pages, components, responsive layout, accessible states, API client, local form validation, loading/error states.
- **Does NOT own:** Authentication decisions, role enforcement, financial calculations, file storage, OTP generation/verification. The frontend never supplies `user_id`, `society_id`, `flat_id`, or `role` as trusted identifiers — these are derived server-side from the authenticated session.
- **API base URL:** Configurable via `NEXT_PUBLIC_API_URL` environment variable (e.g., `https://api.pearlsociety.in/api/v1`).
- **Existing demo controls** (role switcher, hardcoded demo scenarios) will be removed when the Java backend is integrated.

### 3.2 Backend API (Spring Boot)

- **Owns:** All authentication/authorization, OTP generation and verification, session/token issuance, request validation, business logic, database access, file storage coordination, AI extraction orchestration, reconciliation, ledger posting, notifications, audit logging.
- **Does NOT own:** UI rendering. The backend is a stateless REST API.
- **Key principles:**
  - Every endpoint authenticates the caller and enforces role + society scope.
  - All monetary calculations use `BigDecimal` / `DECIMAL`.
  - All timestamps in UTC.
  - Structured JSON logging with request IDs.
  - No demo/mock identity fallback in any non-dev profile.

### 3.3 Database (MySQL)

- **Owns:** Canonical data model, referential integrity, unique constraints, indexes.
- **Managed by:** Flyway versioned SQL migrations. No hand-edited production schema.
- **Key constraints enforced at DB level:**
  - Unique `(society_id, normalized_utr)` on `bank_transactions`
  - Unique `submission_id` and `bank_transaction_id` on `ledger_entries`
  - Unique `(society_id, flat_id, billing_period)` on `invoices`
  - Foreign key cascades and restrictions as defined in DATABASE_DESIGN.md

### 3.4 Object Storage (GCS)

- **Owns:** Durable, private storage of payment proof files.
- **Access:** Backend generates signed URLs for admin viewing; files are never publicly accessible.
- **Cloud Run local disk is ephemeral** — never used for persistent file storage.

### 3.5 Google SMTP

- **Owns:** Email delivery only. It is NOT the identity or OTP authority.
- **The backend** generates, hashes, stores, rate-limits, and verifies OTPs. SMTP is a transport.

### 3.6 AI Extraction (Gemini Vision)

- **Owns:** Image-to-structured-data extraction. Provides extracted fields and confidence scores.
- **Does NOT own:** Financial decisions. AI output is advisory input to the reconciliation engine.

---

## 4. Full Upload-to-Ledger Flow

### 4.1 Sequence Diagram

```mermaid
sequenceDiagram
    actor R as Resident
    participant FE as Frontend
    participant API as Backend API
    participant Store as Cloud Storage
    participant AI as Gemini Vision
    participant DB as MySQL
    participant Admin as Admin User
    participant SMTP as Email

    R->>FE: Selects screenshot file
    FE->>FE: Client-side validation<br/>(type, size ≤ 5MB)
    FE->>API: POST /api/v1/payments/submissions<br/>(multipart: file + idempotency_key)

    API->>API: Authenticate session<br/>Resolve user, society, flat, role
    API->>API: Validate file (MIME, size)
    API->>API: Compute SHA-256 hash

    API->>DB: Check duplicate by hash<br/>(same society)
    DB-->>API: No duplicate

    API->>Store: Upload file to private bucket<br/>(society/user/uuid.ext)
    Store-->>API: Object key confirmed

    API->>DB: INSERT payment_submission<br/>(status = 'received')

    API->>AI: Send image for extraction
    AI-->>API: Extracted fields + confidence

    API->>DB: UPDATE submission with<br/>extracted fields (status = 'processing')

    API->>API: Validate extraction<br/>(amount > 0, UTR format, date range, confidence)

    alt Validation fails or low confidence
        API->>DB: status = 'pending_review'
        API->>DB: INSERT notification for admins
        API->>SMTP: Email admin notification
        API-->>FE: 200 OK — pending review
        FE-->>R: "Uploaded — under review"
    else Validation passes
        API->>DB: Check duplicate UTR<br/>(ledger, bank_tx, submissions)
        alt Duplicate UTR found
            API->>DB: status = 'duplicate'
            API-->>FE: 409 Conflict — duplicate
            FE-->>R: "Duplicate detected"
        else No duplicate
            API->>DB: SELECT bank_transactions<br/>WHERE normalized_utr = ? AND society_id = ?<br/>AND is_consumed = FALSE
            alt No bank match
                API->>DB: status = 'pending_review'
                API->>DB: INSERT notification for admins
                API->>SMTP: Email admin notification
                API-->>FE: 200 OK — pending review
                FE-->>R: "Uploaded — awaiting bank match"
            else Bank match found
                API->>API: Compare amount (exact),<br/>date (≤ 5 day tolerance),<br/>society scope
                alt Amount mismatch or date outlier
                    API->>DB: status = 'pending_review'
                    API->>DB: INSERT notification for admins
                    API-->>FE: 200 OK — review needed
                    FE-->>R: "Needs admin review"
                else Strong match
                    API->>DB: status = 'matched'
                    API->>DB: INSERT notification for admins<br/>("ready for decision")
                    API->>SMTP: Email admin notification
                    API-->>FE: 200 OK — matched, awaiting admin
                    FE-->>R: "Matched — awaiting admin approval"
                end
            end
        end
    end

    Note over Admin,API: Admin reviews the submission

    Admin->>FE: Opens review queue
    FE->>API: GET /api/v1/admin/submissions?status=matched,pending_review

    Admin->>FE: Clicks Approve on matched submission
    FE->>API: POST /api/v1/admin/submissions/{id}/approve

    API->>DB: BEGIN TRANSACTION
    API->>DB: SELECT submission FOR UPDATE<br/>(verify status = matched/pending_review)
    API->>DB: SELECT bank_transaction FOR UPDATE<br/>(verify is_consumed = FALSE)
    API->>DB: UPDATE bank_transaction SET is_consumed = TRUE
    API->>DB: INSERT ledger_entry
    API->>DB: INSERT payment_allocation(s)
    API->>DB: UPDATE invoice(s) paid_amount, balance
    API->>DB: UPDATE submission status = 'approved'
    API->>DB: INSERT admin_decision record
    API->>DB: INSERT audit_log
    API->>DB: COMMIT

    API->>DB: INSERT notification for resident
    API->>SMTP: Email resident confirmation
    API-->>FE: 200 OK — approved + ledger entry

    FE-->>Admin: "Payment approved and credited"
```

### 4.2 State Machine

```mermaid
stateDiagram-v2
    [*] --> received: Upload accepted

    received --> processing: AI extraction starts

    processing --> pending_review: Validation fails OR<br/>no bank match OR<br/>amount/date mismatch
    processing --> matched: Strong bank match<br/>(UTR + amount)
    processing --> duplicate: Duplicate UTR/hash detected
    processing --> failed: System error

    pending_review --> matched: Admin links bank tx<br/>or bank feed arrives
    pending_review --> rejected: Admin rejects
    pending_review --> duplicate: Later duplicate detected

    matched --> approved: Admin approves<br/>(atomic ledger credit)
    matched --> rejected: Admin rejects
    matched --> pending_review: Bank tx consumed elsewhere

    duplicate --> [*]
    rejected --> [*]
    failed --> [*]
    approved --> [*]
```

---

## 5. What the Resident Sees at Each Stage

| Submission Status | Resident Dashboard Display | Ledger Impact |
|---|---|---|
| `received` | "Processing your upload…" (spinner) | None |
| `processing` | "Analyzing payment details…" | None |
| `matched` | "Payment matched with bank record — awaiting admin confirmation" | None |
| `pending_review` | "Under review by society admin" with reason | None |
| `approved` | "✅ Payment verified and credited" with amount, UTR, date | Ledger entry created; invoice balance reduced |
| `rejected` | "❌ Payment rejected" with admin notes | None |
| `duplicate` | "⚠️ Duplicate submission detected" | None |
| `failed` | "System error — please re-upload" | None |

---

## 6. What the Admin Sees at Each Stage

| Queue View | Available Actions | Notifications |
|---|---|---|
| **Matched submissions** — highest priority | Approve (credits ledger) or Reject (with reason) | In-app badge + email when new match arrives |
| **Pending review** — needs investigation | Approve (if admin links a bank tx), Reject, or hold | In-app badge + email when new review needed |
| **Approved** — history | View ledger entry, audit trail | — |
| **Rejected** — history | View rejection reason, re-open if needed | — |
| **Bank feed** — imported transactions | View credited/uncredited status, import new CSV/PDF | — |
| **Society-wide ledger** — per-flat totals | View flat-level breakdown, export | — |

---

## 7. Failure Paths

### 7.1 Upload Failures

| Failure | Backend Response | Resident Experience |
|---|---|---|
| File too large (> 5 MB) | 400 with message | "File exceeds 5 MB limit" |
| Invalid MIME type | 400 with message | "Only PNG, JPEG, WEBP accepted" |
| Storage upload fails | 500, submission not created | "Upload failed — please retry" |
| AI extraction timeout | Submission saved as `pending_review` | "Under review" — admin can manually process |
| Duplicate hash | 409 Conflict | "This file was already uploaded" |

### 7.2 Reconciliation Failures

| Failure | Backend Behavior | Admin Experience |
|---|---|---|
| UTR not in bank feed | `pending_review` | Appears in review queue; may resolve when bank feed is imported |
| Amount mismatch (UTR found) | `pending_review` with reason | Admin sees both amounts; can reject or investigate |
| Date discrepancy > 5 days | `pending_review` with warning | Admin sees date comparison |
| Bank tx already consumed | `duplicate` | Admin sees which submission consumed it |
| Society mismatch | `pending_review` with security flag | Admin alerted to cross-society UTR claim |

### 7.3 Approval Failures

| Failure | Backend Behavior | Admin Experience |
|---|---|---|
| Bank tx consumed between match and approval (race) | 409 Conflict, approval fails | "Bank transaction already consumed — please review" |
| Submission already approved | 409 idempotent check | "Already approved" |
| Submission already rejected | 400 invalid transition | "Cannot approve a rejected submission" |
| Database transaction failure | 500, full rollback | "Approval failed — no ledger entry created. Retry." |

---

## 8. Security Architecture

### 8.1 Authentication

- **Email OTP** for signup verification and/or passwordless login (team decision pending — see §10).
- OTPs: purpose-bound, 6-digit, cryptographically random, hashed at rest (HMAC-SHA256 with server pepper), 5-minute TTL, single-use, max 5 attempts, max 3 resends per 15 minutes.
- Session tokens: JWT or opaque (team decision pending), issued after OTP verification, short-lived with refresh rotation.
- SMTP credentials stored in Google Secret Manager, never in code or database.

### 8.2 Authorization

- Every API endpoint checks: (1) valid session, (2) active society membership, (3) required role, (4) society scope.
- Server derives `user_id`, `society_id`, `flat_id`, and `role` from the authenticated session — never from request parameters.
- Role hierarchy: `resident` < `treasurer` < `admin`.
- Public signup → `resident` role only. Admin/treasurer accounts require trusted provisioning.

### 8.3 Data Isolation

- All queries include `WHERE society_id = ?` from the authenticated session.
- Residents see only their own flat's invoices, submissions, and ledger entries.
- Admins see their society's data only.

### 8.4 File Security

- Payment proof files stored in a private GCS bucket.
- Backend generates time-limited signed URLs for admin viewing.
- Files are never served from Cloud Run local disk in production.

---

## 9. Infrastructure & Deployment

### 9.1 Cloud Run Configuration

```yaml
# Proposed Cloud Run service configuration
service: pearl-society-api
region: TBD  # 🔴 TEAM DECISION: asia-south1 (Mumbai) recommended
cpu: 1
memory: 512Mi
min-instances: 0
max-instances: 10
concurrency: 80
timeout: 300s
port: 8080

env:
  SPRING_PROFILES_ACTIVE: cloud
  DB_HOST: (from Secret Manager)
  DB_PASSWORD: (from Secret Manager)
  SMTP_PASSWORD: (from Secret Manager)
  GEMINI_API_KEY: (from Secret Manager)
  GCS_BUCKET: (from Secret Manager)
  JWT_SECRET: (from Secret Manager)
```

### 9.2 Local Development

```yaml
# docker-compose.yml provides:
- MySQL 8.0 on port 3306
- Backend on port 8080
- Frontend on port 3000 (npm run dev)
```

### 9.3 Configuration Profiles

| Profile | Database | Storage | Email | AI |
|---------|----------|---------|-------|-----|
| `local` | Docker MySQL | Local filesystem (dev only) | Console logger (no SMTP) | Mock extractor or Gemini |
| `cloud` | Cloud SQL MySQL | GCS private bucket | Google SMTP | Gemini Vision API |
| `test` | H2 / Testcontainers MySQL | In-memory | Mock | Mock |

---

## 10. Unresolved Team Decisions

> [!WARNING]
> The following decisions must be confirmed by the team before implementation proceeds.

| # | Decision | Options | Recommendation | Owner |
|---|----------|---------|----------------|-------|
| 1 | OTP purpose | Email verification only vs. passwordless login vs. both | Both: OTP for email verification at signup, OTP for passwordless login | All |
| 2 | Session strategy | JWT (stateless) vs. opaque tokens (server-side session store) | JWT with short access (15 min) + refresh token (7 days) in httpOnly cookie | Member 3 |
| 3 | Java version | 17 vs. 21 | Java 21 (LTS, Cloud Run supports it) | Member 3 |
| 4 | Spring Boot version | 3.2.x vs. 3.3.x vs. 3.4.x | 3.3.x (latest stable at time of writing) | Member 3 |
| 5 | MySQL version | 8.0 vs. 8.4 vs. 9.x | 8.0 (broadest Cloud SQL support) | Member 2 |
| 6 | MySQL hosting | Cloud SQL vs. PlanetScale vs. self-managed on GCE | Cloud SQL (managed, automatic backups) | All |
| 7 | Cloud Run region | asia-south1 (Mumbai) vs. other | asia-south1 for India latency | All |
| 8 | GCP project | Existing project vs. new | 🔴 Must confirm project ID and billing | All |
| 9 | Object storage | GCS vs. Supabase Storage (retained) vs. S3-compatible | GCS (native to Cloud Run) | Member 4 |
| 10 | Multi-society per user | Allow one user in multiple societies? | Yes, via `society_memberships` table | Member 2 |
| 11 | Multi-flat per user | Allow one user to own multiple flats? | Yes, via `flat_members` table (one primary) | Member 2 |
| 12 | Password auth | OTP-only vs. OTP + password | OTP-only recommended (simpler, no password storage) | All |
| 13 | Admin bootstrap | Seed script vs. CLI command vs. first-user-is-admin | CLI/migration seed for first admin; subsequent via admin invite | Member 3 |
| 14 | Frontend hosting | Vercel vs. Cloud Run vs. Firebase Hosting | Separate decision from backend | Member 1 |
| 15 | Partial payment policy | Allow amount < invoice total? Split across invoices? | See PAYMENT_RULES.md §6 | All |
| 16 | Overpayment policy | Credit to next invoice? Hold as advance? | See PAYMENT_RULES.md §7 | All |
| 17 | Bank statement PDF parsing | OCR-based vs. text extraction vs. defer to CSV-only | Phase 1: document approach; Phase 4: implement | Member 4 |
| 18 | CORS origins | Specific frontend domain(s) vs. wildcard (dev only) | Explicit allowed origins per profile | Member 3 |

---

## 11. Repository Layout (Proposed)

```
PearlSociety/
├── frontend/                          # Existing Next.js app (moved from root)
│   ├── app/
│   ├── components/
│   ├── lib/
│   ├── public/
│   ├── package.json
│   └── ...
├── backend/
│   ├── pom.xml                        # Java 21 + Spring Boot 3.3
│   ├── Dockerfile
│   ├── docker-compose.yml             # Local MySQL + backend
│   ├── src/main/java/in/pearlsociety/
│   │   ├── PearlSocietyApplication.java
│   │   ├── config/                    # Security, CORS, OpenAPI, etc.
│   │   ├── auth/                      # OTP, session, authentication
│   │   ├── user/                      # Users, profiles
│   │   ├── society/                   # Societies, memberships, flats
│   │   ├── invoice/                   # Invoice generation, queries
│   │   ├── payment/                   # Submissions, reconciliation, ledger
│   │   ├── bank/                      # Bank statement import, transactions
│   │   ├── notification/              # In-app + email notifications
│   │   ├── audit/                     # Audit logging
│   │   └── common/                    # Shared DTOs, exceptions, filters
│   ├── src/main/resources/
│   │   ├── application.yml
│   │   ├── application-local.yml
│   │   ├── application-cloud.yml
│   │   └── db/migration/             # Flyway V*.sql files
│   └── src/test/java/...
├── docs/
│   ├── ARCHITECTURE.md                # This file
│   ├── DATABASE_DESIGN.md
│   ├── API_CONTRACT.md
│   ├── PAYMENT_RULES.md
│   └── PHASE_PLAN.md
├── .env.example                       # Placeholders only — NO real values
└── README.md
```

> [!CAUTION]
> The current `.env.example` contains real credential values (Supabase keys, Gemini API key, Sarvam API key). These must be **rotated with their respective providers** and replaced with placeholder text before any further commits.

---

## 12. Existing Codebase Inventory (Phase 1 Findings)

### 12.1 Credential-Bearing Files

| File | Variables | Action Required |
|------|-----------|-----------------|
| `.env.example` | `NEXT_PUBLIC_SUPABASE_URL`, `NEXT_PUBLIC_SUPABASE_ANON_KEY`, `SUPABASE_SERVICE_ROLE_KEY`, `GEMINI_API_KEY`, `SARVAM_API_KEY` | 🔴 Rotate all keys with providers; replace with `YOUR_*_HERE` placeholders |

### 12.2 Hardcoded Identities

| File | Identity | Issue |
|------|----------|-------|
| `lib/db/index.ts` | "Rahul Sharma" (resident), "Vikram Mehta" (admin) | Demo MockDatabase with fixed UUIDs |
| `app/api/payments/upload/route.ts` | `authenticateUser()` → falls back to first mock resident | No real auth; demo identity fallback |
| `app/api/dashboard/resident/route.ts` | Hardcoded to `mockDb.profiles.find(p => p.role === 'resident')` | Always returns "Rahul Sharma" |
| `app/api/admin/reconcile/route.ts` | `actor_id: 'u0000000-...-000000000001'` | Hardcoded admin actor UUID |

### 12.3 Demo/Mock Data Paths

| File | Description |
|------|-------------|
| `lib/db/index.ts` | Full in-memory MockDatabase (societies, flats, profiles, invoices, bank_transactions) |
| `supabase/seed.sql` | SQL seed with demo societies, flats, invoices, bank transactions |
| `app/page.tsx` | Client-side role switcher (`resident`/`admin` toggle) with no auth |
| `components/layout/Navbar.tsx` | Role switcher rendered in navigation |

### 12.4 Current API Routes (to be retired)

All five Next.js API routes operate on in-memory MockDatabase or Supabase and will be replaced by Java Spring Boot endpoints:

| Route | Method | Replacement |
|-------|--------|-------------|
| `/api/dashboard/resident` | GET | `GET /api/v1/resident/dashboard` |
| `/api/dashboard/admin` | GET | `GET /api/v1/admin/dashboard` |
| `/api/payments/upload` | POST | `POST /api/v1/payments/submissions` |
| `/api/admin/reconcile` | POST | `POST /api/v1/admin/submissions/{id}/approve` + `/reject` |
| `/api/admin/import-bank-statement` | POST | `POST /api/v1/admin/bank-statements/import` |

### 12.5 Critical Design Issue in Current Code

The existing upload route (`POST /api/payments/upload`) **automatically credits the ledger** when a strong bank match is found — without admin approval. The new architecture **requires admin approval** before any ledger credit, even on exact match. The `matched` state is a gate, not a trigger.
