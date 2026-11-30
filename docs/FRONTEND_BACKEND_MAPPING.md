# Pearl Society — Frontend & Backend Integration Mapping

This document maps the Next.js frontend UI components (`app/`, `components/`) through `lib/api-client.ts` to the **Java Spring Boot REST API (`/api/v1/*`)**, **MySQL 8.0 (Flyway `V000`–`V009`)**, and **private GCS / local proof storage**.

| UI Component / Flow | Frontend Action (`lib/api-client.ts`) | Java Backend Endpoint | Backing Tables / Services |
|---|---|---|---|
| **AuthScreen (Resident Signup)** | `residentSignup`, `verifyOtp` | `POST /api/v1/auth/resident/signup`, `POST /api/v1/auth/otp/verify` | `pending_resident_signups`, `email_otps`, `users`, `society_memberships`, `flat_members` |
| **AuthScreen (Resident Login)** | `requestOtp`, `verifyOtp`, `refreshSession`, `logout` | `POST /api/v1/auth/otp/request`, `/otp/verify`, `/refresh`, `/logout` | `email_otps`, `email_otp_limits`, `auth_sessions` |
| **AuthScreen (Admin Login)** | `adminLogin`, `verifyOtp`, `changeAdminPassword` | `POST /api/v1/auth/admin/login`, `/otp/verify`, `/admin/change-password` | `admin_credentials` (Argon2id), `email_otps`, `auth_sessions` |
| **Public Directory (Signup)** | `listPublicSocieties`, `listPublicBuildings`, `listPublicFlats` | `GET /api/v1/public/societies/**` | `societies`, `buildings`, `flats` |
| **OnboardingScreen** | `getMe`, `requestJoinSociety` | `GET /api/v1/users/me`, `POST /api/v1/societies/{id}/join-requests` | `society_memberships`, `flat_members`, `notifications` |
| **Resident Dashboard & Invoices** | `getResidentDashboard`, `getResidentLedger`, `getResidentSocietyLedger` | `GET /api/v1/resident/societies/{id}/dashboard`, `/ledger`, `/society-ledger` | `invoices`, `ledger_entries`, `payment_allocations` |
| **ScreenshotUploader & ExtractionViewer** | `uploadPaymentProof`, `getResidentSubmissions` | `POST /api/v1/resident/societies/{id}/payments/submissions` | `ProofStorage`, `GeminiPaymentExtractor`, `ReconciliationService`, `payment_submissions` |
| **ScreenshotModal (Proof View)** | `fetchSubmissionProofBlob` | `GET /api/v1/societies/{id}/payments/submissions/{subId}/proof` | `ProofStorage` (private GCS or local dev) |
| **Admin Bank Statement Import** | `importBankStatement`, `listBankImports`, `retryImportReconciliation` | `POST /api/v1/admin/societies/{id}/bank-statements/import`, `/retry-reconcile` | `BankStatementParser`, `BankPdfAssistiveExtractor`, `GeminiMatchProposer`, `bank_statement_imports`, `bank_transactions` |
| **Admin Approval Queue** | `listApprovalRequests`, `approveApprovalRequest`, `rejectApprovalRequest` | `GET /api/v1/admin/societies/{id}/approval-requests`, `/approve`, `/reject` | `admin_approval_requests`, `admin_decisions`, `ledger_entries`, `payment_allocations`, `advance_credits`, `invoices`, `audit_logs`, `notifications` |
| **Admin Dashboard & Structure** | `getAdminDashboard`, `listFlatsSummary`, `generateInvoices`, `listAuditLogs` | `GET /api/v1/admin/societies/{id}/dashboard`, `/flats/summary`, `POST /invoices/generate`, `GET /audit-logs` | `invoices`, `flats`, `buildings`, `audit_logs` |
