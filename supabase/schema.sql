-- PEARL SOCIETY DATABASE SCHEMA
-- "Smart Society. Seamless Payments."
-- PostgreSQL / Supabase Schema for Automated Maintenance Payment Reconciliation

-- Enable UUID extension
CREATE EXTENSION IF NOT EXISTS "uuid-ossp";

-- 1. SOCIETIES
CREATE TABLE IF NOT EXISTS societies (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    name VARCHAR(255) NOT NULL,
    registration_number VARCHAR(100),
    upi_id VARCHAR(100) NOT NULL,
    bank_name VARCHAR(100),
    bank_account_number VARCHAR(50),
    bank_ifsc VARCHAR(20),
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- 2. FLATS
CREATE TABLE IF NOT EXISTS flats (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    society_id UUID NOT NULL REFERENCES societies(id) ON DELETE CASCADE,
    wing VARCHAR(10) NOT NULL,
    flat_number VARCHAR(20) NOT NULL,
    monthly_maintenance NUMERIC(12, 2) NOT NULL DEFAULT 3000.00,
    current_outstanding_balance NUMERIC(12, 2) NOT NULL DEFAULT 3000.00,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    CONSTRAINT unique_society_flat UNIQUE (society_id, wing, flat_number)
);

-- 3. PROFILES (Linked to Supabase Auth Users)
CREATE TABLE IF NOT EXISTS profiles (
    id UUID PRIMARY KEY REFERENCES auth.users(id) ON DELETE CASCADE,
    society_id UUID NOT NULL REFERENCES societies(id) ON DELETE CASCADE,
    flat_id UUID REFERENCES flats(id) ON DELETE SET NULL,
    full_name VARCHAR(255) NOT NULL,
    email VARCHAR(255) NOT NULL,
    phone VARCHAR(20),
    role VARCHAR(20) NOT NULL DEFAULT 'resident' CHECK (role IN ('resident', 'admin', 'treasurer')),
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- 4. INVOICES (Monthly Maintenance Dues)
CREATE TABLE IF NOT EXISTS invoices (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    society_id UUID NOT NULL REFERENCES societies(id) ON DELETE CASCADE,
    flat_id UUID NOT NULL REFERENCES flats(id) ON DELETE CASCADE,
    month VARCHAR(50) NOT NULL,
    due_date DATE NOT NULL,
    total_amount NUMERIC(12, 2) NOT NULL,
    paid_amount NUMERIC(12, 2) NOT NULL DEFAULT 0.00,
    balance_amount NUMERIC(12, 2) NOT NULL,
    status VARCHAR(30) NOT NULL DEFAULT 'unpaid' CHECK (status IN ('unpaid', 'partially_paid', 'paid', 'overdue')),
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- 5. BANK TRANSACTIONS (Trusted Incoming Records)
CREATE TABLE IF NOT EXISTS bank_transactions (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    society_id UUID NOT NULL REFERENCES societies(id) ON DELETE CASCADE,
    utr VARCHAR(100) NOT NULL,
    amount NUMERIC(12, 2) NOT NULL,
    transaction_date DATE NOT NULL,
    transaction_time VARCHAR(20),
    payer_name VARCHAR(255),
    payer_account_or_vpa VARCHAR(100),
    raw_narration TEXT,
    is_credited BOOLEAN NOT NULL DEFAULT FALSE,
    credited_at TIMESTAMPTZ,
    credited_submission_id UUID,
    source VARCHAR(50) NOT NULL DEFAULT 'csv_import' CHECK (source IN ('csv_import', 'direct_feed', 'demo')),
    created_at TIMESTAMPTZ DEFAULT NOW(),
    CONSTRAINT unique_society_utr UNIQUE (society_id, utr)
);

-- 6. PAYMENT SUBMISSIONS (Screenshot Claims)
CREATE TABLE IF NOT EXISTS payment_submissions (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    society_id UUID NOT NULL REFERENCES societies(id) ON DELETE CASCADE,
    flat_id UUID NOT NULL REFERENCES flats(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    screenshot_url TEXT NOT NULL,
    screenshot_hash VARCHAR(64),
    extracted_amount NUMERIC(12, 2),
    extracted_utr VARCHAR(100),
    extracted_date DATE,
    extracted_time VARCHAR(20),
    extracted_recipient VARCHAR(255),
    extracted_payer VARCHAR(255),
    displayed_status VARCHAR(50),
    ai_confidence JSONB,
    ai_raw_response JSONB,
    status VARCHAR(50) NOT NULL DEFAULT 'received' CHECK (
        status IN (
            'received',
            'processing',
            'pending_verification',
            'pending_review',
            'verified',
            'duplicate',
            'rejected',
            'failed'
        )
    ),
    review_notes TEXT,
    reconciled_bank_transaction_id UUID REFERENCES bank_transactions(id) ON DELETE SET NULL,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    updated_at TIMESTAMPTZ DEFAULT NOW()
);

-- 7. LEDGER ENTRIES (Verified Financial Records)
CREATE TABLE IF NOT EXISTS ledger_entries (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    society_id UUID NOT NULL REFERENCES societies(id) ON DELETE CASCADE,
    flat_id UUID NOT NULL REFERENCES flats(id) ON DELETE CASCADE,
    submission_id UUID NOT NULL UNIQUE REFERENCES payment_submissions(id) ON DELETE CASCADE,
    bank_transaction_id UUID NOT NULL UNIQUE REFERENCES bank_transactions(id) ON DELETE RESTRICT,
    invoice_id UUID REFERENCES invoices(id) ON DELETE SET NULL,
    amount_paid NUMERIC(12, 2) NOT NULL,
    utr VARCHAR(100) NOT NULL,
    payment_date DATE NOT NULL,
    verification_method VARCHAR(50) NOT NULL DEFAULT 'automatic_gemini_reconciled',
    posted_at TIMESTAMPTZ DEFAULT NOW()
);

-- 8. AUDIT LOGS
CREATE TABLE IF NOT EXISTS audit_logs (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    society_id UUID NOT NULL REFERENCES societies(id) ON DELETE CASCADE,
    action VARCHAR(100) NOT NULL,
    entity_type VARCHAR(50) NOT NULL,
    entity_id UUID NOT NULL,
    actor_id UUID,
    details JSONB,
    created_at TIMESTAMPTZ DEFAULT NOW()
);

-- INDEXES FOR HIGH-PERFORMANCE RECONCILIATION
CREATE INDEX IF NOT EXISTS idx_bank_tx_lookup ON bank_transactions(society_id, utr, is_credited);
CREATE INDEX IF NOT EXISTS idx_payment_submissions_utr ON payment_submissions(society_id, extracted_utr);
CREATE INDEX IF NOT EXISTS idx_payment_submissions_hash ON payment_submissions(screenshot_hash);
CREATE INDEX IF NOT EXISTS idx_invoices_flat_balance ON invoices(flat_id, status);
CREATE INDEX IF NOT EXISTS idx_ledger_entries_flat ON ledger_entries(flat_id);

-- ATOMIC POSTGRESQL FUNCTION FOR VERIFICATION & LEDGER POSTING
CREATE OR REPLACE FUNCTION reconcile_and_credit_payment(
    p_submission_id UUID,
    p_bank_transaction_id UUID,
    p_verifier_id UUID DEFAULT NULL
)
RETURNS JSONB
LANGUAGE plpgsql
AS $$
DECLARE
    v_sub RECORD;
    v_bt RECORD;
    v_inv RECORD;
    v_ledger_id UUID;
    v_allocated_amount NUMERIC(12, 2);
    v_remaining_amount NUMERIC(12, 2);
BEGIN
    -- 1. Lock and fetch payment submission
    SELECT * INTO v_sub FROM payment_submissions WHERE id = p_submission_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN jsonb_build_object('success', false, 'error', 'Payment submission not found');
    END IF;

    IF v_sub.status = 'verified' THEN
        RETURN jsonb_build_object('success', false, 'error', 'Submission already verified');
    END IF;

    -- 2. Lock and fetch bank transaction
    SELECT * INTO v_bt FROM bank_transactions WHERE id = p_bank_transaction_id FOR UPDATE;
    IF NOT FOUND THEN
        RETURN jsonb_build_object('success', false, 'error', 'Bank transaction not found');
    END IF;

    IF v_bt.is_credited THEN
        RETURN jsonb_build_object('success', false, 'error', 'Bank transaction already credited');
    END IF;

    IF v_bt.society_id <> v_sub.society_id THEN
        RETURN jsonb_build_object('success', false, 'error', 'Society mismatch between submission and bank transaction');
    END IF;

    IF v_bt.amount <> v_sub.extracted_amount THEN
        RETURN jsonb_build_object('success', false, 'error', 'Amount mismatch between submission and bank transaction');
    END IF;

    -- 3. Check for open invoice for flat
    SELECT * INTO v_inv FROM invoices 
    WHERE flat_id = v_sub.flat_id AND status IN ('unpaid', 'partially_paid')
    ORDER BY due_date ASC LIMIT 1 FOR UPDATE;

    -- 4. Mark bank transaction as credited
    UPDATE bank_transactions
    SET is_credited = TRUE,
        credited_at = NOW(),
        credited_submission_id = v_sub.id
    WHERE id = v_bt.id;

    -- 5. Insert ledger entry
    INSERT INTO ledger_entries (
        society_id,
        flat_id,
        submission_id,
        bank_transaction_id,
        invoice_id,
        amount_paid,
        utr,
        payment_date,
        verification_method,
        posted_at
    ) VALUES (
        v_sub.society_id,
        v_sub.flat_id,
        v_sub.id,
        v_bt.id,
        v_inv.id,
        v_sub.extracted_amount,
        v_sub.extracted_utr,
        COALESCE(v_sub.extracted_date, v_bt.transaction_date, CURRENT_DATE),
        CASE WHEN p_verifier_id IS NULL THEN 'automatic_gemini_reconciled' ELSE 'admin_manual_verified' END,
        NOW()
    ) RETURNING id INTO v_ledger_id;

    -- 6. Update invoice balance if invoice exists
    IF v_inv.id IS NOT NULL THEN
        v_allocated_amount := LEAST(v_inv.balance_amount, v_sub.extracted_amount);
        v_remaining_amount := v_inv.balance_amount - v_allocated_amount;
        
        UPDATE invoices
        SET paid_amount = paid_amount + v_allocated_amount,
            balance_amount = v_remaining_amount,
            status = CASE WHEN v_remaining_amount <= 0 THEN 'paid' ELSE 'partially_paid' END
        WHERE id = v_inv.id;
    END IF;

    -- 7. Update flat outstanding balance
    UPDATE flats
    SET current_outstanding_balance = GREATEST(0.00, current_outstanding_balance - v_sub.extracted_amount)
    WHERE id = v_sub.flat_id;

    -- 8. Mark payment submission as verified
    UPDATE payment_submissions
    SET status = 'verified',
        reconciled_bank_transaction_id = v_bt.id,
        review_notes = 'Verified against bank transaction UTR ' || v_bt.utr,
        updated_at = NOW()
    WHERE id = v_sub.id;

    -- 9. Insert audit log
    INSERT INTO audit_logs (
        society_id,
        action,
        entity_type,
        entity_id,
        actor_id,
        details
    ) VALUES (
        v_sub.society_id,
        'PAYMENT_RECONCILED_AND_CREDITED',
        'ledger_entry',
        v_ledger_id,
        p_verifier_id,
        jsonb_build_object(
            'submission_id', v_sub.id,
            'bank_transaction_id', v_bt.id,
            'utr', v_sub.extracted_utr,
            'amount', v_sub.extracted_amount,
            'flat_id', v_sub.flat_id
        )
    );

    RETURN jsonb_build_object(
        'success', true,
        'ledger_id', v_ledger_id,
        'status', 'verified',
        'message', 'Payment successfully reconciled and ledger updated'
    );
END;
$$;


-- 9. SOCIETY MEMBERS & FLAT MEMBERS (Multi-role & family support)
CREATE TABLE IF NOT EXISTS society_members (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    society_id UUID NOT NULL REFERENCES societies(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    role VARCHAR(20) NOT NULL DEFAULT 'resident' CHECK (role IN ('resident', 'admin', 'treasurer')),
    created_at TIMESTAMPTZ DEFAULT NOW(),
    CONSTRAINT unique_society_member UNIQUE (society_id, user_id)
);

CREATE TABLE IF NOT EXISTS flat_members (
    id UUID PRIMARY KEY DEFAULT uuid_generate_v4(),
    flat_id UUID NOT NULL REFERENCES flats(id) ON DELETE CASCADE,
    user_id UUID NOT NULL REFERENCES profiles(id) ON DELETE CASCADE,
    is_primary BOOLEAN NOT NULL DEFAULT FALSE,
    created_at TIMESTAMPTZ DEFAULT NOW(),
    CONSTRAINT unique_flat_member UNIQUE (flat_id, user_id)
);

-- Compatibility alias view between maintenance_invoices and invoices
CREATE OR REPLACE VIEW maintenance_invoices AS SELECT * FROM invoices;

-- 10. SUPABASE STORAGE BUCKET: payment_proofs
INSERT INTO storage.buckets (id, name, public, file_size_limit, allowed_mime_types)
VALUES (
    'payment_proofs',
    'payment_proofs',
    FALSE,
    5242880, -- 5 MB limit
    ARRAY['image/png', 'image/jpeg', 'image/jpg', 'image/webp']
) ON CONFLICT (id) DO UPDATE SET
    public = FALSE,
    file_size_limit = 5242880,
    allowed_mime_types = ARRAY['image/png', 'image/jpeg', 'image/jpg', 'image/webp'];

-- Storage RLS Policy: Authenticated users can upload their payment proofs
CREATE POLICY "Residents can upload own payment proofs"
ON storage.objects FOR INSERT
TO authenticated
WITH CHECK (
    bucket_id = 'payment_proofs' AND
    auth.uid()::text = (storage.foldername(name))[2]
);

-- Storage RLS Policy: Residents can read their own proofs
CREATE POLICY "Residents can read own proofs"
ON storage.objects FOR SELECT
TO authenticated
USING (
    bucket_id = 'payment_proofs' AND
    auth.uid()::text = (storage.foldername(name))[2]
);

-- Storage RLS Policy: Admins/Treasurers can view society proofs
CREATE POLICY "Admins can view society proofs"
ON storage.objects FOR SELECT
TO authenticated
USING (
    bucket_id = 'payment_proofs' AND
    EXISTS (
        SELECT 1 FROM profiles
        WHERE profiles.id = auth.uid() AND profiles.role IN ('admin', 'treasurer')
    )
);
