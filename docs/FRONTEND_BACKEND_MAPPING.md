# PEARL SOCIETY — FRONTEND & BACKEND INTEGRATION MAPPING
> **"Smart Society. Seamless Payments."**  
> *REWIRED Hackathon — MIRROR Theme*

This document provides the complete mapping between the user-facing frontend components/dashboards and the underlying backend APIs and reconciliation engines in **Pearl Society**.

---

## 🗺️ Integration Mapping Table

| Page / View | Frontend Feature | Backend Route / Engine | Backend Response Fields Used | Integration Status |
| :--- | :--- | :--- | :--- | :--- |
| **Resident Dashboard** | Outstanding Balance & Monthly Dues Banner | `GET /api/dashboard/resident` | `data.flat.outstanding_balance`, `data.invoices[0].status`, `data.flat.monthly_maintenance` | ✅ **Fully Connected** |
| **Resident Dashboard** | Flat & Member Profile Identity | `GET /api/dashboard/resident` | `data.resident.name`, `data.resident.email`, `data.flat.wing`, `data.flat.flat_number`, `data.society.name` | ✅ **Fully Connected** |
| **Resident Dashboard** | Active Maintenance Bill & Due Date | `GET /api/dashboard/resident` | `data.invoices[*].month`, `total_amount`, `paid_amount`, `balance_amount`, `due_date` | ✅ **Fully Connected** |
| **Screenshot Uploader** | Drag-and-Drop / File Picker (PNG, JPG, WEBP $\le$ 5MB) | `POST /api/payments/upload` | Form validation: checks file size and allowed MIME types | ✅ **Fully Connected** |
| **Screenshot Uploader** | AI Extraction Live Progress Animation | `POST /api/payments/upload` | Multipart upload stream + Gemini Vision processing state | ✅ **Fully Connected** |
| **Screenshot Uploader** | 1-Click Evaluation Scenarios (Full, Partial, Duplicate, Unmatched) | `POST /api/payments/upload` | `hint_text` + synthetic screenshot buffer payload | ✅ **Fully Connected** |
| **Extraction Viewer** | Extracted Payment Claims (Amount, UTR, Date, Recipient) | `lib/ai/payment-extractor.ts` via `POST /api/payments/upload` | `extraction.amount`, `extraction.utr`, `extraction.transaction_date`, `extraction.recipient` | ✅ **Fully Connected** |
| **Extraction Viewer** | AI Optical Confidence Breakdown | `lib/ai/payment-extractor.ts` via `POST /api/payments/upload` | `extraction.confidence.amount`, `utr`, `date`, `recipient` | ✅ **Fully Connected** |
| **Extraction Viewer** | Bank Reconciliation Verdict & Decision Case | `lib/payments/reconciliation-engine.ts` via `POST /api/payments/upload` | `reconciliation.decision_case`, `reconciliation.matched`, `reconciliation.reason` | ✅ **Fully Connected** |
| **Extraction Viewer** | Atomic Ledger Posting Confirmation & Remaining Balance | `lib/payments/ledger-service.ts` via `POST /api/payments/upload` | `ledger.success`, `ledger.remaining_balance`, `ledger.message` | ✅ **Fully Connected** |
| **Payment History** | Verified Ledger Receipts Table | `GET /api/dashboard/resident` | `data.ledger[*].payment_date`, `utr`, `amount_paid`, `verification_method`, `posted_at` | ✅ **Fully Connected** |
| **Admin Dashboard** | Financial KPI Metric Cards (Billed, Collected, Outstanding, Reviews) | `GET /api/dashboard/admin` | `data.metrics.totalBilled`, `totalCollected`, `totalOutstanding`, `pendingReviewsCount`, `reconciliationRate` | ✅ **Fully Connected** |
| **Admin Dashboard** | Monthly Collection Bar Chart (Q4 2026 Comparison) | `GET /api/dashboard/admin` | Historical records + `data.metrics.totalBilled` vs `data.metrics.totalCollected` | ✅ **Fully Connected** |
| **Admin Dashboard** | Unit Reconciliation Status Pie Chart | `GET /api/dashboard/admin` | `data.metrics.verifiedCount`, `data.metrics.pendingReviewsCount`, `data.metrics.totalFlats` | ✅ **Fully Connected** |
| **Verification Queue** | Incoming Submissions Stream & Status Badges | `GET /api/dashboard/admin` | `data.submissions[*].id`, `flat_label`, `resident_name`, `extracted_utr`, `extracted_amount`, `status`, `review_notes` | ✅ **Fully Connected** |
| **Verification Queue** | Screenshot & Audit Modal Inspection | Built-in Client Modal | `submission.screenshot_url`, `extracted_amount`, `extracted_utr`, `created_at` | ✅ **Fully Connected** |
| **Verification Queue** | One-Click Approve Action | `POST /api/admin/reconcile` | Payload: `{ submission_id, action: 'approve' }` $\rightarrow$ Triggers atomic ledger posting | ✅ **Fully Connected** |
| **Verification Queue** | One-Click Reject Action | `POST /api/admin/reconcile` | Payload: `{ submission_id, action: 'reject' }` $\rightarrow$ Updates submission to `rejected` | ✅ **Fully Connected** |
| **Bank Feed & Feeds** | Trusted Inflow Transactions Feed Table | `GET /api/dashboard/admin` | `data.bankTransactions[*].transaction_date`, `utr`, `amount`, `payer_name`, `is_credited` | ✅ **Fully Connected** |
| **Bank Feed & Feeds** | CSV Bank Statement Uploader & Feed Sync | `POST /api/admin/import-bank-statement` | Payload: `{ csv: string }` $\rightarrow$ Returns `imported_count`, `duplicate_count` | ✅ **Fully Connected** |
| **Flat-Wise Ledgers** | Unit Maintenance Dues & Outstanding Breakdown | `GET /api/dashboard/admin` | Society units breakdown (Flats A-101, A-102, A-201, A-402) with balances | ✅ **Fully Connected** |

---

## 🔒 Security & Data Integrity Notes

1. **No Client Trust for Flat/Society**: All financial updates authenticate the resident and flat via secure backend database records. The client cannot forge `flat_id` or `society_id`.
2. **Double-Crediting Prevention**: Both image binary SHA-256 hashing and case-insensitive UTR normalization prevent double payments.
3. **Partial Payment Safe Math**: Multi-part payments cleanly debit remaining invoice balances without integer rounding errors.
4. **Offline Resilience**: Both remote Supabase PostgreSQL and local in-memory transactional mock databases are supported, ensuring zero downtime during hackathon presentations.
