# Pearl Society — API Contract

> **Phase 1 — Foundation Review Draft**
> Status: DRAFT — pending team review before implementation.
> Base URL: `{API_HOST}/api/v1`

---

## 1. General Conventions

### 1.1 Versioning

All endpoints are prefixed with `/api/v1`. Breaking changes require a new version prefix (`/api/v2`).

### 1.2 Authentication

All endpoints except OTP signup/login require a valid session token:
- `Authorization: Bearer <access_token>` header
- Access tokens are short-lived (15 min recommended)
- Refresh via `POST /api/v1/auth/refresh` with httpOnly refresh cookie

### 1.3 Request IDs

Every request is assigned an `X-Request-Id` (UUID). If the client sends one, the server uses it; otherwise the server generates one. The same ID is returned in the response header and used in audit logs.

### 1.4 Standard Response Envelope

**Success:**
```json
{
  "success": true,
  "data": { ... },
  "meta": {
    "request_id": "550e8400-e29b-41d4-a716-446655440000",
    "timestamp": "2026-11-18T14:30:00Z"
  }
}
```

**Paginated:**
```json
{
  "success": true,
  "data": [ ... ],
  "pagination": {
    "page": 1,
    "page_size": 20,
    "total_items": 47,
    "total_pages": 3
  },
  "meta": { "request_id": "...", "timestamp": "..." }
}
```

**Error:**
```json
{
  "success": false,
  "error": {
    "code": "AMOUNT_MISMATCH",
    "message": "Extracted amount ₹2000 does not match bank transaction ₹3000",
    "details": { "extracted": 2000, "bank": 3000 }
  },
  "meta": { "request_id": "...", "timestamp": "..." }
}
```

### 1.5 HTTP Status Codes

| Code | Usage |
|------|-------|
| 200 | Success |
| 201 | Resource created |
| 400 | Validation error, bad request |
| 401 | Not authenticated |
| 403 | Authenticated but not authorized (wrong role/society) |
| 404 | Resource not found (in user's scope) |
| 409 | Conflict (duplicate, concurrent modification) |
| 413 | Payload too large (file upload) |
| 415 | Unsupported media type |
| 422 | Unprocessable entity (business rule violation) |
| 429 | Rate limited |
| 500 | Internal server error |

### 1.6 Pagination

Query parameters: `page` (1-based, default 1), `page_size` (default 20, max 100).

### 1.7 Timestamps

All timestamps in responses are UTC ISO-8601: `2026-11-18T14:30:00Z`.

### 1.8 Money

All monetary values are numbers with exactly 2 decimal places (server uses `DECIMAL(12,2)` / `BigDecimal`).

### 1.9 CORS

| Profile | Allowed Origins |
|---------|----------------|
| `local` | `http://localhost:3000` |
| `cloud` | `https://pearlsociety.in`, `https://www.pearlsociety.in` (🔴 TBD) |

Methods: `GET, POST, PUT, PATCH, DELETE, OPTIONS`
Headers: `Authorization, Content-Type, X-Request-Id, X-Idempotency-Key`

---

## 2. Auth & OTP Endpoints

### 2.1 Request OTP

```
POST /api/v1/auth/otp/request
```

**Purpose:** Send a one-time code to the user's email for signup verification or login.

**Request:**
```json
{
  "email": "rahul.sharma@example.com",
  "purpose": "login"
}
```
- `purpose`: `"signup_verification"` | `"login"`

**Success Response (200):**
```json
{
  "success": true,
  "data": {
    "message": "If this email is registered, a verification code has been sent.",
    "expires_in_seconds": 300,
    "resend_cooldown_seconds": 60
  }
}
```

> [!IMPORTANT]
> The response is intentionally generic to prevent email enumeration. Whether or not the email exists, the response is the same.

**Error Responses:**

| Code | Error Code | Scenario |
|------|-----------|----------|
| 400 | `INVALID_EMAIL` | Malformed email |
| 429 | `RATE_LIMITED` | Too many requests for this email |

---

### 2.2 Verify OTP

```
POST /api/v1/auth/otp/verify
```

**Request:**
```json
{
  "email": "rahul.sharma@example.com",
  "otp": "482917",
  "purpose": "login"
}
```

**Success Response (200):**
```json
{
  "success": true,
  "data": {
    "access_token": "eyJ...",
    "token_type": "Bearer",
    "expires_in": 900,
    "user": {
      "id": 42,
      "email": "rahul.sharma@example.com",
      "full_name": "Rahul Sharma",
      "email_verified": true,
      "memberships": [
        {
          "membership_id": 10,
          "society_id": 1,
          "society_name": "Pearl Society",
          "slug": "pearl-society",
          "role": "resident",
          "status": "active",
          "flats": [
            {
              "flat_id": 4,
              "unit_number": "A-402",
              "is_primary": true
            }
          ]
        }
      ]
    }
  }
}
```
- Refresh token set as `httpOnly` cookie `ps_refresh` (`SameSite=Lax` local, `SameSite=None; Secure` in cloud HTTPS, `Path=/api/v1/auth`).

**Error Responses:**

| Code | Error Code | Scenario |
|------|-----------|----------|
| 400 | `INVALID_OTP` | Wrong code |
| 400 | `OTP_EXPIRED` | Code past TTL |
| 400 | `OTP_MAX_ATTEMPTS` | Too many failed attempts |
| 429 | `RATE_LIMITED` | Too many verify attempts |

---

### 2.3 Resident Signup (With Society/Building/Flat Selection)

```
POST /api/v1/auth/resident/signup
```

**Request:**
```json
{
  "full_name": "Priya Patel",
  "email": "new.resident@example.com",
  "phone": "+919876543210",
  "society_id": 1,
  "building_id": 2,
  "flat_id": 4
}
```

**Success Response (202 Accepted):**
```json
{
  "success": true,
  "data": {
    "message": "If this address can be registered, a verification code has been sent.",
    "requires_email_verification": true,
    "expires_in_seconds": 300,
    "resend_cooldown_seconds": 60
  }
}
```
- Stores signup details in `pending_resident_signups` (expires in 15 min) and sends `signup_verification` OTP.
- Account and `pending` resident membership + `flat_members` link are created only upon `POST /api/v1/auth/otp/verify`.
- If the email is already registered, returns the same generic 202 response without modifying the existing account.

### 2.3a Public Directory Endpoints (For Signup Selection)

| Method | Path | Description |
|--------|------|-------------|
| `GET` | `/api/v1/public/societies?query=...` | Active societies (`id`, `name`, `slug` only) |
| `GET` | `/api/v1/public/societies/{society_id}/buildings` | Active buildings (`id`, `name`) |
| `GET` | `/api/v1/public/societies/{society_id}/flats?building_id=...` | Active flats (`id`, `building_id`, `building_name`, `unit_number`) |

### 2.3b Society Admin Password + OTP Login

```
POST /api/v1/auth/admin/login
```

**Request:**
```json
{
  "society_id": 1,
  "email": "admin@pearlsociety.in",
  "password": "ProvisionedPassword"
}
```

**Success Response (202 Accepted):**
```json
{
  "success": true,
  "data": {
    "message": "Verification code sent to your provisioned admin email.",
    "purpose": "admin_login",
    "society_id": 1,
    "must_change_password": true,
    "expires_in_seconds": 300,
    "resend_cooldown_seconds": 60
  }
}
```
- Validates Argon2id hash in `admin_credentials`, active user, verified email, and active `admin`/`treasurer` membership in `society_id`.
- 5 failed attempts lock the credential for 15 minutes (`423 ACCOUNT_LOCKED`). Wrong credentials return generic `401 INVALID_CREDENTIALS`.
- Session is issued only after `POST /api/v1/auth/otp/verify` with `purpose: "admin_login"`.

### 2.3c Admin Password Change

```
POST /api/v1/auth/admin/change-password
```
**Role:** Authenticated active `admin` or `treasurer` in `society_id`

**Request:**
```json
{
  "society_id": 1,
  "current_password": "TemporaryPassword123",
  "new_password": "NewStrongPassword123!"
}
```
- Clears `must_change_password` and writes `auth.admin_password_changed` to `audit_logs`.

### 2.3d Legacy Generic Signup

```
POST /api/v1/auth/signup
```

**Request:**
```json
{
  "email": "new.resident@example.com",
  "full_name": "Priya Patel",
  "phone": "+919876543210"
}
```

**Success Response (202 Accepted):**
```json
{
  "success": true,
  "data": {
    "message": "If this address can be registered, a verification code has been sent.",
    "requires_email_verification": true,
    "expires_in_seconds": 300,
    "resend_cooldown_seconds": 60
  }
}
```

- Sends OTP with `purpose: signup_verification` if the account is newly created or still unverified.
- Response is intentionally generic (202) to avoid leaking whether an email is already registered.
- User cannot access authenticated endpoints until email is verified.
- Role, society, and flat are NOT accepted from public signup — user must request to join a society after verifying email.

**Error Responses:**

| Code | Error Code | Scenario |
|------|-----------|----------|
| 400 | `INVALID_INPUT` | Missing/invalid fields |
| 429 | `RATE_LIMITED` | Too many OTP requests for this email |

---

### 2.4 Refresh Token

```
POST /api/v1/auth/refresh
```

- No request body. Uses httpOnly refresh cookie.
- Returns new access token + rotated refresh cookie.

---

### 2.5 Logout

```
POST /api/v1/auth/logout
```

- Invalidates refresh token. Clears cookie.

---

## 3. User & Membership Endpoints

### 3.1 Get Current User Profile

```
GET /api/v1/users/me
```
**Role:** Any authenticated user

**Response:**
```json
{
  "success": true,
  "data": {
    "id": 42,
    "email": "rahul.sharma@example.com",
    "full_name": "Rahul Sharma",
    "phone": "+919820112345",
    "email_verified": true,
    "memberships": [
      {
        "membership_id": 10,
        "society_id": 1,
        "society_name": "Pearl Society",
        "role": "resident",
        "status": "active",
        "flats": [
          {
            "flat_id": 4,
            "unit_number": "A-402",
            "is_primary": true
          }
        ]
      }
    ]
  }
}
```

### 3.2 Join Society Request

```
POST /api/v1/societies/{society_id}/join-requests
```
**Role:** Authenticated, email verified, not already a member

**Request:**
```json
{
  "flat_unit_number": "A-402",
  "message": "I am the owner of flat A-402"
}
```

**Response (201 Created):**
```json
{
  "success": true,
  "data": {
    "membership_id": 12,
    "society_id": 1,
    "status": "pending"
  }
}
```

### 3.3 List Active Societies

```
GET /api/v1/societies?query=pearl
```
**Role:** Any authenticated user

**Response (200):**
```json
{
  "success": true,
  "data": [
    {
      "id": 1,
      "name": "Pearl Society",
      "slug": "pearl-society",
      "registration_number": "MAH/MUM/HSG/2021/8892"
    }
  ]
}
```

### 3.4 List Active Flats in a Society

```
GET /api/v1/societies/{society_id}/flats
```
**Role:** Any authenticated user

**Response (200):**
```json
{
  "success": true,
  "data": [
    {
      "id": 4,
      "unit_number": "A-402",
      "floor_number": 4,
      "building_name": "Wing A"
    }
  ]
}
```

### 3.5 Admin Membership & Join Request Management

All endpoints below require an **active `admin` membership** in `{society_id}` (verified server-side).

| Method | Path | Description |
|--------|------|-------------|
| `GET` | `/api/v1/admin/societies/{society_id}/join-requests` | List pending join requests with user and flat details |
| `GET` | `/api/v1/admin/societies/{society_id}/memberships?status=active` | List society memberships (optional `status` filter) |
| `POST` | `/api/v1/admin/societies/{society_id}/memberships/{membership_id}/approve` | Approve pending resident join request (`status: active`, `role: resident`) |
| `POST` | `/api/v1/admin/societies/{society_id}/memberships/{membership_id}/reject` | Reject pending join request (`status: rejected`) |
| `POST` | `/api/v1/admin/societies/{society_id}/memberships/{membership_id}/treasurer` | Promote an active verified member to `treasurer` (cannot demote an `admin`) |

---

## 4. Resident Dashboard Endpoints

### 4.1 Resident Dashboard

```
GET /api/v1/resident/dashboard
```
**Role:** `resident` (active membership in session society)

**Response:**
```json
{
  "success": true,
  "data": {
    "society": {
      "id": 1,
      "name": "Pearl Society",
      "upi_id": "pearlsociety@hdfcbank"
    },
    "resident": {
      "id": 42,
      "name": "Rahul Sharma",
      "email": "rahul.sharma@example.com"
    },
    "flat": {
      "id": 4,
      "unit_number": "A-402",
      "building": "Wing A",
      "monthly_maintenance": 3000.00,
      "outstanding_balance": 3000.00
    },
    "invoices": [
      {
        "id": 7,
        "billing_period": "2026-11",
        "description": "November 2026 Maintenance",
        "due_date": "2026-11-25",
        "total_amount": 3000.00,
        "paid_amount": 0.00,
        "balance_amount": 3000.00,
        "status": "unpaid"
      }
    ],
    "recent_submissions": [
      {
        "id": 15,
        "extracted_amount": 3000.00,
        "extracted_utr": "TXN12345678",
        "status": "matched",
        "created_at": "2026-11-18T14:35:00Z"
      }
    ],
    "ledger": [
      {
        "id": 3,
        "payment_date": "2026-11-18",
        "utr": "TXN12345678",
        "amount_credited": 3000.00,
        "verification_method": "auto_matched_admin_approved",
        "posted_at": "2026-11-18T15:00:00Z"
      }
    ]
  }
}
```

### 4.2 Resident Invoices

```
GET /api/v1/resident/invoices?page=1&page_size=20
```
**Role:** `resident`

### 4.3 Resident Submissions

```
GET /api/v1/resident/submissions?page=1&page_size=20
```
**Role:** `resident`

### 4.4 Resident Ledger

```
GET /api/v1/resident/societies/{society_id}/ledger?page=1&page_size=20
```
**Role:** `resident` (own linked flats only)

### 4.5 Resident Society-Wide Transparency Ledger (Opt-In, Redacted)

```
GET /api/v1/resident/societies/{society_id}/society-ledger?page=1&page_size=20
```
**Role:** Active verified member of `{society_id}`, **only when `societies.resident_society_ledger_enabled = TRUE`** (returns `403 SOCIETY_LEDGER_DISABLED` otherwise).

**Response (200 — Redacted Fields Only):**
```json
{
  "success": true,
  "data": {
    "items": [
      {
        "flat_unit": "A-402",
        "payment_date": "2026-11-18",
        "amount_credited": 3000.00,
        "status": "settled",
        "billing_periods": "2026-11"
      }
    ],
    "pagination": { "page": 1, "page_size": 20, "total_items": 1, "total_pages": 1 }
  }
}
```
> [!IMPORTANT]
> Never exposes proof files, full names, emails, phones, UTRs, payer account/VPA, AI raw response, review notes, or audit details.

---

## 5. Payment Submission Endpoints

### 5.1 Upload Payment Proof

```
POST /api/v1/payments/submissions
Content-Type: multipart/form-data
X-Idempotency-Key: client-generated-uuid
```

**Role:** `resident` (active, email verified, assigned to a flat)

**Form fields:**

| Field | Type | Required | Constraints |
|-------|------|----------|-------------|
| `file` | File | Yes | PNG, JPEG, WEBP; max 5 MB |
| `flat_id` | Integer | No | Defaults to primary flat; server validates ownership |
| `hint_text` | String | No | Optional text the resident wants to add |

**Success Response (201):**
```json
{
  "success": true,
  "data": {
    "submission_id": 15,
    "status": "matched",
    "message": "Payment matched with bank record — awaiting admin confirmation.",
    "extraction": {
      "amount": 3000.00,
      "utr": "TXN12345678",
      "transaction_date": "2026-11-18",
      "recipient": "pearlsociety@hdfcbank",
      "payer_name": "Rahul Sharma",
      "confidence": {
        "amount": 0.98,
        "utr": 0.96,
        "date": 0.92,
        "recipient": 0.95
      }
    },
    "reconciliation": {
      "matched": true,
      "decision_case": "EXACT_MATCH",
      "bank_transaction_amount": 3000.00,
      "bank_transaction_date": "2026-11-18"
    }
  }
}
```

**Idempotency:** If the same `X-Idempotency-Key` is sent for the same society, the server returns the existing submission without re-processing.

**Error Responses:**

| Code | Error Code | Scenario |
|------|-----------|----------|
| 400 | `NO_FILE` | No file in request |
| 400 | `INVALID_MIME_TYPE` | Unsupported file format |
| 403 | `NO_FLAT_ASSIGNED` | Resident not assigned to a flat |
| 409 | `DUPLICATE_IMAGE` | Identical file hash already uploaded |
| 409 | `DUPLICATE_UTR` | UTR already in a verified/processing submission |
| 413 | `FILE_TOO_LARGE` | File exceeds 5 MB |

---

### 5.2 Get Submission Status

```
GET /api/v1/payments/submissions/{id}
```
**Role:** `resident` (own submission) or `admin/treasurer` (same society)

**Response:**
```json
{
  "success": true,
  "data": {
    "id": 15,
    "flat_id": 4,
    "flat_unit": "A-402",
    "status": "matched",
    "extracted_amount": 3000.00,
    "extracted_utr": "TXN12345678",
    "extracted_date": "2026-11-18",
    "ai_confidence": { "amount": 0.98, "utr": 0.96, "date": 0.92, "recipient": 0.95 },
    "matched_bank_tx": {
      "id": 1,
      "amount": 3000.00,
      "transaction_date": "2026-11-18",
      "payer_name": "Rahul Sharma"
    },
    "review_notes": null,
    "proof_url": "https://storage.googleapis.com/...?X-Goog-Signature=...",
    "created_at": "2026-11-18T14:35:00Z",
    "updated_at": "2026-11-18T14:35:05Z"
  }
}
```

> `proof_url` is a time-limited signed URL. Residents see their own proofs; admins see any proof in their society.

---

## 6. Admin Endpoints

### 6.1 Admin Dashboard

```
GET /api/v1/admin/dashboard
```
**Role:** `admin` or `treasurer`

**Response:**
```json
{
  "success": true,
  "data": {
    "society": { "id": 1, "name": "Pearl Society", "registration_number": "MAH/MUM/HSG/2021/8892" },
    "metrics": {
      "total_flats": 4,
      "total_billed": 12000.00,
      "total_collected": 3000.00,
      "total_outstanding": 9000.00,
      "pending_decisions": 2,
      "approved_count": 1,
      "reconciliation_rate_percent": 25
    },
    "recent_submissions": [ { "..." : "..." } ],
    "recent_bank_transactions": [ { "..." : "..." } ]
  }
}
```

### 6.2 Admin Review Queue

```
GET /api/v1/admin/submissions?status=matched,pending_review&page=1&page_size=20
```
**Role:** `admin` or `treasurer`

**Query Parameters:**

| Param | Type | Description |
|-------|------|-------------|
| `status` | String (comma-separated) | Filter by status(es) |
| `flat_id` | Integer | Filter by flat |
| `date_from` | Date | Submission date range start |
| `date_to` | Date | Submission date range end |
| `page` | Integer | Page number |
| `page_size` | Integer | Items per page (max 100) |

**Response:** Paginated list of submissions with flat labels, resident names, extraction data, and matched bank transaction details.

### 6.3 Approve Submission

```
POST /api/v1/admin/submissions/{id}/approve
```
**Role:** `admin` or `treasurer`

**Request:**
```json
{
  "bank_transaction_id": 1,
  "notes": "Verified against November bank statement"
}
```
- `bank_transaction_id` is required. If the submission is already `matched`, it defaults to the matched bank tx, but the admin must confirm.

**Success Response (200):**
```json
{
  "success": true,
  "data": {
    "submission_id": 15,
    "status": "approved",
    "decision": {
      "id": 5,
      "decision": "approved",
      "decided_by": "Vikram Mehta",
      "decided_at": "2026-11-18T15:00:00Z"
    },
    "ledger_entry": {
      "id": 3,
      "amount_credited": 3000.00,
      "utr": "TXN12345678",
      "payment_date": "2026-11-18",
      "posted_at": "2026-11-18T15:00:00Z"
    },
    "allocations": [
      { "invoice_id": 7, "billing_period": "2026-11", "amount_allocated": 3000.00, "invoice_status": "paid" }
    ]
  }
}
```

**Error Responses:**

| Code | Error Code | Scenario |
|------|-----------|----------|
| 400 | `INVALID_TRANSITION` | Submission not in approvable state |
| 400 | `MISSING_BANK_TX` | No bank transaction specified |
| 409 | `ALREADY_APPROVED` | Submission already approved (idempotent) |
| 409 | `BANK_TX_CONSUMED` | Bank transaction already used by another entry |
| 409 | `AMOUNT_MISMATCH` | Bank tx amount ≠ extracted amount |
| 422 | `INVALID_BANK_TX` | Bank tx missing positive amount or date |
| 422 | `SOCIETY_MISMATCH` | Bank tx belongs to different society |

### 6.4 Reject Submission

```
POST /api/v1/admin/submissions/{id}/reject
```
**Role:** `admin` or `treasurer`

**Request:**
```json
{
  "reason": "Screenshot appears to be from a different society's payment"
}
```
- `reason` is required for rejection.

**Success Response (200):**
```json
{
  "success": true,
  "data": {
    "submission_id": 15,
    "status": "rejected",
    "decision": {
      "id": 6,
      "decision": "rejected",
      "reason": "Screenshot appears to be from a different society's payment",
      "decided_by": "Vikram Mehta",
      "decided_at": "2026-11-18T15:05:00Z"
    }
  }
}
```

> [!IMPORTANT]
> Rejection **does not** create a ledger entry or modify any invoice balance. It only records the decision and updates the submission status.

---

## 7. Bank Statement Import Endpoints

### 7.1 Import Bank Statement

```
POST /api/v1/admin/bank-statements/import
Content-Type: multipart/form-data
```
**Role:** `admin` or `treasurer`

**Form fields:**

| Field | Type | Required | Constraints |
|-------|------|----------|-------------|
| `file` | File | Yes | CSV or PDF; max 10 MB |

**Success Response (201):**
```json
{
  "success": true,
  "data": {
    "import_id": 8,
    "source_type": "csv",
    "original_filename": "HDFC_Nov2026.csv",
    "total_rows_parsed": 25,
    "transactions_imported": 22,
    "duplicates_skipped": 3,
    "rows_failed": 0,
    "import_status": "completed",
    "warnings": []
  }
}
```

**For PDF imports:**
```json
{
  "success": true,
  "data": {
    "import_id": 9,
    "source_type": "pdf",
    "import_status": "completed_with_warnings",
    "total_rows_parsed": 18,
    "transactions_imported": 15,
    "duplicates_skipped": 1,
    "rows_failed": 2,
    "warnings": [
      "Row 7: UTR could not be parsed from narration",
      "Row 19: Amount field empty; row skipped"
    ]
  }
}
```

**Error Responses:**

| Code | Error Code | Scenario |
|------|-----------|----------|
| 400 | `EMPTY_FILE` | File is empty |
| 400 | `INVALID_FORMAT` | Cannot parse as CSV or PDF |
| 409 | `DUPLICATE_IMPORT` | Same file hash already imported |
| 413 | `FILE_TOO_LARGE` | File exceeds 10 MB |

> **Note on Scanned / Unreadable PDFs:** If a PDF contains no machine-readable text, the backend preserves the private file and `bank_statement_imports` record with `import_status = "completed_with_warnings"`, `unreadable_pdf = true`, `manual_review_required = true`, `transactions_imported = 0`, and warning details so admins can review or retry without fabricating transactions.

### 7.2 List Bank Statement Imports

```
GET /api/v1/admin/societies/{societyId}/bank-statements?page=1&page_size=20
```
**Role:** `admin` or `treasurer`

### 7.3 List Bank Transactions

```
GET /api/v1/admin/societies/{societyId}/bank-transactions?is_consumed=false&page=1&page_size=20
```
**Role:** `admin` or `treasurer`

### 7.4 Retry Bank Statement Reconciliation

```
POST /api/v1/admin/societies/{societyId}/bank-statements/{importId}/retry-reconcile
```
**Role:** `admin` or `treasurer`

### 7.5 Admin Approval Queue & AI Match Proposals

```
GET /api/v1/admin/societies/{societyId}/approval-requests?status=pending&page=1&page_size=20
POST /api/v1/admin/societies/{societyId}/approval-requests/{requestId}/approve
POST /api/v1/admin/societies/{societyId}/approval-requests/{requestId}/reject
GET /api/v1/admin/societies/{societyId}/ai-proposals?validation_status=valid_match&page=1&page_size=20
```
**Role:** `admin` or `treasurer`. Each approval request card links one resident submission, one unconsumed bank transaction, statement provenance (`import_id`, `statement_filename`, `source_page_number`, `source_line_number`, `raw_row_text`), and AI proposal/validation metadata. Approval and rejection act on one individual request at a time.

**Query Parameters:**

| Param | Type | Description |
|-------|------|-------------|
| `is_consumed` | Boolean | Filter consumed/unconsumed |
| `import_id` | Integer | Filter by import batch |
| `date_from` | Date | Transaction date range |
| `date_to` | Date | Transaction date range |
| `utr` | String | Search by UTR (prefix match) |

---

## 8. Notification Endpoints

### 8.1 List Notifications

```
GET /api/v1/notifications?is_read=false&page=1&page_size=20
```
**Role:** Any authenticated user

### 8.2 Mark Notification Read

```
PATCH /api/v1/notifications/{id}/read
```
**Role:** Notification recipient only

### 8.3 Mark All Read

```
POST /api/v1/notifications/read-all
```
**Role:** Any authenticated user

---

## 9. Admin Decision History

### 9.1 List Decisions

```
GET /api/v1/admin/decisions?page=1&page_size=20
```
**Role:** `admin` or `treasurer`

**Query Parameters:**

| Param | Type | Description |
|-------|------|-------------|
| `decision` | String | `approved` or `rejected` |
| `decided_by` | Integer | Filter by admin user ID |
| `date_from` | Date | Decision date range |
| `date_to` | Date | Decision date range |

---

## 10. Society-Wide Ledger Endpoints

### 10.1 Society Ledger

```
GET /api/v1/admin/ledger?flat_id=4&page=1&page_size=50
```
**Role:** `admin` or `treasurer`

Returns all ledger entries for the society, optionally filtered by flat.

### 10.2 Flat-Wise Summary

```
GET /api/v1/admin/flats/summary
```
**Role:** `admin` or `treasurer`

**Response:**
```json
{
  "success": true,
  "data": [
    {
      "flat_id": 1,
      "unit_number": "A-101",
      "building": "Wing A",
      "monthly_maintenance": 3000.00,
      "total_billed": 3000.00,
      "total_paid": 3000.00,
      "outstanding": 0.00,
      "primary_resident": "Amit Verma"
    },
    {
      "flat_id": 4,
      "unit_number": "A-402",
      "building": "Wing A",
      "monthly_maintenance": 3000.00,
      "total_billed": 3000.00,
      "total_paid": 0.00,
      "outstanding": 3000.00,
      "primary_resident": "Rahul Sharma"
    }
  ]
}
```

---

## 11. Health & Readiness Endpoints

```
GET /api/v1/health          # 200 if service is running (no auth)
GET /api/v1/health/ready    # 200 if DB connection is healthy (no auth)
```

**Response:**
```json
{
  "status": "UP",
  "database": "UP",
  "timestamp": "2026-11-18T14:30:00Z"
}
```

---

## 12. Role Matrix

| Endpoint | `resident` | `treasurer` | `admin` |
|----------|-----------|-------------|---------|
| Auth (OTP, signup, refresh, logout) | ✅ Public | ✅ Public | ✅ Public |
| `GET /users/me` | ✅ | ✅ | ✅ |
| `GET /resident/dashboard` | ✅ Own flat | ❌ | ❌ |
| `GET /resident/invoices` | ✅ Own flat | ❌ | ❌ |
| `GET /resident/submissions` | ✅ Own | ❌ | ❌ |
| `GET /resident/ledger` | ✅ Own flat | ❌ | ❌ |
| `POST /payments/submissions` | ✅ Own flat | ❌ | ❌ |
| `GET /payments/submissions/{id}` | ✅ Own | ✅ Society | ✅ Society |
| `GET /admin/dashboard` | ❌ | ✅ | ✅ |
| `GET /admin/submissions` | ❌ | ✅ | ✅ |
| `POST /admin/submissions/{id}/approve` | ❌ | ✅ | ✅ |
| `POST /admin/submissions/{id}/reject` | ❌ | ✅ | ✅ |
| `POST /admin/bank-statements/import` | ❌ | ✅ | ✅ |
| `GET /admin/bank-transactions` | ❌ | ✅ | ✅ |
| `GET /admin/decisions` | ❌ | ✅ | ✅ |
| `GET /admin/ledger` | ❌ | ✅ | ✅ |
| `GET /admin/flats/summary` | ❌ | ✅ | ✅ |
| `GET /notifications` | ✅ Own | ✅ Own | ✅ Own |
| Membership management | ❌ | ❌ | ✅ |

---

## 13. File Upload Limits

| Parameter | Value |
|-----------|-------|
| Payment proof max size | 5 MB |
| Payment proof MIME types | `image/png`, `image/jpeg`, `image/webp`, `application/pdf` |
| Bank statement max size | 10 MB |
| Bank statement MIME types | `text/csv`, `application/pdf` |
| Max uploads per resident per day | 10 (🔴 TBD) |

---

## 14. Idempotency

### Upload Idempotency

The client sends `X-Idempotency-Key: <client-uuid>` with each upload. The server stores this key with the submission record. If the same key is sent again:
- If the original submission exists and is not in `failed` status → return the existing submission (200, not 201).
- If the original submission is `failed` → allow retry with new processing.

### Approval Idempotency

Approving an already-approved submission returns 200 with the existing ledger entry (not 409). The operation is naturally idempotent because the unique constraints on `ledger_entries` prevent duplicate inserts.

---

## 15. Webhook / Notification Trigger Points

| Event | In-App Notification | Email Notification |
|-------|--------------------|--------------------|
| Submission `matched` | → All society `admin`/`treasurer` users | → All society `admin`/`treasurer` users |
| Submission `pending_review` | → All society `admin`/`treasurer` users | → All society `admin`/`treasurer` users |
| Submission `approved` | → Submitting resident | → Submitting resident |
| Submission `rejected` | → Submitting resident | → Submitting resident |
| Bank statement imported | → Importing admin (confirmation) | No |
| New invoice generated | → Resident for that flat | → Resident for that flat |
| Membership approved | → Requesting user | → Requesting user |

> [!NOTE]
> Email notifications should be sent asynchronously (via a queue or `@Async` in Spring). Delivery failures are logged in the `notifications` table but do not block the business operation.
