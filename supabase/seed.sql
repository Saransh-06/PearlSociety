-- PEARL SOCIETY DEMO SEED DATA
-- "Smart Society. Seamless Payments."

-- Insert Pearl Society
INSERT INTO societies (id, name, registration_number, upi_id, bank_name, bank_account_number, bank_ifsc)
VALUES (
    'a0000000-0000-0000-0000-000000000001',
    'Pearl Society',
    'MAH/MUM/HSG/2021/8892',
    'pearlsociety@hdfcbank',
    'HDFC Bank',
    '50100421890123',
    'HDFC0000240'
) ON CONFLICT (id) DO NOTHING;

-- Insert Flats
INSERT INTO flats (id, society_id, wing, flat_number, monthly_maintenance, current_outstanding_balance)
VALUES 
    ('b0000000-0000-0000-0000-000000000101', 'a0000000-0000-0000-0000-000000000001', 'A', '101', 3000.00, 0.00),
    ('b0000000-0000-0000-0000-000000000102', 'a0000000-0000-0000-0000-000000000001', 'A', '102', 3000.00, 3000.00),
    ('b0000000-0000-0000-0000-000000000201', 'a0000000-0000-0000-0000-000000000001', 'A', '201', 3500.00, 3500.00),
    ('b0000000-0000-0000-0000-000000000402', 'a0000000-0000-0000-0000-000000000001', 'A', '402', 3000.00, 3000.00)
ON CONFLICT (id) DO NOTHING;

-- Insert Invoices for current month
INSERT INTO invoices (id, society_id, flat_id, month, due_date, total_amount, paid_amount, balance_amount, status)
VALUES
    ('c0000000-0000-0000-0000-000000000402', 'a0000000-0000-0000-0000-000000000001', 'b0000000-0000-0000-0000-000000000402', 'November 2026', '2026-11-25', 3000.00, 0.00, 3000.00, 'unpaid'),
    ('c0000000-0000-0000-0000-000000000102', 'a0000000-0000-0000-0000-000000000001', 'b0000000-0000-0000-0000-000000000102', 'November 2026', '2026-11-25', 3000.00, 0.00, 3000.00, 'unpaid')
ON CONFLICT (id) DO NOTHING;

-- Insert Bank Transactions (Trusted incoming bank feeds)
INSERT INTO bank_transactions (id, society_id, utr, amount, transaction_date, transaction_time, payer_name, payer_account_or_vpa, raw_narration, is_credited, source)
VALUES
    ('d0000000-0000-0000-0000-000000000001', 'a0000000-0000-0000-0000-000000000001', 'TXN12345678', 3000.00, '2026-11-18', '14:30', 'Rahul Sharma', 'rahul@okhdfcbank', 'UPI/TXN12345678/CR/3000/PEARLSOC', FALSE, 'csv_import'),
    ('d0000000-0000-0000-0000-000000000002', 'a0000000-0000-0000-0000-000000000001', 'TXN87654321', 2000.00, '2026-11-18', '15:10', 'Rahul Sharma', 'rahul@okhdfcbank', 'UPI/TXN87654321/CR/2000/PEARLSOC', FALSE, 'csv_import'),
    ('d0000000-0000-0000-0000-000000000003', 'a0000000-0000-0000-0000-000000000001', 'TXN99998888', 1000.00, '2026-11-19', '09:45', 'Rahul Sharma', 'rahul@okhdfcbank', 'UPI/TXN99998888/CR/1000/PEARLSOC', FALSE, 'csv_import'),
    ('d0000000-0000-0000-0000-000000000004', 'a0000000-0000-0000-0000-000000000001', 'TXN55554444', 3000.00, '2026-11-15', '11:00', 'Amit Verma', 'amit@okaxis', 'UPI/TXN55554444/CR/3000/PEARLSOC', TRUE, 'csv_import')
ON CONFLICT (id) DO NOTHING;
