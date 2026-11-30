# Pearl Society — Database Design Document

> **Phase 2 — Identity, Membership & Hardening Schema**
> Core schema is implemented across Flyway migrations `V001`–`V009` (`backend/src/main/resources/db/migration/`). `V009__phase2_database_and_transaction_hardening.sql` adds `uq_approval_req_active_bank_tx` (generated column enforcing at most one `pending`/`approved` approval request per bank transaction per society), `chk_decision_approved_bank_tx`, confidence range checks, `idx_ai_proposal_pair`, and `chk_invoice_paid_le_total`. Note: `V008` and `V009` are written and pending execution against a live MySQL 8.0 instance.

---

## 1. Entity-Relationship Diagram

```mermaid
erDiagram
    societies ||--o{ society_memberships : "has members"
    societies ||--o{ buildings : "contains"
    societies ||--o{ invoices : "bills"
    societies ||--o{ bank_statement_imports : "receives"
    societies ||--o{ bank_transactions : "records"
    societies ||--o{ payment_submissions : "receives claims"
    societies ||--o{ ledger_entries : "posts credits"
    societies ||--o{ audit_logs : "tracks"
    societies ||--o{ notifications : "generates"

    users ||--o{ society_memberships : "belongs to"
    users ||--o{ email_otps : "receives"
    users ||--o{ payment_submissions : "uploads"
    users ||--o{ admin_decisions : "makes"
    users ||--o{ audit_logs : "acts in"

    buildings ||--o{ flats : "contains"

    flats ||--o{ flat_members : "occupied by"
    flats ||--o{ invoices : "billed to"
    flats ||--o{ payment_submissions : "submitted for"
    flats ||--o{ ledger_entries : "credited to"

    society_memberships ||--o{ flat_members : "linked to flat"

    invoices ||--o{ payment_allocations : "settled by"

    payment_submissions ||--o{ admin_decisions : "decided on"
    payment_submissions ||--|o ledger_entries : "produces"

    bank_statement_imports ||--o{ bank_transactions : "contains"

    bank_transactions ||--|o ledger_entries : "consumed by"

    ledger_entries ||--o{ payment_allocations : "allocated to"

    users {
        BIGINT id PK
        VARCHAR email UK
        VARCHAR normalized_email UK
        VARCHAR full_name
        VARCHAR phone
        BOOLEAN email_verified
        DATETIME email_verified_at
        ENUM account_status
        DATETIME created_at
        DATETIME updated_at
    }

    societies {
        BIGINT id PK
        VARCHAR name
        VARCHAR registration_number
        VARCHAR slug UK
        VARCHAR upi_id
        VARCHAR bank_name
        VARCHAR bank_ifsc
        BOOLEAN active
        DATETIME created_at
    }

    society_memberships {
        BIGINT id PK
        BIGINT society_id FK
        BIGINT user_id FK
        ENUM role
        ENUM status
        BIGINT invited_by FK
        DATETIME created_at
    }

    buildings {
        BIGINT id PK
        BIGINT society_id FK
        VARCHAR name
        BOOLEAN active
        DATETIME created_at
    }

    flats {
        BIGINT id PK
        BIGINT society_id FK
        BIGINT building_id FK
        VARCHAR unit_number
        DECIMAL monthly_maintenance
        BOOLEAN active
        DATETIME created_at
    }

    flat_members {
        BIGINT id PK
        BIGINT flat_id FK
        BIGINT membership_id FK
        BOOLEAN is_primary
        DATETIME created_at
    }

    email_otps {
        BIGINT id PK
        VARCHAR email
        ENUM purpose
        VARCHAR otp_hash
        TINYINT attempts
        DATETIME expires_at
        DATETIME consumed_at
        VARCHAR request_ip
        DATETIME created_at
    }

    invoices {
        BIGINT id PK
        BIGINT society_id FK
        BIGINT flat_id FK
        VARCHAR billing_period
        DATE due_date
        DECIMAL total_amount
        DECIMAL paid_amount
        DECIMAL balance_amount
        ENUM status
        DATETIME created_at
        DATETIME updated_at
    }

    bank_statement_imports {
        BIGINT id PK
        BIGINT society_id FK
        BIGINT uploaded_by FK
        ENUM source_type
        VARCHAR original_filename
        VARCHAR storage_key
        VARCHAR content_hash
        INT total_rows_parsed
        INT transactions_imported
        INT duplicates_skipped
        INT rows_failed
        TEXT parse_warnings
        ENUM import_status
        DATETIME created_at
    }

    bank_transactions {
        BIGINT id PK
        BIGINT society_id FK
        BIGINT import_id FK
        VARCHAR normalized_utr
        VARCHAR raw_utr
        DECIMAL amount
        DATE transaction_date
        VARCHAR payer_name
        VARCHAR payer_account_or_vpa
        TEXT raw_narration
        BOOLEAN is_consumed
        BIGINT consumed_by_ledger_id FK
        DATETIME consumed_at
        DATETIME created_at
    }

    payment_submissions {
        BIGINT id PK
        BIGINT society_id FK
        BIGINT flat_id FK
        BIGINT user_id FK
        VARCHAR proof_storage_key
        VARCHAR proof_content_hash
        ENUM proof_mime_type
        INT proof_size_bytes
        DECIMAL extracted_amount
        VARCHAR extracted_utr
        VARCHAR extracted_normalized_utr
        DATE extracted_date
        VARCHAR extracted_recipient
        VARCHAR extracted_payer
        JSON ai_confidence
        JSON ai_raw_response
        ENUM status
        VARCHAR idempotency_key UK
        DATETIME created_at
        DATETIME updated_at
    }

    admin_decisions {
        BIGINT id PK
        BIGINT submission_id FK
        BIGINT decided_by FK
        ENUM decision
        TEXT reason
        BIGINT linked_bank_transaction_id FK
        DATETIME created_at
    }

    ledger_entries {
        BIGINT id PK
        BIGINT society_id FK
        BIGINT flat_id FK
        BIGINT submission_id FK
        BIGINT bank_transaction_id FK
        BIGINT decision_id FK
        DECIMAL amount_credited
        VARCHAR normalized_utr
        DATE payment_date
        ENUM verification_method
        DATETIME posted_at
    }

    payment_allocations {
        BIGINT id PK
        BIGINT ledger_entry_id FK
        BIGINT invoice_id FK
        DECIMAL amount_allocated
        DATETIME created_at
    }

    audit_logs {
        BIGINT id PK
        BIGINT society_id FK
        BIGINT actor_id FK
        VARCHAR action
        VARCHAR entity_type
        BIGINT entity_id
        JSON details
        VARCHAR request_id
        VARCHAR ip_address
        DATETIME created_at
    }

    notifications {
        BIGINT id PK
        BIGINT society_id FK
        BIGINT user_id FK
        ENUM channel
        ENUM notification_type
        VARCHAR title
        TEXT body
        BIGINT reference_id
        VARCHAR reference_type
        BOOLEAN is_read
        DATETIME read_at
        BOOLEAN email_sent
        DATETIME email_sent_at
        DATETIME created_at
    }
```

---

## 2. Table Definitions

### Phase 2 migration notes

`V001` creates `users`, `societies`, `society_memberships`, `buildings`, `flats`, `flat_members`, `email_otps`, `audit_logs`, and `notifications`. It uses InnoDB, `utf8mb4_0900_ai_ci`, `BIGINT` auto-increment identifiers, UTC-compatible `DATETIME(6)` timestamps, and `DECIMAL` for recurring maintenance amounts. The migration adds composite foreign keys so a flat membership cannot connect a flat and a membership from different societies.

`email_otps.user_id` is nullable because signup verification can be requested before a user row exists. `normalized_email` is stored on the OTP row to support that flow. The backend must store a keyed HMAC digest, never a plaintext OTP, and must enforce purpose, expiry, attempt limits, resend throttling, one-time consumption, and generic responses. The database does not by itself enforce the rate limits.

Role assignment, email verification, and membership approval require trusted backend workflows. These tables do not make public signup an admin, and they do not constitute a session/token implementation. No production or demo user is seeded by the migration.

The `V000` empty baseline and `V001` migration should be applied only to a fresh project-owned database. Later schema changes must use new forward-only Flyway migrations; do not edit an already-applied migration in a shared environment.

### 2.1 `users`

Stores user identity independently of any society. Email is the login credential.

```sql
CREATE TABLE users (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    email           VARCHAR(255) NOT NULL,
    normalized_email VARCHAR(255) NOT NULL,  -- lowercase, trimmed
    full_name       VARCHAR(255) NOT NULL,
    phone           VARCHAR(20),
    email_verified  BOOLEAN NOT NULL DEFAULT FALSE,
    email_verified_at DATETIME,
    account_status  ENUM('active', 'suspended', 'deactivated') NOT NULL DEFAULT 'active',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

    UNIQUE INDEX uq_users_email (email),
    UNIQUE INDEX uq_users_normalized_email (normalized_email),
    INDEX idx_users_status (account_status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> [!NOTE]
> No password column. The recommended login model is OTP-only (passwordless). If the team chooses to add password auth, a `password_hash` column (bcrypt/argon2) would be added here. **Decision pending — see ARCHITECTURE.md §10.**

---

### 2.2 `societies`

```sql
CREATE TABLE societies (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    name                VARCHAR(255) NOT NULL,
    slug                VARCHAR(100) NOT NULL,          -- URL-safe identifier
    registration_number VARCHAR(100),
    address             TEXT,
    upi_id              VARCHAR(100),                   -- society collection VPA
    bank_name           VARCHAR(100),
    bank_ifsc           VARCHAR(20),
    -- bank_account_number stored encrypted or omitted from resident-facing queries
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

    UNIQUE INDEX uq_societies_slug (slug)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> [!IMPORTANT]
> Full bank account numbers must NOT be exposed to residents via API responses. Store with care; consider encrypting at rest or restricting to admin-only queries.

---

### 2.3 `society_memberships`

Links users to societies with a role. A user may belong to multiple societies.

```sql
CREATE TABLE society_memberships (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id  BIGINT NOT NULL,
    user_id     BIGINT NOT NULL,
    role        ENUM('resident', 'treasurer', 'admin') NOT NULL DEFAULT 'resident',
    status      ENUM('pending', 'active', 'suspended', 'removed') NOT NULL DEFAULT 'pending',
    invited_by  BIGINT,                                -- user who invited/approved
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

    CONSTRAINT fk_sm_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_sm_user    FOREIGN KEY (user_id)    REFERENCES users(id),
    CONSTRAINT fk_sm_inviter FOREIGN KEY (invited_by) REFERENCES users(id),

    UNIQUE INDEX uq_society_user (society_id, user_id),
    INDEX idx_sm_user (user_id),
    INDEX idx_sm_status (society_id, status, role)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> [!WARNING]
> Role is never accepted from public signup. `resident` is the only role assignable via self-registration (after admin approval of join request). `admin` and `treasurer` roles require an existing admin to provision.

---

### 2.4 `buildings`

Optional grouping level (wings/towers). Can be omitted if a society has a single building.

```sql
CREATE TABLE buildings (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id  BIGINT NOT NULL,
    name        VARCHAR(50) NOT NULL,                   -- e.g., "Wing A", "Tower 1"
    active      BOOLEAN NOT NULL DEFAULT TRUE,
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_bldg_society FOREIGN KEY (society_id) REFERENCES societies(id),
    UNIQUE INDEX uq_society_building (society_id, name)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

---

### 2.5 `flats`

```sql
CREATE TABLE flats (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id          BIGINT NOT NULL,
    building_id         BIGINT,                         -- nullable if no building grouping
    unit_number         VARCHAR(20) NOT NULL,            -- e.g., "101", "A-402"
    floor_number        SMALLINT,
    area_sqft           DECIMAL(10,2),
    monthly_maintenance DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    active              BOOLEAN NOT NULL DEFAULT TRUE,
    created_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at          DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

    CONSTRAINT fk_flat_society  FOREIGN KEY (society_id)  REFERENCES societies(id),
    CONSTRAINT fk_flat_building FOREIGN KEY (building_id) REFERENCES buildings(id),

    UNIQUE INDEX uq_society_unit (society_id, building_id, unit_number),
    INDEX idx_flat_society (society_id, active)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> [!NOTE]
> `current_outstanding_balance` from the existing schema is **not** stored as a column. Instead, it is computed at query time as `SUM(invoice.balance_amount)` for the flat. This avoids balance drift and denormalization bugs.

---

### 2.6 `flat_members`

Links a society membership to a specific flat. Supports multiple members per flat (family) and one user in multiple flats (if policy allows).

```sql
CREATE TABLE flat_members (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    flat_id         BIGINT NOT NULL,
    membership_id   BIGINT NOT NULL,                    -- references society_memberships
    is_primary      BOOLEAN NOT NULL DEFAULT FALSE,     -- primary payer/contact
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_fm_flat       FOREIGN KEY (flat_id)       REFERENCES flats(id),
    CONSTRAINT fk_fm_membership FOREIGN KEY (membership_id) REFERENCES society_memberships(id),

    UNIQUE INDEX uq_flat_membership (flat_id, membership_id),
    INDEX idx_fm_membership (membership_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

---

### 2.7 `email_otps`

```sql
CREATE TABLE email_otps (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    email       VARCHAR(255) NOT NULL,                  -- target email (normalized)
    purpose     ENUM('signup_verification', 'login', 'password_reset', 'email_change') NOT NULL,
    otp_hash    VARCHAR(128) NOT NULL,                  -- HMAC-SHA256 with server pepper
    attempts    TINYINT NOT NULL DEFAULT 0,             -- failed verify attempts
    max_attempts TINYINT NOT NULL DEFAULT 5,
    expires_at  DATETIME NOT NULL,
    consumed_at DATETIME,                               -- set on successful verification
    request_ip  VARCHAR(45),                            -- IPv4 or IPv6
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    INDEX idx_otp_email_purpose (email, purpose, expires_at),
    INDEX idx_otp_cleanup (expires_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> [!CAUTION]
> - **Never store plaintext OTP.** Only store `HMAC-SHA256(otp, server_pepper)`.
> - **Never log OTP values** — not in application logs, audit logs, or error messages.
> - Rows with `expires_at < NOW()` can be purged by a periodic cleanup job.
> - Rate limiting (max requests per email per window) may use this table or a separate in-memory store (Redis/Caffeine).

**Rate limit rules (proposed):**

| Limit | Value | Window |
|-------|-------|--------|
| Max OTP requests per email | 3 | 15 minutes |
| Max verify attempts per OTP | 5 | Lifetime of OTP |
| OTP TTL | 5 minutes | From creation |
| Cooldown between resends | 60 seconds | Per email |

---

### 2.8 `invoices`

```sql
CREATE TABLE invoices (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id      BIGINT NOT NULL,
    flat_id         BIGINT NOT NULL,
    billing_period  VARCHAR(20) NOT NULL,               -- e.g., "2026-11" (YYYY-MM)
    description     VARCHAR(255),                       -- e.g., "November 2026 Maintenance"
    due_date        DATE NOT NULL,
    total_amount    DECIMAL(12,2) NOT NULL,
    paid_amount     DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    balance_amount  DECIMAL(12,2) NOT NULL,             -- total_amount - paid_amount
    status          ENUM('unpaid', 'partially_paid', 'paid', 'overdue', 'cancelled') NOT NULL DEFAULT 'unpaid',
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

    CONSTRAINT fk_inv_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_inv_flat    FOREIGN KEY (flat_id)    REFERENCES flats(id),

    UNIQUE INDEX uq_invoice_period (society_id, flat_id, billing_period),
    INDEX idx_inv_flat_status (flat_id, status),
    INDEX idx_inv_society_period (society_id, billing_period),
    INDEX idx_inv_due_date (due_date, status),

    CONSTRAINT chk_inv_amounts CHECK (total_amount >= 0 AND paid_amount >= 0 AND balance_amount >= 0),
    CONSTRAINT chk_inv_balance CHECK (balance_amount = total_amount - paid_amount)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

---

### 2.9 `bank_statement_imports`

Tracks provenance of each bank statement file imported.

```sql
CREATE TABLE bank_statement_imports (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id              BIGINT NOT NULL,
    uploaded_by             BIGINT NOT NULL,             -- admin/treasurer user
    source_type             ENUM('csv', 'pdf', 'api_feed') NOT NULL,
    original_filename       VARCHAR(255),
    storage_key             VARCHAR(500),                -- object storage path
    content_hash            VARCHAR(64),                 -- SHA-256 of file
    total_rows_parsed       INT NOT NULL DEFAULT 0,
    transactions_imported   INT NOT NULL DEFAULT 0,
    duplicates_skipped      INT NOT NULL DEFAULT 0,
    rows_failed             INT NOT NULL DEFAULT 0,
    parse_warnings          JSON,                        -- array of warning strings
    import_status           ENUM('processing', 'completed', 'completed_with_warnings', 'failed') NOT NULL DEFAULT 'processing',
    created_at              DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_bsi_society  FOREIGN KEY (society_id)  REFERENCES societies(id),
    CONSTRAINT fk_bsi_uploader FOREIGN KEY (uploaded_by) REFERENCES users(id),

    INDEX idx_bsi_society (society_id, created_at DESC),
    INDEX idx_bsi_hash (society_id, content_hash)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> [!NOTE]
> **PDF import approach (Phase 1 documentation):**
> - Many Indian bank PDFs are password-protected or image-based (scanned).
> - Phase 4 will attempt text extraction (Apache PDFBox / Tabula); if the PDF is not machine-readable, mark `import_status = 'failed'` with a warning and require the admin to export as CSV instead.
> - `parse_warnings` captures ambiguous rows, missing UTRs, and format detection issues for admin review.
> - The original file is preserved in object storage regardless of parse success.

---

### 2.10 `bank_transactions`

Trusted incoming payment records from imported bank statements.

```sql
CREATE TABLE bank_transactions (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id              BIGINT NOT NULL,
    import_id               BIGINT,                      -- NULL for direct API feeds
    normalized_utr          VARCHAR(100) NOT NULL,        -- uppercase, stripped whitespace/dashes
    raw_utr                 VARCHAR(100) NOT NULL,        -- original UTR as parsed
    amount                  DECIMAL(12,2) NOT NULL,
    transaction_date        DATE NOT NULL,
    transaction_time        TIME,
    payer_name              VARCHAR(255),
    payer_account_or_vpa    VARCHAR(100),
    raw_narration           TEXT,
    is_consumed             BOOLEAN NOT NULL DEFAULT FALSE,
    consumed_by_ledger_id   BIGINT,                       -- set when consumed
    consumed_at             DATETIME,
    created_at              DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_bt_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_bt_import  FOREIGN KEY (import_id)  REFERENCES bank_statement_imports(id),
    -- consumed_by_ledger_id FK added after ledger_entries table is created

    UNIQUE INDEX uq_society_utr (society_id, normalized_utr),
    INDEX idx_bt_lookup (society_id, normalized_utr, is_consumed),
    INDEX idx_bt_import (import_id),
    INDEX idx_bt_date (society_id, transaction_date DESC),

    CONSTRAINT chk_bt_amount CHECK (amount > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

**UTR Normalization Rules:**
```
normalize(utr) = UPPER(REPLACE(REPLACE(REPLACE(utr, ' ', ''), '-', ''), '_', ''))
```

> [!WARNING]
> **`UNIQUE (society_id, normalized_utr)`** means each UTR can appear at most once per society. If a bank sends the same UTR in two different statements, the second import skips it as a duplicate. If multiple banks use overlapping UTR formats (unlikely but possible with NEFT/RTGS vs UPI), define exceptions in PAYMENT_RULES.md.

---

### 2.11 `payment_submissions`

```sql
CREATE TABLE payment_submissions (
    id                      BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id              BIGINT NOT NULL,
    flat_id                 BIGINT NOT NULL,
    user_id                 BIGINT NOT NULL,
    proof_storage_key       VARCHAR(500) NOT NULL,       -- object storage path
    proof_content_hash      VARCHAR(64) NOT NULL,        -- SHA-256 of file bytes
    proof_mime_type         VARCHAR(50) NOT NULL,
    proof_size_bytes        INT NOT NULL,
    extracted_amount        DECIMAL(12,2),
    extracted_utr           VARCHAR(100),                 -- raw extracted
    extracted_normalized_utr VARCHAR(100),                -- normalized for matching
    extracted_date          DATE,
    extracted_time          TIME,
    extracted_recipient     VARCHAR(255),
    extracted_payer         VARCHAR(255),
    extracted_displayed_status VARCHAR(50),
    ai_confidence           JSON,
    ai_raw_response         JSON,
    status                  ENUM(
                                'received',
                                'processing',
                                'matched',
                                'pending_review',
                                'approved',
                                'rejected',
                                'duplicate',
                                'failed'
                            ) NOT NULL DEFAULT 'received',
    review_notes            TEXT,
    matched_bank_tx_id      BIGINT,                       -- set when matched
    idempotency_key         VARCHAR(100),                 -- client-provided dedup key
    created_at              DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,
    updated_at              DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP ON UPDATE CURRENT_TIMESTAMP,

    CONSTRAINT fk_ps_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_ps_flat    FOREIGN KEY (flat_id)    REFERENCES flats(id),
    CONSTRAINT fk_ps_user    FOREIGN KEY (user_id)    REFERENCES users(id),
    CONSTRAINT fk_ps_banktx  FOREIGN KEY (matched_bank_tx_id) REFERENCES bank_transactions(id),

    UNIQUE INDEX uq_idempotency (society_id, idempotency_key),
    INDEX idx_ps_hash (society_id, proof_content_hash),
    INDEX idx_ps_utr (society_id, extracted_normalized_utr),
    INDEX idx_ps_status (society_id, status),
    INDEX idx_ps_flat (flat_id, status),
    INDEX idx_ps_user (user_id, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> [!NOTE]
> Status values differ from the existing codebase:
> - `verified` → split into `matched` (bank match found, awaiting admin) and `approved` (admin approved, ledger credited)
> - `pending_verification` → removed (redundant with `processing`)
> - New: `matched` gate state before admin decision

---

### 2.12 `admin_decisions`

Immutable record of every admin approve/reject action.

```sql
CREATE TABLE admin_decisions (
    id                          BIGINT AUTO_INCREMENT PRIMARY KEY,
    submission_id               BIGINT NOT NULL,
    decided_by                  BIGINT NOT NULL,         -- admin/treasurer user
    decision                    ENUM('approved', 'rejected') NOT NULL,
    reason                      TEXT,                    -- required for rejection
    linked_bank_transaction_id  BIGINT,                  -- bank tx used for approval
    created_at                  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_ad_submission FOREIGN KEY (submission_id) REFERENCES payment_submissions(id),
    CONSTRAINT fk_ad_decider   FOREIGN KEY (decided_by)    REFERENCES users(id),
    CONSTRAINT fk_ad_banktx    FOREIGN KEY (linked_bank_transaction_id) REFERENCES bank_transactions(id),

    INDEX idx_ad_submission (submission_id),
    INDEX idx_ad_decider (decided_by, created_at DESC),
    INDEX idx_ad_society_time (created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

---

### 2.13 `ledger_entries`

Immutable verified financial postings. Created only on admin approval.

```sql
CREATE TABLE ledger_entries (
    id                  BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id          BIGINT NOT NULL,
    flat_id             BIGINT NOT NULL,
    submission_id       BIGINT NOT NULL,
    bank_transaction_id BIGINT NOT NULL,
    decision_id         BIGINT NOT NULL,
    amount_credited     DECIMAL(12,2) NOT NULL,
    normalized_utr      VARCHAR(100) NOT NULL,
    payment_date        DATE NOT NULL,
    verification_method ENUM('auto_matched_admin_approved', 'admin_manual_approved') NOT NULL,
    posted_at           DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_le_society    FOREIGN KEY (society_id)          REFERENCES societies(id),
    CONSTRAINT fk_le_flat       FOREIGN KEY (flat_id)             REFERENCES flats(id),
    CONSTRAINT fk_le_submission FOREIGN KEY (submission_id)       REFERENCES payment_submissions(id),
    CONSTRAINT fk_le_banktx     FOREIGN KEY (bank_transaction_id) REFERENCES bank_transactions(id),
    CONSTRAINT fk_le_decision   FOREIGN KEY (decision_id)         REFERENCES admin_decisions(id),

    UNIQUE INDEX uq_le_submission (submission_id),
    UNIQUE INDEX uq_le_banktx (bank_transaction_id),
    INDEX idx_le_flat (flat_id, posted_at DESC),
    INDEX idx_le_society (society_id, posted_at DESC),
    INDEX idx_le_utr (society_id, normalized_utr),

    CONSTRAINT chk_le_amount CHECK (amount_credited > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> [!IMPORTANT]
> **`UNIQUE (submission_id)`** — one submission produces at most one ledger entry.
> **`UNIQUE (bank_transaction_id)`** — one bank transaction is consumed by at most one ledger entry.
> These constraints prevent double-crediting at the database level.

---

### 2.14 `payment_allocations`

Maps a ledger entry's amount to one or more invoices.

```sql
CREATE TABLE payment_allocations (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    ledger_entry_id BIGINT NOT NULL,
    invoice_id      BIGINT NOT NULL,
    amount_allocated DECIMAL(12,2) NOT NULL,
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_pa_ledger  FOREIGN KEY (ledger_entry_id) REFERENCES ledger_entries(id),
    CONSTRAINT fk_pa_invoice FOREIGN KEY (invoice_id)      REFERENCES invoices(id),

    UNIQUE INDEX uq_pa_ledger_invoice (ledger_entry_id, invoice_id),
    INDEX idx_pa_invoice (invoice_id),

    CONSTRAINT chk_pa_amount CHECK (amount_allocated > 0)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

> [!NOTE]
> **🔴 TEAM DECISION:** Should one payment be splittable across multiple invoices? If a resident pays ₹6,000 and has two ₹3,000 invoices, should the system create two allocations? Recommended: **yes**, allocate oldest-first. See PAYMENT_RULES.md §6.

---

### 2.15 `audit_logs`

```sql
CREATE TABLE audit_logs (
    id          BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id  BIGINT NOT NULL,
    actor_id    BIGINT,                                  -- NULL for system actions
    action      VARCHAR(100) NOT NULL,                   -- e.g., 'SUBMISSION_APPROVED'
    entity_type VARCHAR(50) NOT NULL,                    -- e.g., 'payment_submission'
    entity_id   BIGINT NOT NULL,
    details     JSON,                                    -- before/after, amounts, etc.
    request_id  VARCHAR(50),                             -- X-Request-Id correlation
    ip_address  VARCHAR(45),
    created_at  DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_al_society FOREIGN KEY (society_id) REFERENCES societies(id),

    INDEX idx_al_society_time (society_id, created_at DESC),
    INDEX idx_al_entity (entity_type, entity_id),
    INDEX idx_al_actor (actor_id, created_at DESC),
    INDEX idx_al_action (society_id, action)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

---

### 2.16 `notifications`

```sql
CREATE TABLE notifications (
    id              BIGINT AUTO_INCREMENT PRIMARY KEY,
    society_id      BIGINT NOT NULL,
    user_id         BIGINT NOT NULL,                     -- recipient
    channel         ENUM('in_app', 'email', 'both') NOT NULL DEFAULT 'both',
    notification_type ENUM(
                        'submission_matched',
                        'submission_needs_review',
                        'submission_approved',
                        'submission_rejected',
                        'bank_import_complete',
                        'invoice_generated',
                        'membership_approved',
                        'general'
                    ) NOT NULL,
    title           VARCHAR(255) NOT NULL,
    body            TEXT,
    reference_id    BIGINT,                              -- linked entity ID
    reference_type  VARCHAR(50),                         -- entity type
    is_read         BOOLEAN NOT NULL DEFAULT FALSE,
    read_at         DATETIME,
    email_sent      BOOLEAN NOT NULL DEFAULT FALSE,
    email_sent_at   DATETIME,
    email_error     VARCHAR(500),
    created_at      DATETIME NOT NULL DEFAULT CURRENT_TIMESTAMP,

    CONSTRAINT fk_notif_society FOREIGN KEY (society_id) REFERENCES societies(id),
    CONSTRAINT fk_notif_user    FOREIGN KEY (user_id)    REFERENCES users(id),

    INDEX idx_notif_user_unread (user_id, is_read, created_at DESC),
    INDEX idx_notif_society (society_id, created_at DESC)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_unicode_ci;
```

---

## 3. Query Patterns for Data Isolation

### 3.1 Resident: "Show me my invoices and ledger"

```sql
-- Step 1: Resolve the resident's flat(s) in their current society
SELECT f.id AS flat_id
FROM flat_members fm
JOIN society_memberships sm ON sm.id = fm.membership_id
JOIN flats f ON f.id = fm.flat_id
WHERE sm.user_id = :authenticated_user_id
  AND sm.society_id = :session_society_id
  AND sm.status = 'active';

-- Step 2: Invoices for those flats
SELECT * FROM invoices
WHERE flat_id IN (:resident_flat_ids)
  AND society_id = :session_society_id
ORDER BY due_date DESC;

-- Step 3: Ledger entries for those flats
SELECT * FROM ledger_entries
WHERE flat_id IN (:resident_flat_ids)
  AND society_id = :session_society_id
ORDER BY posted_at DESC;

-- Step 4: Submission statuses for those flats
SELECT * FROM payment_submissions
WHERE flat_id IN (:resident_flat_ids)
  AND society_id = :session_society_id
  AND user_id = :authenticated_user_id
ORDER BY created_at DESC;
```

> Every query includes `society_id = :session_society_id` from the server-side session. The resident cannot see another society's or flat's data.

### 3.2 Admin: "Show society-wide totals and per-flat ledgers"

```sql
-- Verify admin role in society
SELECT role FROM society_memberships
WHERE user_id = :authenticated_user_id
  AND society_id = :session_society_id
  AND status = 'active'
  AND role IN ('admin', 'treasurer');

-- Society-wide totals
SELECT
    COUNT(DISTINCT f.id) AS total_flats,
    COALESCE(SUM(i.total_amount), 0) AS total_billed,
    COALESCE(SUM(i.paid_amount), 0) AS total_collected,
    COALESCE(SUM(i.balance_amount), 0) AS total_outstanding
FROM flats f
LEFT JOIN invoices i ON i.flat_id = f.id
    AND i.billing_period = :current_period
WHERE f.society_id = :session_society_id
  AND f.active = TRUE;

-- Per-flat ledger
SELECT f.unit_number, le.*
FROM ledger_entries le
JOIN flats f ON f.id = le.flat_id
WHERE le.society_id = :session_society_id
ORDER BY f.unit_number, le.posted_at DESC;
```

---

## 4. Atomic Approval Transaction (Pseudocode)

```sql
START TRANSACTION;

-- 1. Lock submission and verify status
SELECT * FROM payment_submissions WHERE id = :submission_id FOR UPDATE;
-- Assert status IN ('matched', 'pending_review')

-- 2. Lock bank transaction and verify unconsumed
SELECT * FROM bank_transactions WHERE id = :bank_tx_id FOR UPDATE;
-- Assert is_consumed = FALSE AND society_id matches

-- 3. Amount check
-- Assert bank_transactions.amount = submission.extracted_amount (or admin override)

-- 4. Insert admin decision
INSERT INTO admin_decisions (...) VALUES (...);

-- 5. Mark bank transaction consumed
UPDATE bank_transactions SET is_consumed = TRUE, consumed_at = NOW(), consumed_by_ledger_id = :new_ledger_id WHERE id = :bank_tx_id;

-- 6. Insert ledger entry
INSERT INTO ledger_entries (...) VALUES (...);

-- 7. Insert payment allocations and update invoice(s)
-- For each invoice (oldest-first), allocate min(remaining_payment, invoice.balance_amount)
INSERT INTO payment_allocations (...) VALUES (...);
UPDATE invoices SET paid_amount = paid_amount + :allocated, balance_amount = balance_amount - :allocated, status = ... WHERE id = :invoice_id;

-- 8. Update submission status
UPDATE payment_submissions SET status = 'approved', updated_at = NOW() WHERE id = :submission_id;

-- 9. Insert audit log
INSERT INTO audit_logs (...) VALUES (...);

COMMIT;
```

---

## 5. Migration Strategy & Implementation Status

| Migration | Contents | Phase | Status |
|-----------|----------|-------|--------|
| `V000__baseline.sql` | Empty Flyway baseline | Phase 1 | ✅ Applied & verified (local MySQL) |
| `V001__identity_membership_and_otp.sql` | `users`, `societies`, `society_memberships`, `buildings`, `flats`, `flat_members`, `email_otps`, `email_otp_limits`, `auth_sessions`, `audit_logs`, `notifications` | Phase 2 | ✅ Applied & verified (local MySQL) |
| `V002__invoices.sql` | `invoices` | Phase 3 | ✅ Applied & verified (local MySQL) |
| `V003__bank_imports.sql` | `bank_statement_imports`, `bank_transactions` | Phase 4 | ✅ Applied & verified (local MySQL) |
| `V004__payment_submissions.sql` | `payment_submissions` | Phase 4 | ✅ Applied & verified (local MySQL) |
| `V005__decisions_and_ledger.sql` | `admin_decisions`, `ledger_entries`, `payment_allocations`, `advance_credits` | Phase 4 | ✅ Applied & verified (local MySQL) |
| `V006__role_auth_and_pending_signups.sql` | `pending_resident_signups`, `admin_credentials`, `admin_login` OTP purpose | Phase 5/Auth | ✅ Applied & verified (local MySQL) |
| `V007__bank_import_provenance_and_privacy.sql` | `societies.resident_society_ledger_enabled`, `bank_statement_imports.parser_mode`/`gemini_model`, `bank_transactions` provenance | Phase 4/5 | ✅ Applied & verified (local MySQL) |
| `V008__ai_match_proposals_and_approval_requests.sql` | `payment_submissions` AI status/model columns, `bank_transactions` page/confidence columns, `ai_match_proposals`, `admin_approval_requests` | Phase 4/AI | ✅ Added |

> [!NOTE]
> `V001__identity_membership_and_otp.sql` also includes `email_otp_limits` (per-email/purpose request throttling with `FOR UPDATE` row locking) and `auth_sessions` (SHA-256 hashed 7-day rotating opaque refresh tokens). All `DATETIME` columns in `V001` use `DATETIME(6)` UTC, and `email_otps.user_id` is nullable so OTP flows work before or without an active user row.

> [!TIP]
> Flyway migrations are versioned and immutable. Once applied to any environment, a migration file must not be edited. Schema changes go in new migration files.

---

## 6. Unresolved Business Rules for Team Review

| # | Question | Impact | Recommendation |
|---|----------|--------|----------------|
| 1 | Can a user belong to multiple societies? | Schema supports it via `society_memberships` | Yes — common for committee members |
| 2 | Can a user occupy multiple flats in one society? | `flat_members` supports it | Yes, but one must be `is_primary` |
| 3 | Partial payment allocation order? | Affects which invoice gets credited first | Oldest due date first |
| 4 | Overpayment handling? | If payment > total outstanding | Hold as advance credit; see PAYMENT_RULES.md |
| 5 | Should `balance_amount` be a computed column or maintained manually? | Data integrity | Maintained via `CHECK` constraint; recalculated in approval transaction |
| 6 | Soft delete or hard delete for entities? | Data retention | Soft delete (`status = 'removed'`) for memberships; no delete for financial records |
| 7 | Auto-generate `billing_period` format? | Consistency | `YYYY-MM` string (e.g., `2026-11`) |
| 8 | Maximum proof file size? | Storage cost | 5 MB per file (current), adjust if needed |
| 9 | UTR collision across bank formats? | NEFT, RTGS, UPI have different UTR formats | Normalize and trust `UNIQUE(society_id, normalized_utr)` |
| 10 | Retention period for expired OTPs? | Storage hygiene | Purge after 24 hours via scheduled job |
