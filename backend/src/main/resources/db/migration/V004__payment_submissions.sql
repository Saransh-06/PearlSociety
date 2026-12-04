-- Phase 4: resident payment claims and proof metadata.
-- proof objects are private; only object keys are stored in MySQL.

CREATE TABLE payment_submissions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    flat_id BIGINT NOT NULL,
    user_id BIGINT NOT NULL,
    proof_storage_key VARCHAR(500) NOT NULL,
    proof_content_hash CHAR(64) CHARACTER SET ascii COLLATE ascii_bin NOT NULL,
    proof_mime_type ENUM('image/png', 'image/jpeg', 'image/webp', 'application/pdf') NOT NULL,
    proof_size_bytes INT UNSIGNED NOT NULL,
    extracted_amount DECIMAL(12,2) NULL,
    extracted_utr VARCHAR(100) NULL,
    extracted_normalized_utr VARCHAR(100) NULL,
    extracted_date DATE NULL,
    extracted_time TIME NULL,
    extracted_recipient VARCHAR(255) NULL,
    extracted_payer VARCHAR(255) NULL,
    extracted_displayed_status VARCHAR(50) NULL,
    ai_confidence JSON NULL,
    ai_raw_response JSON NULL,
    status ENUM('received', 'processing', 'matched', 'pending_review', 'approved', 'rejected', 'duplicate', 'failed')
        NOT NULL DEFAULT 'received',
    review_notes TEXT NULL,
    matched_bank_tx_id BIGINT NULL,
    idempotency_key VARCHAR(100) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_submission_id_society UNIQUE (id, society_id),
    CONSTRAINT uq_submission_idem UNIQUE (society_id, user_id, idempotency_key),
    CONSTRAINT fk_submission_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_submission_flat_society FOREIGN KEY (flat_id, society_id)
        REFERENCES flats(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_submission_user FOREIGN KEY (user_id) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_submission_bank_tx_society FOREIGN KEY (matched_bank_tx_id, society_id)
        REFERENCES bank_transactions(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT chk_submission_file_size CHECK (proof_size_bytes > 0 AND proof_size_bytes <= 5242880),
    CONSTRAINT chk_submission_amount CHECK (extracted_amount IS NULL OR extracted_amount > 0.00),
    INDEX idx_submission_proof_hash (society_id, proof_content_hash),
    INDEX idx_submission_utr (society_id, extracted_normalized_utr, status),
    INDEX idx_submission_queue (society_id, status, created_at),
    INDEX idx_submission_resident (user_id, society_id, created_at),
    INDEX idx_submission_flat (flat_id, society_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
