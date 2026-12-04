# Pearl Society

[![Frontend](https://img.shields.io/badge/Frontend-Cloudflare%20Pages-F38020?logo=cloudflare&logoColor=white)](https://pearlsociety.pages.dev)
[![Backend](https://img.shields.io/badge/Backend-Render-46E3B7?logo=render&logoColor=white)](https://render.com)
[![Database](https://img.shields.io/badge/Database-TiDB-EE4C3C?logo=mysql&logoColor=white)](https://www.pingcap.com/tidb/)
[![AI](https://img.shields.io/badge/AI-Gemini-8E75B2?logo=googlegemini&logoColor=white)](https://ai.google.dev/)

**A clearer, more accountable way to manage housing society dues and payment records.**

Pearl Society brings residents, administrators, payment claims, bank records, and ledger history into one workflow. AI assists with reading payment documents, transaction matching supports reconciliation, and an authorized admin makes the final settlement decision.

[Open the live app](https://pearlsociety.pages.dev)

## The problem

Housing society payment records are often spread across spreadsheets, chat messages, screenshots, and bank statements. This makes it difficult to confirm payments, resolve discrepancies, and keep the ledger up to date.

Pearl Society gives residents and administrators a shared process with review steps and an audit trail.

## Features

### Resident portal

- View dues and invoices
- Submit payment proof and a UTR or reference
- Track submission and review status
- View verified ledger activity
- Sign in using email OTP or, where enabled, a password

### Admin portal

- Manage society details, flats, members, and invoices
- Review resident payment submissions
- Import bank records for reconciliation
- Review and correct extracted transaction details
- Match resident claims against bank transactions
- Approve or reject submissions with notes
- Review decisions and audit history

### AI-assisted extraction

AI can help extract transaction details from supported payment proofs and bank-import documents. Extracted values are suggestions and may need admin review.

## Payment review flow

```mermaid
flowchart LR
    A[Resident submits payment proof] --> B[Details are extracted for review]
    B --> C[Admin reviews the claim]
    D[Admin imports bank records] --> E[Transactions are reviewed]
    C --> F[Transaction details are matched]
    E --> F
    F --> G{Matching bank transaction?}
    G -- No --> H[Keep pending or investigate]
    G -- Yes --> I[Admin approves settlement]
    I --> J[Ledger is updated and decision recorded]
```

A receipt is a payment claim. Confirm the transaction against the society’s bank records before approving a ledger settlement. Pearl Society does not initiate bank transfers.

## Technology

| Area | Technology |
|---|---|
| Frontend | Next.js, React, TypeScript |
| Backend | Java, Spring Boot |
| Database | TiDB / MySQL-compatible database |
| AI extraction | Google Gemini |
| Frontend hosting | Cloudflare Pages |
| Backend hosting | Render |

## Run locally

You’ll need Node.js, Java, Maven, and access to a compatible database. Follow the setup instructions and configuration examples included in the repository. Keep credentials and API keys private; do not commit them.

## Verification

Run the checks configured in the project before submitting changes:

```bash
# Backend
cd backend
./mvnw clean test package

# Frontend
npx tsc --noEmit
npm test
npm run build
```

Some database integration tests may require a test database.

## Deployment

The frontend and backend are deployed separately. Check both hosting dashboards when validating a release. Database migrations and backend changes may need to be deployed before the corresponding frontend features are available.

Test fixtures should remain disabled in production.

## Security principles

- Restrict administrative actions to authorized accounts.
- Treat AI-extracted values as suggestions that require review.
- Confirm bank evidence before settling a payment.
- Use test data for demos and avoid exposing residents’ personal or financial information.

## Future improvements

- Dedicated mobile app
- Broader bank statement support
- Improved import diagnostics and reconciliation tools
- Resident reminders and payment history enhancements
- More accessibility and browser-based testing

## Contributing

1. Fork the repository and create a focused branch.
2. Make your changes and update relevant tests.
3. Run the checks for the area you changed.
4. Open a pull request with a summary and screenshots for UI changes.

---

**Pearl Society** — clearer dues, reviewed payments, and more trustworthy records.
