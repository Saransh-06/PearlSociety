# PEARL SOCIETY
> **"Smart Society. Seamless Payments."**

AI-powered, screenshot-first housing society maintenance payment and automated reconciliation platform developed for the **REWIRED** hackathon (**MIRROR** theme).

---

## The Problem & The MIRROR Solution

*“They don't write it down. They screenshot it, and they'll keep screenshotting.”*

In Indian housing societies, residents pay monthly maintenance dues via UPI and dump transaction screenshots into WhatsApp groups or directly message society treasurers. Treasurers are overwhelmed manually cross-checking transaction IDs, amounts, Excel sheets, and bank account statements.

**Pearl Society redesigns this entire workflow:**
1. **Screenshot-First Input**: Residents upload what they already have — the UPI payment screenshot.
2. **Gemini Vision AI Extraction**: Multilingual OCR extracts amount, UTR, date, payer, and recipient details.
3. **Strict Validation Engine**: Incomplete or low-confidence screenshots are routed to human review without failing silently.
4. **Duplicate Protection**: Image SHA-256 hashing and case-insensitive UTR normalization prevent double-crediting.
5. **Bank Reconciliation Engine**: Compares claimed payments against trusted incoming bank transaction feeds across 7 decision cases.
6. **Atomic Ledger Engine**: Immediately updates the flat's maintenance ledger and invoice upon successful verification.
7. **Dual Portals**: Real-time Resident Portal and Society Treasurer Admin Dashboard.

---

## 🛠️ Technology Stack

- **Framework**: Next.js 14 (App Router, Server-side API Routes)
- **Language**: TypeScript
- **Styling**: Tailwind CSS
- **AI Vision**: Google Gemini Vision (`@google/generative-ai` 1.5 Flash/Pro) + Heuristic Fallback OCR
- **Database & Auth**: Supabase PostgreSQL with Row Level Security & Storage
- **Testing**: Vitest (19 automated unit & integration test suites)
- **Parsing**: PapaParse (CSV bank statement ingestion) & Zod (Extraction schema validation)

---

## 📁 Architecture & Deliverables

```
├── app/
│   ├── api/
│   │   ├── payments/upload/route.ts      # Phase 1: Multipart screenshot upload & pipeline
│   │   ├── dashboard/resident/route.ts   # Phase 7: Resident flat info, dues, ledger history
│   │   ├── dashboard/admin/route.ts      # Phase 7: Society metrics, pending reviews, bank feed
│   │   ├── admin/reconcile/route.ts      # Phase 7: Treasurer manual review approval/rejection
│   │   └── admin/import-bank-statement/route.ts # Phase 7: CSV bank statement uploader
│   ├── layout.tsx
│   ├── globals.css
│   └── page.tsx                          # Interactive Resident & Admin UI
├── lib/
│   ├── ai/
│   │   └── payment-extractor.ts          # Phase 2: Gemini Vision AI Extraction Service
│   ├── validation/
│   │   └── payment-validator.ts          # Phase 3: Extraction Validation Engine
│   ├── payments/
│   │   ├── duplicate-detector.ts         # Phase 4: SHA-256 & UTR Duplicate Engine
│   │   ├── reconciliation-engine.ts      # Phase 5: 7-Case Bank Reconciliation Engine
│   │   └── ledger-service.ts             # Phase 6: Atomic Ledger Posting & Invoicing
│   ├── db/
│   │   └── index.ts                      # Supabase Client & Resilient In-Memory DB
│   └── types/
│       └── index.ts                      # Strict TypeScript data models
├── supabase/
│   ├── schema.sql                        # PostgreSQL schema, indexes, RLS, atomic RPC
│   └── seed.sql                          # Demo society, flats, invoices, bank records
└── tests/
    ├── reconciliation.test.ts            # Unit tests for AI, Validator, Recon, Ledger
    └── api-routes.test.ts                # End-to-end Next.js API route integration tests
```

---

## 🧪 Automated Test Verification

All 19 unit and integration tests are verified and passing:

```bash
npm test
```

### Test Coverage Highlights:
- **Phase 2 (AI Extraction)**: Multi-app UPI receipt extraction (GPay, PhonePe, Paytm, BHIM) and unreadable field detection.
- **Phase 3 (Validation)**: Amount boundary checks (>0, threshold alerts), UTR format rules, date range constraints.
- **Phase 4 (Duplicates)**: UTR case-insensitive whitespace stripping, screenshot image hash checks.
- **Phase 5 (Bank Reconciliation)**: All 7 decision cases (Exact match, UTR not found, Amount mismatch, Society mismatch, Already credited, Details incomplete, Date drift).
- **Phase 6 (Ledger & Invoices)**: Atomic updates, single partial payments (₹2,000 paid on ₹3,000 bill), and multi-part completion (second payment of ₹1,000 clearing dues to ₹0).
- **Phase 7 (API Routes)**: Full HTTP simulation of upload, duplicate blocking, dashboard metrics, and CSV statement ingestion.

---

## 🚀 Running Locally

1. **Install Dependencies**:
   ```bash
   npm install
   ```

2. **Configure Environment Variables** in `.env`:
   ```env
   # Google Gemini Vision (Optional for live API, offline heuristic fallback included)
   GEMINI_API_KEY=your-gemini-api-key

   # Supabase (Optional for remote PostgreSQL, local mock store included)
   NEXT_PUBLIC_SUPABASE_URL=https://your-project.supabase.co
   NEXT_PUBLIC_SUPABASE_ANON_KEY=your-anon-key
   SUPABASE_SERVICE_ROLE_KEY=your-service-role-key
   ```

3. **Start Development Server**:
   ```bash
   npm run dev
   ```
   Open `http://localhost:3000` in your browser.

4. **Run Production Build**:
   ```bash
   npm run build
   ```
