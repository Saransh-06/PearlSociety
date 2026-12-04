-- Pearl Society V012: bank statement review/confirmation workflow and payment_app extraction field.
-- Forward-only, backward-compatible migration for MySQL 8.0+ and TiDB.
-- Existing bank_transactions default to is_confirmed = TRUE so prior data remains usable;
-- newly imported statements stage rows as is_confirmed = FALSE until admin confirmation.

ALTER TABLE bank_statement_imports ADD COLUMN confirmed_at DATETIME(6) NULL;
ALTER TABLE bank_statement_imports ADD COLUMN confirmed_by BIGINT NULL;

ALTER TABLE bank_transactions ADD COLUMN is_confirmed BOOLEAN NOT NULL DEFAULT TRUE;

ALTER TABLE payment_submissions ADD COLUMN extracted_payment_app VARCHAR(100) NULL;
