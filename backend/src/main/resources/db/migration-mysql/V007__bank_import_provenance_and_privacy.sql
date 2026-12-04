-- Pearl Society: month-end bank PDF provenance and resident society-wide ledger privacy toggle.
-- MySQL 8.0+ variant (local development & MySQL 8.0 test environments).

ALTER TABLE societies
    ADD COLUMN resident_society_ledger_enabled BOOLEAN NOT NULL DEFAULT FALSE AFTER active;

ALTER TABLE bank_statement_imports
    ADD COLUMN parser_mode ENUM('deterministic_csv', 'deterministic_pdf', 'deterministic_pdf_plus_gemini') NULL AFTER source_type,
    ADD COLUMN gemini_model VARCHAR(100) NULL AFTER parse_warnings;

ALTER TABLE bank_transactions
    ADD COLUMN source_line_number INT UNSIGNED NULL AFTER import_id,
    ADD COLUMN parse_source ENUM('deterministic', 'gemini_assistive') NOT NULL DEFAULT 'deterministic' AFTER source_line_number,
    ADD COLUMN raw_row_text VARCHAR(500) NULL AFTER raw_narration,
    ADD COLUMN gemini_model VARCHAR(100) NULL AFTER parse_source;
