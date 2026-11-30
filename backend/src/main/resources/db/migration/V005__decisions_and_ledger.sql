-- Phase 4: immutable admin decisions, verified ledger entries and invoice allocations.
-- Only the backend transaction may create a ledger entry after validating bank evidence and admin role.

CREATE TABLE admin_decisions (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    submission_id BIGINT NOT NULL,
    decided_by BIGINT NOT NULL,
    decision ENUM('approved', 'rejected') NOT NULL,
    reason TEXT NULL,
    linked_bank_transaction_id BIGINT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_admin_decision_id_society UNIQUE (id, society_id),
    CONSTRAINT fk_decision_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_decision_submission_society FOREIGN KEY (submission_id, society_id)
        REFERENCES payment_submissions(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_decision_actor FOREIGN KEY (decided_by) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT fk_decision_bank_tx_society FOREIGN KEY (linked_bank_transaction_id, society_id)
        REFERENCES bank_transactions(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT chk_rejection_reason CHECK (decision <> 'rejected' OR (reason IS NOT NULL AND CHAR_LENGTH(TRIM(reason)) > 0)),
    INDEX idx_decision_society_time (society_id, created_at),
    INDEX idx_decision_submission (submission_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE ledger_entries (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    flat_id BIGINT NOT NULL,
    submission_id BIGINT NOT NULL,
    bank_transaction_id BIGINT NOT NULL,
    decision_id BIGINT NOT NULL,
    amount_credited DECIMAL(12,2) NOT NULL,
    normalized_utr VARCHAR(100) NOT NULL,
    payment_date DATE NOT NULL,
    verification_method ENUM('matched_admin_approved', 'manual_bank_record_admin_approved') NOT NULL,
    posted_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_ledger_submission UNIQUE (submission_id),
    CONSTRAINT uq_ledger_bank_transaction UNIQUE (bank_transaction_id),
    CONSTRAINT uq_ledger_id_society UNIQUE (id, society_id),
    CONSTRAINT fk_ledger_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_ledger_flat_society FOREIGN KEY (flat_id, society_id)
        REFERENCES flats(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ledger_submission_society FOREIGN KEY (submission_id, society_id)
        REFERENCES payment_submissions(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ledger_bank_tx_society FOREIGN KEY (bank_transaction_id, society_id)
        REFERENCES bank_transactions(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_ledger_decision_society FOREIGN KEY (decision_id, society_id)
        REFERENCES admin_decisions(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT chk_ledger_amount CHECK (amount_credited > 0.00),
    INDEX idx_ledger_flat_posted (society_id, flat_id, posted_at),
    INDEX idx_ledger_utr (society_id, normalized_utr)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

ALTER TABLE bank_transactions
    ADD CONSTRAINT fk_bank_tx_consumed_ledger_society FOREIGN KEY (consumed_by_ledger_id, society_id)
        REFERENCES ledger_entries(id, society_id) ON DELETE RESTRICT,
    ADD CONSTRAINT chk_bank_tx_consumption CHECK (
        (is_consumed = FALSE AND consumed_by_ledger_id IS NULL AND consumed_at IS NULL)
        OR (is_consumed = TRUE AND consumed_by_ledger_id IS NOT NULL AND consumed_at IS NOT NULL)
    );

CREATE TABLE payment_allocations (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    ledger_entry_id BIGINT NOT NULL,
    invoice_id BIGINT NOT NULL,
    amount_allocated DECIMAL(12,2) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_allocation_ledger_invoice UNIQUE (ledger_entry_id, invoice_id),
    CONSTRAINT fk_allocation_ledger_society FOREIGN KEY (ledger_entry_id, society_id)
        REFERENCES ledger_entries(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_allocation_invoice_society FOREIGN KEY (invoice_id, society_id)
        REFERENCES invoices(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_allocation_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT chk_allocation_amount CHECK (amount_allocated > 0.00),
    INDEX idx_allocation_invoice (society_id, invoice_id)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

CREATE TABLE advance_credits (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    flat_id BIGINT NOT NULL,
    ledger_entry_id BIGINT NOT NULL,
    original_amount DECIMAL(12,2) NOT NULL,
    remaining_amount DECIMAL(12,2) NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_advance_ledger UNIQUE (ledger_entry_id),
    CONSTRAINT fk_advance_flat_society FOREIGN KEY (flat_id, society_id)
        REFERENCES flats(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_advance_ledger_society FOREIGN KEY (ledger_entry_id, society_id)
        REFERENCES ledger_entries(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_advance_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT chk_advance_amounts CHECK (original_amount > 0 AND remaining_amount >= 0 AND remaining_amount <= original_amount),
    INDEX idx_advance_flat_balance (society_id, flat_id, remaining_amount)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
