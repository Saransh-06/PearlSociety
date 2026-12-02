-- Pearl Society V010: zero-balance invoice normalization, separate bills,
-- manual invoice settlements, and admin payment reminders.
-- Forward-only, backward-compatible migration for MySQL 8.0+ and TiDB.

-- 1. Normalize any existing zero-value, zero-balance invoices so they are not counted as unpaid/overdue.
UPDATE invoices
SET status = 'paid'
WHERE total_amount = 0.00
  AND balance_amount = 0.00
  AND status IN ('unpaid', 'overdue', 'partially_paid');

-- 2. Extend invoices with optional category, title, and bill_batch_id for separate society bills.
ALTER TABLE invoices ADD COLUMN category VARCHAR(50) NOT NULL DEFAULT 'maintenance';
ALTER TABLE invoices ADD COLUMN title VARCHAR(150) NULL;
ALTER TABLE invoices ADD COLUMN bill_batch_id BIGINT NULL;

-- 3. Idempotent separate bill batches.
CREATE TABLE IF NOT EXISTS bill_batches (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    title VARCHAR(150) NOT NULL,
    category VARCHAR(50) NOT NULL,
    description VARCHAR(255) NULL,
    amount DECIMAL(12,2) NOT NULL,
    due_date DATE NOT NULL,
    applicability ENUM('single_flat', 'all_active_flats') NOT NULL,
    target_flat_id BIGINT NULL,
    idempotency_key VARCHAR(100) NOT NULL,
    flats_billed_count INT NOT NULL DEFAULT 0,
    created_by BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_bill_batch_idempotency UNIQUE (society_id, idempotency_key),
    CONSTRAINT fk_bill_batch_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_bill_batch_creator FOREIGN KEY (created_by) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT chk_bill_batch_amount CHECK (amount > 0.00),
    INDEX idx_bill_batch_society_time (society_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 4. Manual invoice settlements (distinct from bank-matched proof approvals).
CREATE TABLE IF NOT EXISTS manual_invoice_settlements (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    invoice_id BIGINT NOT NULL,
    flat_id BIGINT NOT NULL,
    settled_by BIGINT NOT NULL,
    amount DECIMAL(12,2) NOT NULL,
    payment_method VARCHAR(50) NOT NULL,
    reference_number VARCHAR(100) NOT NULL,
    reason VARCHAR(500) NOT NULL,
    idempotency_key VARCHAR(100) NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_manual_settlement_idem UNIQUE (society_id, idempotency_key),
    CONSTRAINT fk_manual_settlement_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_manual_settlement_invoice FOREIGN KEY (invoice_id, society_id)
        REFERENCES invoices(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_manual_settlement_flat FOREIGN KEY (flat_id, society_id)
        REFERENCES flats(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_manual_settlement_actor FOREIGN KEY (settled_by) REFERENCES users(id) ON DELETE RESTRICT,
    CONSTRAINT chk_manual_settlement_amount CHECK (amount > 0.00),
    INDEX idx_manual_settlement_invoice (society_id, invoice_id, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;

-- 5. Auditable admin-sent payment reminders with cooldown tracking.
CREATE TABLE IF NOT EXISTS payment_reminders (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    flat_id BIGINT NOT NULL,
    recipient_user_id BIGINT NULL,
    invoice_ids_json VARCHAR(1000) NOT NULL,
    message VARCHAR(1000) NOT NULL,
    status ENUM('sent', 'failed') NOT NULL,
    error_message VARCHAR(500) NULL,
    sent_by BIGINT NOT NULL,
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT fk_reminder_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_reminder_flat FOREIGN KEY (flat_id, society_id)
        REFERENCES flats(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT fk_reminder_sender FOREIGN KEY (sent_by) REFERENCES users(id) ON DELETE RESTRICT,
    INDEX idx_reminder_cooldown (society_id, flat_id, status, created_at)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
