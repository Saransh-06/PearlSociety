-- Pearl Society: month-end bank PDF provenance and resident society-wide ledger privacy toggle.
-- TiDB Cloud Starter variant using sequential single-column ADD COLUMN IF NOT EXISTS statements
-- so AFTER clauses always reference already-committed columns and partial runs skip safely.

ALTER TABLE societies
    ADD COLUMN IF NOT EXISTS resident_society_ledger_enabled BOOLEAN NOT NULL DEFAULT FALSE AFTER active;

ALTER TABLE bank_statement_imports
    ADD COLUMN IF NOT EXISTS parser_mode ENUM('deterministic_csv', 'deterministic_pdf', 'deterministic_pdf_plus_gemini') NULL AFTER source_type;

ALTER TABLE bank_statement_imports
    ADD COLUMN IF NOT EXISTS gemini_model VARCHAR(100) NULL AFTER parse_warnings;

ALTER TABLE bank_transactions
    ADD COLUMN IF NOT EXISTS source_line_number INT UNSIGNED NULL AFTER import_id;

ALTER TABLE bank_transactions
    ADD COLUMN IF NOT EXISTS parse_source ENUM('deterministic', 'gemini_assistive') NOT NULL DEFAULT 'deterministic' AFTER source_line_number;

ALTER TABLE bank_transactions
    ADD COLUMN IF NOT EXISTS raw_row_text VARCHAR(500) NULL AFTER raw_narration;

ALTER TABLE bank_transactions   
    ADD COLUMN IF NOT EXISTS gemini_model VARCHAR(100) NULL AFTER parse_source;
