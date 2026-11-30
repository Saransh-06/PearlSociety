# Pearl Society — Repository Structure

> Guide to the active Next.js frontend + Java Spring Boot backend repository layout.

| Path | Purpose | Stack |
|---|---|---|
| `app/`, `components/`, `lib/api-client.ts`, `lib/types/` | Resident & admin/treasurer web UI and typed REST client | Next.js 14, React 18, TypeScript, Tailwind |
| `public/assets/` | Brand SVG logo and icon assets | Static SVG |
| `tests/api-client-phase5.test.ts` | Frontend API client unit tests | Vitest |
| `backend/src/main/java/in/pearlsociety/` | Backend REST API (auth/OTP, society/invoices, bank import, AI-assisted reconciliation, atomic ledger) | Java 21, Spring Boot 3.3.6, JdbcTemplate |
| `backend/src/main/resources/db/migration/` | Forward-only MySQL schema migrations (`V000`–`V009`) | Flyway + MySQL 8.0 |
| `backend/src/test/java/in/pearlsociety/` | Backend unit, `@WebMvcTest`, and `EndToEndMySqlIntegrationTest` suites | JUnit 5, Mockito, Testcontainers |
| `backend/Dockerfile`, `backend/docker-compose.yml` | Container image and local MySQL + API compose setup | Docker |
| `docs/` | Architecture, API contract, DB design, payment rules, audit, and operations docs | Markdown |
