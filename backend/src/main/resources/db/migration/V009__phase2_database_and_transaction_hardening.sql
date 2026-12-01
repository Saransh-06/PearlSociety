-- Pearl Society Phase 2 Hardening: database-level uniqueness for active bank_transaction
-- approval requests, decision-to-bank-tx integrity, confidence bounds, and composite indexes.
-- Forward-only migration for MySQL 8.0.16+.

ALTER TABLE admin_approval_requests
    ADD COLUMN active_bank_tx_id BIGINT
        GENERATED ALWAYS AS (
            CASE WHEN status IN ('pending', 'approved') THEN bank_transaction_id ELSE NULL END
        ) VIRTUAL AFTER bank_transaction_id;

ALTER TABLE admin_approval_requests
    ADD CONSTRAINT uq_approval_req_active_bank_tx UNIQUE (society_id, active_bank_tx_id);

ALTER TABLE admin_decisions
    ADD CONSTRAINT chk_decision_approved_bank_tx
        CHECK (decision <> 'approved' OR linked_bank_transaction_id IS NOT NULL);

ALTER TABLE bank_transactions
    ADD CONSTRAINT chk_bank_tx_confidence
        CHECK (extraction_confidence IS NULL OR (extraction_confidence >= 0.000 AND extraction_confidence <= 1.000));

ALTER TABLE ai_match_proposals
    ADD CONSTRAINT chk_ai_proposal_confidence
        CHECK (ai_confidence IS NULL OR (ai_confidence >= 0.000 AND ai_confidence <= 1.000)),
    ADD INDEX idx_ai_proposal_pair (society_id, submission_id, bank_transaction_id);

ALTER TABLE invoices
    ADD CONSTRAINT chk_invoice_paid_le_total CHECK (paid_amount <= total_amount);
