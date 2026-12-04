-- Pearl Society V014: support varied statement/receipt formats, candidate row staging with missing fields,
-- and circular resident-proof detection. Forward-only, backward-compatible for MySQL 8.0+ and TiDB.

ALTER TABLE bank_statement_imports MODIFY COLUMN source_type VARCHAR(16) NOT NULL;
ALTER TABLE bank_statement_imports MODIFY COLUMN parser_mode VARCHAR(64) NULL;
ALTER TABLE bank_statement_imports ADD COLUMN document_type VARCHAR(32) NOT NULL DEFAULT 'bank_statement';
ALTER TABLE bank_statement_imports ADD COLUMN circular_proof_warning BOOLEAN NOT NULL DEFAULT FALSE;

ALTER TABLE bank_transactions MODIFY COLUMN parse_source VARCHAR(64) NOT NULL DEFAULT 'deterministic';

ALTER TABLE bank_transactions MODIFY COLUMN normalized_utr VARCHAR(100) NULL;
ALTER TABLE bank_transactions MODIFY COLUMN raw_utr VARCHAR(100) NULL;
ALTER TABLE bank_transactions MODIFY COLUMN amount DECIMAL(12,2) NULL;
ALTER TABLE bank_transactions MODIFY COLUMN transaction_date DATE NULL;

ALTER TABLE bank_transactions ADD COLUMN record_type VARCHAR(32) NOT NULL DEFAULT 'statement_row';
ALTER TABLE bank_transactions ADD COLUMN direction VARCHAR(16) NOT NULL DEFAULT 'credit';
ALTER TABLE bank_transactions ADD COLUMN payment_app VARCHAR(100) NULL;
ALTER TABLE bank_transactions ADD COLUMN extraction_status VARCHAR(32) NOT NULL DEFAULT 'extracted';
ALTER TABLE bank_transactions ADD COLUMN missing_fields_json JSON NULL;
ALTER TABLE bank_transactions ADD COLUMN circular_proof_match BOOLEAN NOT NULL DEFAULT FALSE;
