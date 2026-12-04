# Pearl Society — Payment Rules & Reconciliation Policy

> **Phase 1 — Foundation Review Draft**
> Status: DRAFT — pending team review before implementation.

---

## 1. Fundamental Principle

> [!CAUTION]
> **A payment screenshot is a claim, not proof of payment.** AI extraction output identifies transaction details from an image but **must never by itself credit a user's ledger**. Only an authorized admin decision, backed by a matching uncredited bank transaction from an imported trusted bank statement, can create a ledger entry.

---

## 2. Submission States & Allowed Transitions

### 2.1 State Definitions

| State | Meaning | Ledger Impact | Who Can Act |
|-------|---------|---------------|-------------|
| `received` | File uploaded, processing not started | None | System |
| `processing` | AI extraction and validation in progress | None | System |
| `matched` | Strong bank match found; ready for admin decision | None | Admin can approve/reject |
| `pending_review` | No match, low confidence, or discrepancy; needs admin investigation | None | Admin can approve (with linked bank tx), reject, or hold |
| `approved` | Admin approved; ledger entry created; bank tx consumed | ✅ Ledger entry created | Immutable |
| `rejected` | Admin rejected; recorded with reason | None | Immutable (re-open requires new submission) |
| `duplicate` | Duplicate file hash or UTR detected | None | Immutable |
| `failed` | System error during processing | None | Resident can re-upload |

### 2.2 Transition Diagram

```mermaid
stateDiagram-v2
    [*] --> received

    received --> processing: system starts extraction
    received --> failed: system error

    processing --> matched: strong bank match
    processing --> pending_review: validation/match issues
    processing --> duplicate: duplicate detected
    processing --> failed: extraction error

    pending_review --> matched: admin links bank tx OR<br/>new bank feed imports a match
    pending_review --> rejected: admin rejects
    pending_review --> duplicate: duplicate later detected

    matched --> approved: admin approves<br/>(atomic ledger credit)
    matched --> rejected: admin rejects
    matched --> pending_review: linked bank tx consumed elsewhere

    approved --> [*]
    rejected --> [*]
    duplicate --> [*]
    failed --> [*]
```

### 2.3 Transition Rules

| From | To | Allowed By | Conditions |
|------|----|-----------|------------|
| `received` | `processing` | System | Automatic on upload |
| `processing` | `matched` | System | UTR + amount match, date within tolerance, bank tx unconsumed |
| `processing` | `pending_review` | System | Missing UTR, low confidence, no match, amount/date mismatch |
| `processing` | `duplicate` | System | Hash or UTR duplicate found |
| `processing` | `failed` | System | AI error, storage error, unexpected exception |
| `pending_review` | `matched` | System/Admin | Bank feed import creates a match; or admin manually links |
| `pending_review` | `rejected` | Admin | Admin decision with reason |
| `matched` | `approved` | Admin | Admin confirms; atomic ledger transaction succeeds |
| `matched` | `rejected` | Admin | Admin decision with reason |
| `matched` | `pending_review` | System | Linked bank tx consumed by another approval (race) |

**Disallowed transitions:**
- `approved` → anything (immutable)
- `rejected` → anything (immutable; resident must upload a new submission)
- `duplicate` → anything (immutable)
- `failed` → anything except the resident re-uploading a new submission

---

## 3. UTR Normalization

### 3.1 Normalization Function

```
normalize(utr) → UPPER(TRIM(REPLACE(REPLACE(REPLACE(utr, ' ', ''), '-', ''), '_', '')))
```

**Examples:**

| Raw UTR (from screenshot/bank) | Normalized |
|-------------------------------|------------|
| `TXN12345678` | `TXN12345678` |
| `txn 123-456-78` | `TXN12345678` |
| `432109876543` | `432109876543` |
| `UPI/TXN12345678/CR` | — extracted UTR portion only: `TXN12345678` |
| ` HDFC-REF-99887766 ` | `HDFCREF99887766` |

### 3.2 UTR Formats in India

| Payment Method | UTR Format | Length |
|----------------|-----------|--------|
| UPI | 12-digit numeric or alphanumeric with bank prefix | 12–22 chars |
| NEFT | 16-character alphanumeric (bank prefix + sequence) | 16 chars |
| RTGS | UTR with `RTGS` prefix, alphanumeric | 16–22 chars |
| IMPS | 12-digit numeric | 12 chars |

> [!NOTE]
> AI extraction should attempt to isolate the UTR from surrounding narration text (e.g., extract `TXN12345678` from `UPI/TXN12345678/CR/3000/PEARLSOC`). The backend normalizes whatever string the AI returns.

---

## 4. Exact Matching Rules

### 4.1 Match Criteria

A submission is considered a **strong match** when ALL of the following are true:

| Check | Rule | Required |
|-------|------|----------|
| **UTR** | `normalize(extracted_utr) == bank_transaction.normalized_utr` | ✅ Required |
| **Amount** | `abs(extracted_amount - bank_tx.amount) ≤ 0.01` | ✅ Required |
| **Society** | `bank_tx.society_id == submission.society_id` | ✅ Required |
| **Unconsumed** | `bank_tx.is_consumed == FALSE` | ✅ Required |
| **Date** | `abs(extracted_date - bank_tx.transaction_date) ≤ 5 days` | ⚠️ Warning if violated |

### 4.2 Date Check Behavior

- If dates differ by **≤ 5 days** → match proceeds (date differences are common between UPI confirmation time and bank value date).
- If dates differ by **> 5 days** → status = `pending_review` with reason "Date discrepancy" even if UTR and amount match.
- If extracted_date is **null** → not a match failure; proceed with UTR + amount match, but flag in review notes.

### 4.3 Recipient Check

- **Phase 1:** Document the check; do not enforce automatically.
- **Future:** Compare extracted recipient VPA/name against society's registered UPI ID. Flag mismatch for review.
- Recipient check is advisory, not blocking — many UPI apps display the recipient differently.

> [!WARNING]
> **A UTR + amount match alone does not credit the ledger.** It moves the submission to `matched` state. Only an admin's explicit approval action triggers the atomic ledger credit.

---

## 5. Uncertain/Missing UTR Behavior

| Scenario | System Action |
|----------|--------------|
| UTR is null/empty after extraction | `pending_review` — admin must manually identify and link |
| UTR format invalid (< 6 or > 32 chars) | `pending_review` with validation warning |
| UTR has low AI confidence (< 70%) | `pending_review` with confidence warning |
| UTR not found in any bank transaction | `pending_review` — may resolve when bank feed is imported |
| UTR found but amount doesn't match | `pending_review` with amount mismatch details |

---

## 6. Partial Payments

### 6.1 Definition

A partial payment occurs when the **payment amount < invoice total amount**.

### 6.2 Handling (🔴 Team Decision Pending)

**Recommended approach:**

1. The payment is for a fixed amount (what the resident actually paid).
2. On approval, allocate the payment amount to the oldest unpaid/partially-paid invoice first.
3. Update the invoice: `paid_amount += allocated`, `balance_amount -= allocated`, `status = 'partially_paid'`.
4. The remaining invoice balance stays outstanding.

**Example:**
- Invoice: ₹3,000 (November 2026)
- Payment: ₹2,000
- After approval: Invoice shows `paid_amount = ₹2,000`, `balance_amount = ₹1,000`, `status = 'partially_paid'`

### 6.3 Multiple Partial Payments for One Invoice

Allowed. Each payment creates a separate submission → bank match → admin approval → ledger entry → allocation. The invoice `paid_amount` accumulates. When `balance_amount` reaches ₹0, status becomes `'paid'`.

---

## 7. Overpayments

### 7.1 Definition

An overpayment occurs when the **payment amount > total outstanding balance** across all unpaid invoices.

### 7.2 Handling (🔴 Team Decision Pending)

**Options:**

| Option | Description | Recommendation |
|--------|-------------|----------------|
| A | Reject — do not allow overpayment | Not recommended (legitimate advance payments exist) |
| B | Credit invoices oldest-first; hold remainder as advance | ✅ **Recommended** |
| C | Credit invoices oldest-first; ignore excess | Not recommended (money unaccounted) |

**Recommended approach (Option B):**
1. Allocate oldest-first until all invoices are paid.
2. Remaining amount recorded as an advance/credit in the ledger entry.
3. When the next invoice is generated, the advance is automatically applied.
4. The advance balance is visible to the resident as "Credit Balance."

> [!NOTE]
> This requires either a `credit_balance` column on `flats` or a separate `advance_credits` table. **Team must decide before schema freeze.**

---

## 8. Multiple Invoices

### 8.1 One Payment → Multiple Invoices

If a resident pays ₹6,000 and has two unpaid invoices (₹3,000 each), on approval:
1. Create one ledger entry for ₹6,000.
2. Create two payment allocations: ₹3,000 to Invoice A, ₹3,000 to Invoice B.
3. Both invoices marked `'paid'`.

### 8.2 Allocation Order

**Oldest due date first.** Within the same due date, lowest invoice ID first.

---

## 9. Duplicate Handling

### 9.1 Duplicate Detection Points

| Check | When | Method |
|-------|------|--------|
| **Identical file** | Before processing | SHA-256 hash match in same society |
| **Same UTR in ledger** | After extraction | UTR already in a `ledger_entries` row |
| **Same UTR consumed in bank_transactions** | After extraction | Bank tx with this UTR already `is_consumed = TRUE` |
| **Same UTR in active submission** | After extraction | Another submission with this UTR in `processing` / `matched` / `approved` status |
| **Same file re-imported (bank)** | Bank statement import | File content hash match against `bank_statement_imports` |

### 9.2 Duplicate Responses

- File hash duplicate → `409 Conflict`, status = `duplicate`, "This file was already uploaded"
- UTR in ledger → `409 Conflict`, status = `duplicate`, "UTR already credited"
- UTR in active submission → `409 Conflict`, status = `duplicate`, "UTR already in processing"
- Bank statement re-import → individual duplicate rows skipped; import proceeds with new rows

### 9.3 Important Edge Cases

| Case | Rule |
|------|------|
| Same UTR, different amounts | Not a duplicate — it's a mismatch. Status = `pending_review` |
| Same image cropped differently | Different hash → not detected as duplicate. UTR check catches it |
| Same resident re-uploads after rejection | Allowed (new submission). Same UTR may match if bank tx was not consumed |
| Different residents claim same UTR | Second submission marked `duplicate` if first is already approved. If first is pending, `pending_review` with admin alert |

---

## 10. Admin Approval Rules

### 10.1 Who Can Approve

- Users with `admin` or `treasurer` role in the submission's society.
- The approving user's membership must be `active` and email verified.

### 10.2 Approval Preconditions

ALL must be true for approval to succeed:

1. Submission status is `matched` or `pending_review`
2. A valid `bank_transaction_id` is provided (or already linked)
3. The bank transaction is in the same society
4. The bank transaction is **not consumed** (`is_consumed = FALSE`)
5. The bank transaction amount matches the credited amount
6. No existing ledger entry for this submission or bank transaction

### 10.3 Atomic Approval Operation

The approval executes in a single database transaction:

1. `SELECT ... FOR UPDATE` on submission and bank transaction (row-level locks)
2. Verify all preconditions
3. `INSERT admin_decisions` with actor, decision, timestamp
4. `UPDATE bank_transactions SET is_consumed = TRUE, consumed_at = NOW()`
5. `INSERT ledger_entries` with all references
6. `INSERT payment_allocations` for affected invoices
7. `UPDATE invoices SET paid_amount, balance_amount, status` for each allocated invoice
8. `UPDATE payment_submissions SET status = 'approved'`
9. `INSERT audit_logs`
10. `COMMIT`

If any step fails → full `ROLLBACK`. No partial state.

### 10.4 Concurrency Control

- `SELECT ... FOR UPDATE` on `admin_approval_requests`, `payment_submissions`, `bank_transactions`, and affected `invoices` prevents two admins from approving the same submission or consuming the same bank transaction simultaneously.
- External Gemini HTTP calls (`PaymentExtractor`, `BankPdfAssistiveExtractor`, `GeminiMatchProposer`) execute outside database transactions so network latency never holds `FOR UPDATE` locks or database connections.
- `UNIQUE(submission_id)` and `UNIQUE(bank_transaction_id)` on `ledger_entries`, plus `UNIQUE(society_id, active_bank_tx_id)` on `admin_approval_requests` (`V009`), prevent duplicate approval requests and double-crediting at the database level.
- If a concurrent approval consumes the bank transaction first, the second attempt gets `409 BANK_TX_CONSUMED`.

---

## 11. Admin Rejection Rules

### 11.1 Rejection Requirements

- `reason` field is **required** (non-empty string).
- The admin's identity is recorded in `admin_decisions`.

### 11.2 What Rejection Does

1. `INSERT admin_decisions` with `decision = 'rejected'`, reason, actor
2. `UPDATE payment_submissions SET status = 'rejected'`
3. `INSERT audit_logs`
4. Create notification for the resident

### 11.3 What Rejection Does NOT Do

- ❌ Does not create a ledger entry
- ❌ Does not change any invoice balance
- ❌ Does not consume any bank transaction
- ❌ Does not mark bank transactions in any way

### 11.4 After Rejection

- The submission is immutable (cannot be re-approved).
- The resident can upload a new submission with corrected proof.
- If the same UTR is involved, the new submission will not be blocked as duplicate (the rejected submission doesn't hold the UTR).

---

## 12. Refunds & Reversals (🔴 Team Decision Pending)

### 12.1 Current Position

Phase 1 does **not** implement refunds or reversals. Ledger entries are designed to be immutable.

### 12.2 Future Considerations

| Scenario | Proposed Approach |
|----------|-------------------|
| Bank chargeback / reversal | Admin creates a "reversal" ledger entry (negative amount) linked to the original. Invoice balance is restored. |
| Accidental approval | Admin creates a corrective entry. Original remains in audit trail. |
| Resident requests refund | Out of scope for the system. Manual bank process. |

> [!WARNING]
> **Team must decide:** Should the system support negative ledger entries for reversals? Or should corrections be handled entirely outside the system? This affects schema design (allowing negative `amount_credited`) and UI (showing reversal history).

---

## 13. Bank Statement Import Rules

### 13.1 CSV Import

- Supported column mappings (case-insensitive, flexible naming):
  - UTR: `UTR`, `Reference No`, `Txn ID`, `Transaction ID`, `Ref No`, `Cheque/Ref No`
  - Amount: `Credit`, `Deposit`, `Amount`, `Credit (INR)`, `Txn Amount`
  - Date: `Date`, `Transaction Date`, `Value Date`, `Post Date`
  - Payer: `Payer Name`, `Description`, `Narration`, `Particulars`
- Rows with missing UTR or zero/negative amount are skipped with a warning.
- UTR is normalized before insertion.
- Duplicate UTRs (same society) are skipped; counted in `duplicates_skipped`.
- Date formats supported: `YYYY-MM-DD`, `DD/MM/YYYY`, `DD-MM-YYYY`, `DD MMM YYYY`

### 13.2 PDF Import (Month-End Reconciliation)

| Concern | Approach |
|---------|----------|
| Machine-readable PDF | Deterministic Apache PDFBox text extraction first (`parser_mode = deterministic_pdf`), extracting clearly identified incoming credit lines with `source_line_number`, `source_page_number`, and `raw_row_text` provenance. Lines containing multiple distinct UTRs are never auto-selected and are routed to manual review |
| Ambiguous / unstructured PDF rows | Gemini parser (`BankPdfAssistiveExtractor`, `parser_mode = deterministic_pdf_plus_gemini`) with strict structured JSON, `confidence >= 0.85`, `is_credit = true`, valid UTR/amount/date, and `gemini_model` + `extraction_confidence` recorded; uncertain rows are flagged in `parse_warnings` for manual review |
| Scanned / image-based PDF | Import record and private PDF are preserved with `import_status = 'completed_with_warnings'`, `unreadable_pdf = true`, `manual_review_required = true`, and warning message — never invents bank transactions or creates approval requests |
| Post-import AI-proposed matching | `GeminiMatchProposer` proposes likely `(submission, bank_tx)` pairs in the same society, and `ReconciliationService` strictly validates normalized UTR equality, amount (`±0.01`), date (`<= 5 days`), confidence (`>= 0.70`), duplicates, and unconsumed status. Only validated matches transition to `matched`, create an `admin_approval_requests` row, and notify admins; they **never** credit the ledger without individual admin approval |

> [!NOTE]
> The original file (CSV or PDF) is preserved in object storage via `bank_statement_imports.storage_key` regardless of parsing success.

### 13.3 Import Deduplication

- Same file (by content hash) → reject with `DUPLICATE_IMPORT`
- Same UTR within file → import once, skip subsequent rows
- Same UTR already in `bank_transactions` for this society → skip, count as duplicate

---

## 14. Ledger & Invoice Balance Updates

### 14.1 Invoice Balance Formula

```
balance_amount = total_amount - paid_amount
```
Enforced by `CHECK` constraint. The only operation that modifies `paid_amount` and `balance_amount` is the atomic approval transaction.

### 14.2 Invoice Status Rules

| Condition | Status |
|-----------|--------|
| `balance_amount == total_amount` | `unpaid` |
| `0 < balance_amount < total_amount` | `partially_paid` |
| `balance_amount == 0` | `paid` |
| `due_date < today AND status == 'unpaid'` | `overdue` (set by scheduled job or query-time check) |

### 14.3 Outstanding Balance Calculation

Outstanding balance for a flat = `SUM(balance_amount)` from all `unpaid` / `partially_paid` / `overdue` invoices for that flat. This is computed at query time, not stored as a denormalized column.

---

## 15. Summary of Unresolved Business Choices

| # | Question | Options | Status |
|---|----------|---------|--------|
| 1 | Partial payment allocation order | Oldest-first (recommended) vs. user-selected | 🔴 Pending |
| 2 | Overpayment handling | Hold as advance vs. reject vs. ignore excess | 🔴 Pending |
| 3 | Advance credit balance storage | Column on `flats` vs. separate `advance_credits` table | 🔴 Pending |
| 4 | Maximum submission attempts per day per resident | 10? 20? Unlimited? | 🔴 Pending |
| 5 | Should rejected UTRs be re-submittable? | Yes (recommended) vs. permanent block | 🔴 Pending |
| 6 | Reversal/refund support | Negative ledger entries vs. out-of-system | 🔴 Pending |
| 7 | Auto-match on bank feed import | When a new bank import creates a match for a `pending_review` submission, auto-transition to `matched`? | 🔴 Pending |
| 8 | Bank transaction date tolerance | 5 days (current) vs. configurable per society | 🔴 Pending |
| 9 | PDF bank statement support timeline | Phase 4 vs. MVP scope | 🔴 Pending |
| 10 | Multi-UTR payment formats | Some bank narrations include multiple UTRs (rare); how to handle? | 🔴 Pending |

> [!IMPORTANT]
> These decisions must be resolved and documented before the relevant phase's schema and API are finalized. Mark your team's decisions in this document and communicate changes to all four members.
