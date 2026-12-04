-- Phase 4: trusted bank statement imports and incoming bank transactions.
-- Rows represent credits from bank evidence; importing a row never credits a resident ledger.

CREATE TABLE bank_statement_imports (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    uploaded_by BIGINT NOT NULL,
    source_type ENUM('csv', 'pdf') NOT NULL,
    original_filename VARCHAR(255) NOT NULL,
    storage_key VARCHAR(500) NOT NULL,
    content_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    total_rows_parsed INT UNSIGNED NOT NULL DEFAULT 0,
    transactions_imported INT UNSIGNED NOT NULL DEFAULT 0,
    duplicates_skipped INT UNSIGNED NOT NULL DEFAULT 0,
    rows_failed INT UNSIGNED NOT NULL DEFAULT 0,
    parse_warnings JSON NULL,
    import_status ENUM('processing', 'completed', 'completed_with_warnings', 'failed') NOT NULL DEFAULT 'processing',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_bank_import_hash UNIQUE (society_id, content_hash),
    CONSTRAINT uq_bank_import_id_society UNIQUE (id, society_id),
    CONSTRAINT fk_bank_import_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bank_import_uploader FOREIGN KEY (uploaded_by) REFERENCES users(id) ON DELETE RESTRICT,
    INDEX idx_bank_import_society_time (society_id, created_at),
    INDEX idx_bank_import_status (society_id, import_status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE bank_transactions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    import_id BIGINT NOT NULL,
    normalized_utr VARCHAR(100) NOT NULL,
    raw_utr VARCHAR(100) NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    transaction_date DATE NOT NULL,
    transaction_time TIME NULL,
    payer_name VARCHAR(255) NULL,
    payer_account_or_vpa VARCHAR(150) NULL,
    raw_narration TEXT NULL,
    is_consumed BOOLEAN NOT NULL DEFAULT FALSE,
    consumed_by_ledger_id BIGINT NULL,
    consumed_at DATETIME(6) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_bank_tx_society_utr UNIQUE (society_id, normalized_utr),
    CONSTRAINT uq_bank_tx_id_society UNIQUE (id, society_id),
    CONSTRAINT fk_bank_tx_import_society FOREIGN KEY (import_id, society_id)
        REFERENCES bank_statement_imports(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_bank_tx_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT chk_bank_tx_amount CHECK (amount > 0.00),
    INDEX idx_bank_tx_match (society_id, normalized_utr, is_consumed, amount),
    INDEX idx_bank_tx_date (society_id, transaction_date, id),
    INDEX idx_bank_tx_import (import_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
