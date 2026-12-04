<p align="center">
  <img src="public/assets/pearl-society-logo.svg" alt="Pearl Society Logo" width="380"/>
</p>

<h1 align="center">PEARL SOCIETY</h1>

<p align="center">
  <strong>Smart Society. Seamless Payments.</strong><br/>
  <em>An AI-powered, screenshot-first housing society maintenance payment and automated bank reconciliation platform.</em>
</p>

<p align="center">
  <img src="https://img.shields.io/badge/Framework-Next.js%2014%20(App%20Router)-black?style=for-the-badge&logo=next.js" alt="Next.js"/>
  <img src="https://img.shields.io/badge/Language-TypeScript-blue?style=for-the-badge&logo=typescript" alt="TypeScript"/>
  <img src="https://img.shields.io/badge/Backend-Spring%20Boot%203.3%20(Java%2021)-6DB33F?style=for-the-badge&logo=spring" alt="Spring Boot"/>
  <img src="https://img.shields.io/badge/Database-MySQL%208.0%20%2B%20Flyway-4479A1?style=for-the-badge&logo=mysql" alt="MySQL"/>
  <img src="https://img.shields.io/badge/AI%20Vision-Google%20Gemini%201.5-4285F4?style=for-the-badge&logo=google" alt="Gemini Vision"/>
  <img src="https://img.shields.io/badge/Styling-Tailwind%20CSS-38B2AC?style=for-the-badge&logo=tailwind-css" alt="Tailwind"/>
</p>

---

## 1. Project Overview

**Pearl Society** is a next-generation residential society management platform designed to eliminate the manual chaos of housing society maintenance collections. Developed for the **REWIRED Hackathon** under the **MIRROR** theme, Pearl Society turns unstructured UPI payment screenshots into verified, traceable, and automatically updated housing society financial records.

Residents simply upload the UPI payment confirmation screenshot they already have. Pearl Society’s Gemini Vision AI extracts critical transaction details, validates data integrity, eliminates duplicate submissions, and cross-references the transaction against trusted incoming bank statements—automatically crediting the resident's maintenance ledger without human intervention.

---

## 2. Problem Statement

Across Indian housing societies, monthly maintenance collection is overwhelmingly conducted via UPI (Google Pay, PhonePe, Paytm, BHIM, and mobile banking apps). Because societies lack costly enterprise billing portals, residents share payment screenshots directly into society WhatsApp groups or message the treasurer individually.

### Why Existing WhatsApp-Based Payment Workflows Fail:
- **Manual Overhead**: The treasurer must open hundreds of screenshots, decipher blurred numbers, verify UTRs, and update offline Excel sheets or physical registers.
- **Untrusted Claims**: A screenshot showing "Payment Successful" is merely a client-side statement from the payer's app—it is **not proof** that the society bank account actually received the funds.
- **Duplicate Fraud & Collisions**: Accidental re-uploads, shared screenshots between family members, or re-used UTRs frequently cause double-crediting.
- **Partial Payment Nightmare**: Residents paying maintenance in multiple installments (e.g., ₹2,000 now and ₹1,000 later) create compounding reconciliation errors and balance tracking disputes.
- **Zero Real-Time Visibility**: Residents have no instant way to check whether their payment cleared or what their outstanding dues are without repeatedly asking the treasurer.

---

## 3. Our Solution & The MIRROR Theme

### The Hackathon Challenge: MIRROR
> *"They don't write it down. They screenshot it, and they'll keep screenshotting."*

Instead of forcing residents to alter their behavior and manually enter 12-digit UTR numbers, amounts, dates, and bank names into complex forms, **Pearl Society mirrors their natural habit**. 

1. **Screenshot-First Input**: The screenshot is the primary and only required input.
2. **AI Optical Extraction**: Google Gemini Vision reads the payment receipt across any Indian UPI app layout.
3. **Automated Bank Reconciliation**: An intelligent 7-case matching engine verifies the transaction against the society's actual bank inflows.
4. **Instant Ledger Updating**: Only verified transactions debit the invoice and update the maintenance ledger.

---

## 4. Complete Application Workflow

```
[ Resident Pays via UPI ] 
           │
           ▼
[ Resident Uploads Screenshot ]  <── Supported formats: PNG, JPG, WEBP (≤ 5MB)
           │
           ▼
[ Server-Side Security Check ]   <── Authenticates flat & society identity
           │
           ▼
[ Gemini Vision AI Extraction ]  <── Extracts Amount, UTR, ISO Date, Recipient, Confidence
           │
           ▼
[ Field Validation Engine ]      <── Checks: Amount > 0, Valid UTR format, Date range
           │
           ▼
[ Duplicate Detection Engine ]   <── SHA-256 Image Hash + Normalized UTR check
           │
           ▼
[ Bank Reconciliation Engine ]   <── Compares against trusted incoming Bank Account Feed
           │
   ┌───────┴───────┐
   ▼               ▼
[ Exact Match ]  [ Mismatch / Missing ]
   │               │
   ▼               ▼
[ Atomic Ledger ] [ Flagged for Review ]
   │               │
   ▼               ▼
[ Dues $\rightarrow$ ₹0 ]    [ Admin Review Queue ]
```

---

## 5. Main Features

### 🏢 Resident Portal
- **Real-Time Dues Overview**: Instant visibility into monthly maintenance fees, amount paid, and outstanding balance.
- **Screenshot Drag-and-Drop Uploader**: Fast, zero-manual-entry upload with instant thumbnail preview and progress animation.
- **Live Optical Extraction Breakdown**: View extracted amount, UTR, transaction date, recipient, and AI confidence meters.
- **Verified Ledger Receipts**: Immutable receipt history displaying timestamps, UTR references, payment methods, and status chips.
- **One-Click Reviewer Test Scenarios**: Instant mock scenarios for hackathon judges (`Full ₹3,000 Match`, `Partial ₹2,000`, `Duplicate UTR`, `Unmatched UTR`).

### 🛡️ Treasurer / Admin Portal
- **Financial KPI Dashboard**: Real-time aggregation of Total Billed, Verified Collected, Outstanding Dues, and Reconciliation Rate %.
- **Interactive Visual Analytics**:
  - Monthly Collection Bar Chart (Q4 2026 Expected vs Verified Collected).
  - Unit-wise Reconciliation Status Pie Chart (Verified vs Pending Review vs Unmatched).
- **Payment Verification Queue**: Filterable stream (`All`, `Pending Review`, `Verified`) with one-click `Approve` or `Reject` actions.
- **Screenshot Audit Modal**: Full-resolution screenshot preview side-by-side with extracted metadata and audit trail.
- **Bank Feed & Statement Sync**: Real-time feed of trusted bank inflows with integrated CSV statement uploader (HDFC, ICICI, SBI, Axis).
- **Flat-Wise Maintenance Ledger**: Unit-by-unit status breakdown (Flats A-101, A-102, A-201, A-402).

---

## 6. AI Vision Extraction & The Core Verification Rule

> ⚠️ **CRITICAL INTEGRITY PRINCIPLE**:  
> **A screenshot is merely a payment claim—NOT proof of payment.**  
> Gemini Vision can extract transaction claims, but it cannot independently authorize ledger credit. Only trusted bank transaction evidence from the society's account can authorize ledger credit.

### Gemini Vision AI Extraction (`lib/ai/payment-extractor.ts`)
- Utilizes Google Gemini 1.5 with strict Zod JSON schema validation.
- Extracts:
  - `amount`: Numeric value in INR.
  - `utr`: 12-digit UPI reference / alphanumeric transaction ID.
  - `transaction_date`: Normalized to standard ISO `YYYY-MM-DD`.
  - `recipient`: Target society name or UPI VPA (`pearlsociety@hdfcbank`).
  - `confidence`: Per-field confidence scores (Amount, UTR, Date, Recipient).
- Includes resilient offline heuristic OCR fallback for continuous offline evaluation.

### Extraction Validation (`lib/validation/payment-validator.ts`)
- Amount must be numeric, strictly $> 0$, and within threshold bounds ($\le$ ₹500,000).
- UTR format validation (6–32 characters).
- Date validation: not in the future and not older than 90 days.
- Confidence thresholds: extractions $< 70\%$ confidence automatically route to `pending_review`.

### Duplicate Detection (`lib/payments/duplicate-detector.ts`)
- Computes SHA-256 binary hash of the screenshot file to prevent duplicate uploads of the identical image.
- Normalizes UTRs (case-insensitive, whitespace and dash stripped).
- Cross-checks against `payment_submissions`, `bank_transactions` (already credited), and `ledger_entries`.

### 7-Case Bank Reconciliation (`lib/payments/reconciliation-engine.ts`)
1. **Case 1 (Exact Match)**: UTR, amount, and society ID match an uncredited bank transaction $\rightarrow$ **Verified & Credited**.
2. **Case 2 (UTR Not Found)**: Transaction missing from bank feed $\rightarrow$ **Pending Review** (awaiting bank sync).
3. **Case 3 (Amount Mismatch)**: Screenshot claim differs from bank deposit $\rightarrow$ **Pending Review**.
4. **Case 4 (Society Mismatch)**: Transaction belongs to another society $\rightarrow$ **Rejected**.
5. **Case 5 (Already Credited)**: Transaction was already matched $\rightarrow$ **Duplicate**.
6. **Case 6 (Incomplete Details)**: UTR or amount missing $\rightarrow$ **Pending Review**.
7. **Case 7 (Date Inconsistency)**: Value date differs by $> 5$ days $\rightarrow$ **Pending Review**.

### Atomic Ledger Update & Partial Payments (`lib/payments/ledger-service.ts`)
- Updates are strictly atomic: marks bank transaction `is_credited: true`, creates `ledger_entries` row, debits `maintenance_invoices`, and logs to `audit_logs`.
- **Partial Payment Math**: Paying ₹2,000 on a ₹3,000 bill marks invoice `partially_paid` with ₹1,000 balance. A subsequent ₹1,000 payment clears the balance to ₹0 and marks it `paid`.

---

## 7. Technology Stack

| Layer | Technology | Purpose |
| :--- | :--- | :--- |
| **Frontend Framework** | Next.js 14 (App Router) | Server-rendered and client-interactive dashboards |
| **Language** | TypeScript 5 | Strict end-to-end type safety |
| **Styling** | Tailwind CSS + Plus Jakarta Sans | Modern, responsive UI |
| **Charts** | Recharts | Collection trends and reconciliation distribution |
| **Icons** | Lucide React | Clean, consistent UI iconography |
| **AI Vision Engine** | Google Gemini 1.5 (`@google/generative-ai`) | Multilingual UPI screenshot optical extraction |
| **Database** | Supabase PostgreSQL | Relational financial records & Row Level Security |
| **Authentication** | Supabase Auth | Role-based resident and admin access |
| **File Storage** | Supabase Storage (`payment_proofs`) | Private screenshot proofs storage with signed URLs |
| **Validation & Parsing** | Zod + PapaParse | Schema validation & bank CSV statement parsing |
| **Testing** | Vitest | Unit & integration test runner (19 test suites) |

---

## 8. Database Architecture (Supabase Schema)

Connected to Supabase Project: **Pearl Society** (`bpqaxikzgeiltapdevud`).

```mermaid
erDiagram
    societies ||--o{ flats : contains
    societies ||--o{ profiles : registers
    societies ||--o{ society_members : manages
    flats ||--o{ flat_members : includes
    flats ||--o{ maintenance_invoices : bills
    societies ||--o{ bank_transactions : receives
    flats ||--o{ payment_submissions : claims
    payment_submissions ||--o| ledger_entries : verifies
    bank_transactions ||--o| ledger_entries : credits
```

### Table Definitions & Roles:
- **`societies`**: Housing society registration details, bank account number, and official UPI ID.
- **`flats`**: Unit information (Wing, Flat Number, monthly maintenance rate, current outstanding balance).
- **`profiles`**: User profiles linked to `auth.users` with roles (`resident`, `admin`, `treasurer`).
- **`society_members` & `flat_members`**: Multi-member family and role-based permissions mapping.
- **`maintenance_invoices`** *(view: `invoices`)*: Monthly maintenance billing records, due dates, paid amounts, and balances.
- **`bank_transactions`**: Trusted incoming bank records (UTR, amount, date, credited status).
- **`payment_submissions`**: Uploaded screenshot claims with AI-extracted fields, confidence, and status.
- **`ledger_entries`**: Immutable verified payment records linking submissions and bank transactions.
- **`audit_logs`**: System audit trail of all verification decisions and adjustments.
- **`storage.buckets` (`payment_proofs`)**: Private storage bucket with RLS policies restricting access to owners and society admins.

---

## 9. Project Folder Structure

```
├── app/
│   ├── api/
│   │   ├── payments/upload/route.ts            # POST: Screenshot upload & reconciliation
│   │   ├── dashboard/resident/route.ts         # GET: Resident dues, bills & ledger
│   │   ├── dashboard/admin/route.ts            # GET: Society metrics & review queue
│   │   ├── admin/reconcile/route.ts            # POST: Treasurer manual approve/reject
│   │   └── admin/import-bank-statement/route.ts # POST: CSV statement ingestion
│   ├── layout.tsx                              # Root layout with fonts & favicon
│   ├── globals.css                             # Tailwind CSS setup
│   └── page.tsx                                # Full responsive application dashboard
├── components/
│   ├── layout/
│   │   └── Navbar.tsx                          # Header with brand logo & role switcher
│   ├── dashboard/
│   │   └── StatCard.tsx                        # KPI metric card component
│   ├── payments/
│   │   ├── ScreenshotUploader.tsx              # Drag-and-drop uploader with test buttons
│   │   └── ExtractionViewer.tsx                # AI extraction & reconciliation viewer
│   └── modals/
│       └── ScreenshotModal.tsx                 # Full-resolution audit inspection modal
├── lib/
│   ├── ai/
│   │   └── payment-extractor.ts                # Gemini Vision AI extraction service
│   ├── validation/
│   │   └── payment-validator.ts                # Field validation rules & boundaries
│   ├── payments/
│   ├── types/
│   │   └── index.ts                            # TypeScript data models
│   └── api-client.ts                           # Typed Java REST API client (/api/v1/*)
├── backend/
│   ├── pom.xml                                 # Java 21 + Spring Boot 3.3.6 + Flyway + PDFBox + GCS
│   ├── src/main/java/in/pearlsociety/          # REST controllers, auth/OTP, invoices, bank import, reconciliation, ledger
│   ├── src/main/resources/db/migration/        # Flyway V000-V016 MySQL/TiDB migrations
│   └── src/test/java/in/pearlsociety/          # JUnit 5, @WebMvcTest, and MySQL E2E tests
├── public/
│   └── assets/
│       ├── pearl-society-logo.svg              # Official Pearl Society horizontal logo
│       └── pearl-society-icon.svg              # Pearl Society icon / favicon
├── docs/
│   ├── REPOSITORY_STRUCTURE.md                 # Repository layout guide
│   ├── FRONTEND_BACKEND_MAPPING.md             # Frontend-to-Java API mapping table
│   ├── API_CONTRACT.md                         # /api/v1/* REST contract
│   ├── DATABASE_DESIGN.md                      # MySQL schema & constraints
│   ├── PAYMENT_RULES.md                        # Reconciliation & approval rules
│   └── SETUP_AND_OPERATIONS.md                 # Local setup, SMTP, GCS, & Cloud Run operations
├── tests/
│   └── api-client-phase5.test.ts               # Frontend API client unit tests
├── .env.example                                # Environment variable template (placeholders only)
└── README.md                                   # Master project documentation
```

---

## 10. Local Setup & Installation

### Prerequisites
- **Node.js**: v18.17.0 or higher (v20+ recommended)
- **npm**: v9+

### 1. Clone the Repository
```bash
git clone https://github.com/apurvishu/PearlSociety.git
cd PearlSociety
```

### 2. Install Dependencies
```bash
npm install
```

### 3. Environment Configuration
Create a `.env` or `.env.local` file from `.env.example` (never commit real secrets):

```env
# Frontend API Base URL (points to Java Spring Boot backend)
NEXT_PUBLIC_API_URL=http://localhost:8080/api/v1
```

*(See `docs/SETUP_AND_OPERATIONS.md` for full backend MySQL, Google SMTP, GCS, and Gemini configuration.)*

### 4. Run the Development Server
```bash
npm run dev
```

Open **`http://localhost:3000`** in your browser to access the application.

### 5. Run the Automated Test Suite
```bash
npm test
```

### 6. Run Production Build
```bash
npm run build
```

---

## 11. Backend API Routes Reference

| Route | Method | Request Format | Description |
| :--- | :--- | :--- | :--- |
| `/api/payments/upload` | `POST` | `multipart/form-data` | Accepts screenshot file, runs AI extraction, checks duplicates, reconciles with bank, and updates ledger. |
| `/api/dashboard/resident` | `GET` | — | Returns authenticated resident's flat details, dues, monthly bill, and payment receipts. |
| `/api/dashboard/admin` | `GET` | — | Returns society financial metrics, collection progress, bank transaction feed, and review queue. |
| `/api/admin/reconcile` | `POST` | `application/json` | Allows society treasurers to manually approve or reject flagged submissions. |
| `/api/admin/import-bank-statement` | `POST` | `application/json` or `multipart/form-data` | Ingests CSV bank statements into trusted incoming transactions feed. |

---

## 12. Team Contributions

- **Member 1 (UI/UX Developer)**: Frontend visual architecture, responsive dashboards, interactive Recharts visualizations, drag-and-drop screenshot uploader, modal audits, and branded design system.
- **Member 2 (Database Developer)**: Supabase PostgreSQL configuration (Project `bpqaxikzgeiltapdevud`), relational schemas (`societies`, `flats`, `maintenance_invoices`, `bank_transactions`, `ledger_entries`), Row Level Security policies, and `payment_proofs` storage bucket setup.
- **Member 3 (AI & Backend Developer)**: Google Gemini Vision AI extraction, optical confidence scoring, extraction validation engine, SHA-256 and UTR duplicate detection, 7-case bank reconciliation engine, atomic ledger posting, and Next.js server-side API routes.

---

## 13. Current Status & Future Scope

### Current Implementation Status
- ✅ **100% Core Workflow Functional**: Screenshot upload $\rightarrow$ Gemini AI extraction $\rightarrow$ Duplicate check $\rightarrow$ Bank reconciliation $\rightarrow$ Ledger update $\rightarrow$ Real-time dashboard sync.
- ✅ **19 / 19 Tests Passing**: Verified with Vitest.
- ✅ **Dual-Mode Dashboard**: Seamless switching between Resident Portal (Flat A-402) and Treasurer Administration View.
- ✅ **Dual-Database Architecture**: Supports live Supabase cloud connection as well as an offline in-memory store for uninterrupted hackathon demonstrations.
- ✅ **Production Java Backend & Portal Enhancements**: Spring Boot 3.3.6 (`V000`–`V016`), TiDB Cloud + Cloudflare R2 + Brevo OTP, `gemini-3.5-flash-lite` statement/receipt extraction, dark mode, and optional resident password login with mandatory OTP verification.

### Future Scope
- **WhatsApp Bot Integration**: Webhook service allowing residents to upload screenshots directly in WhatsApp and receive an automated verified PDF receipt in reply.
- **Automated Open Banking API**: Direct integration with Account Aggregator / Indian Open Banking APIs for instant bank statement fetching without CSV export.
- **Multi-Society SaaS Tenants**: Support for property management firms managing multiple housing societies under one centralized portal.

---

## 14. Hackathon Project Information

- **Project Name**: PEARL SOCIETY
- **Tagline**: Smart Society. Seamless Payments.
- **Hackathon**: REWIRED Hackathon
- **Theme**: MIRROR (*"They don't write it down. They screenshot it, and they'll keep screenshotting."*)
- **Repository**: [https://github.com/apurvishu/PearlSociety](https://github.com/apurvishu/PearlSociety)
