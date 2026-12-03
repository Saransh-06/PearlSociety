-- Pearl Society V013: track skipped (e.g. debit) statement rows and transaction currency.
-- Forward-only, backward-compatible migration for MySQL 8.0+ and TiDB.

ALTER TABLE bank_statement_imports ADD COLUMN rows_skipped INT NOT NULL DEFAULT 0;
ALTER TABLE bank_transactions ADD COLUMN currency VARCHAR(10) NOT NULL DEFAULT 'INR';
