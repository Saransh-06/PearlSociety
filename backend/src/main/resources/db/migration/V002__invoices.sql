-- Pearl Society Phase 3: maintenance invoices.
-- MySQL 8.0.16+ (CHECK constraints enforced).
-- All monetary columns use DECIMAL(12,2); all timestamps are UTC DATETIME(6).

CREATE TABLE invoices (
    id BIGINT NOT NULL AUTO_INCREMENT,
    society_id BIGINT NOT NULL,
    flat_id BIGINT NOT NULL,
    billing_period VARCHAR(20) NOT NULL,
    description VARCHAR(255) NULL,
    due_date DATE NOT NULL,
    total_amount DECIMAL(12,2) NOT NULL,
    paid_amount DECIMAL(12,2) NOT NULL DEFAULT 0.00,
    balance_amount DECIMAL(12,2) NOT NULL,
    status ENUM('unpaid', 'partially_paid', 'paid', 'overdue', 'cancelled') NOT NULL DEFAULT 'unpaid',
    created_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6) ON UPDATE CURRENT_TIMESTAMP(6),
    PRIMARY KEY (id),
    CONSTRAINT uq_invoice_period UNIQUE (society_id, flat_id, billing_period),
    CONSTRAINT uq_invoice_id_society UNIQUE (id, society_id),
    CONSTRAINT fk_invoice_society FOREIGN KEY (society_id) REFERENCES societies(id) ON DELETE RESTRICT,
    CONSTRAINT fk_invoice_flat_society FOREIGN KEY (flat_id, society_id)
        REFERENCES flats(id, society_id) ON DELETE RESTRICT,
    CONSTRAINT chk_invoice_amounts CHECK (total_amount >= 0.00 AND paid_amount >= 0.00 AND balance_amount >= 0.00),
    CONSTRAINT chk_invoice_balance CHECK (balance_amount = total_amount - paid_amount),
    INDEX idx_invoice_flat_status (flat_id, status, due_date),
    INDEX idx_invoice_society_period (society_id, billing_period, status),
    INDEX idx_invoice_due_date (society_id, due_date, status)
) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4 COLLATE=utf8mb4_0900_ai_ci;
