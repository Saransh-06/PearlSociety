-- Pearl Society: Gemini AI processing metadata, AI match proposals, and dedicated admin approval requests.
-- Forward-only migration for MySQL 8.0.16+.

ALTER TABLE payment_submissions
    ADD COLUMN gemini_model VARCHAR(100) NULL AFTER ai_raw_response;

ALTER TABLE payment_submissions
    ADD COLUMN ai_processing_status ENUM('succeeded', 'failed', 'not_configured', 'skipped') NOT NULL DEFAULT 'skipped' AFTER gemini_model;

ALTER TABLE payment_submissions
    ADD COLUMN ai_error_message VARCHAR(500) NULL AFTER ai_processing_status;

ALTER TABLE bank_transactions
    ADD COLUMN source_page_number INT UNSIGNED NULL AFTER source_line_number,
    ADD COLUMN extraction_confidence DECIMAL(4,3) NULL AFTER gemini_model;

CREATE TABLE ai_match_proposals (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    submission_id BIGINT NOT NULL,
    bank_transaction_id BIGINT NOT NULL,
    proposal_source ENUM('gemini', 'deterministic') NOT NULL,
    gemini_model VARCHAR(100) NULL,
    ai_confidence DECIMAL(4,3) NULL,
    ai_rationale VARCHAR(500) NULL,
    validation_status ENUM(
        'valid_match',
        'rejected_utr_mismatch',
        'rejected_amount_mismatch',
        'rejected_date_discrepancy',
        'rejected_duplicate',
        'rejected_bank_tx_consumed',
        'rejected_low_confidence',
        'rejected_cross_society'
    ) NOT NULL,
    validation_reason VARCHAR(500) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_ai_proposal_id_society UNIQUE (id, society_id),
    CONSTRAINT fk_ai_proposal_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_ai_proposal_submission_society FOREIGN KEY (submission_id, society_id)
        REFERENCES payment_submissions(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ai_proposal_bank_tx_society FOREIGN KEY (bank_transaction_id, society_id)
        REFERENCES bank_transactions(id, society_id) ON DELETE RESTRICT,
    INDEX idx_ai_proposal_society_sub (society_id, submission_id, created_at),
    INDEX idx_ai_proposal_validation (society_id, validation_status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE admin_approval_requests (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    submission_id BIGINT NOT NULL,
    bank_transaction_id BIGINT NOT NULL,
    ai_proposal_id BIGINT NULL,
    status ENUM('pending', 'approved', 'rejected', 'superseded') NOT NULL DEFAULT 'pending',
    decided_by BIGINT NULL,
    decided_at DATETIME(6) NULL,
    decision_id BIGINT NULL,
    rejection_reason TEXT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_approval_req_submission UNIQUE (submission_id),
    CONSTRAINT uq_approval_req_pair UNIQUE (society_id, submission_id, bank_transaction_id),
    CONSTRAINT fk_approval_req_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_approval_req_submission_society FOREIGN KEY (submission_id, society_id)
        REFERENCES payment_submissions(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_approval_req_bank_tx_society FOREIGN KEY (bank_transaction_id, society_id)
        REFERENCES bank_transactions(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_approval_req_proposal_society FOREIGN KEY (ai_proposal_id, society_id)
        REFERENCES ai_match_proposals(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_approval_req_actor FOREIGN KEY (decided_by) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_approval_req_decision_society FOREIGN KEY (decision_id, society_id)
        REFERENCES admin_decisions(id, society_id) ON DELETE RESTRICT,
    INDEX idx_approval_req_queue (society_id, status, created_at),
    INDEX idx_approval_req_bank_tx (society_id, bank_transaction_id, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
