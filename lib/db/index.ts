// PEARL SOCIETY — DATABASE INTEGRATION LAYER
// "Smart Society. Seamless Payments."
// Supports both live Supabase client and resilient local demo fallback

import { createClient } from '@supabase/supabase-js';
import type {
  Society,
  Flat,
  Profile,
  Invoice,
  BankTransaction,
  PaymentSubmission,
  LedgerEntry,
  AuditLog,
} from '@/lib/types';

const supabaseUrl = process.env.NEXT_PUBLIC_SUPABASE_URL || '';
const supabaseAnonKey = process.env.NEXT_PUBLIC_SUPABASE_ANON_KEY || '';
const supabaseServiceKey = process.env.SUPABASE_SERVICE_ROLE_KEY || '';

const isLiveSupabaseConfigured =
  Boolean(supabaseUrl && supabaseServiceKey) &&
  !supabaseUrl.includes('your-project') &&
  !supabaseServiceKey.includes('your-supabase') &&
  !supabaseServiceKey.includes('ADD_REAL_SERVICE_ROLE_KEY');

// Privileged Server-Side Client
export const supabaseAdmin = isLiveSupabaseConfigured
  ? createClient(supabaseUrl, supabaseServiceKey)
  : null;

// Client-Side / Public Anonymous Client
export const supabaseClient =
  Boolean(supabaseUrl && supabaseAnonKey) &&
  !supabaseUrl.includes('your-project') &&
  !supabaseAnonKey.includes('your-anon')
    ? createClient(supabaseUrl, supabaseAnonKey)
    : null;

// IN-MEMORY DATA STORE FOR DEVELOPMENT, DEMOS & UNIT TESTS
class MockDatabase {
  public societies: Society[] = [
    {
      id: 'a0000000-0000-0000-0000-000000000001',
      name: 'Pearl Society',
      registration_number: 'MAH/MUM/HSG/2021/8892',
      upi_id: 'pearlsociety@hdfcbank',
      bank_name: 'HDFC Bank',
      bank_account_number: '50100421890123',
      bank_ifsc: 'HDFC0000240',
      created_at: '2026-01-01T00:00:00Z',
    },
  ];

  public flats: Flat[] = [
    {
      id: 'b0000000-0000-0000-0000-000000000101',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      wing: 'A',
      flat_number: '101',
      monthly_maintenance: 3000,
      current_outstanding_balance: 0,
      created_at: '2026-01-01T00:00:00Z',
    },
    {
      id: 'b0000000-0000-0000-0000-000000000102',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      wing: 'A',
      flat_number: '102',
      monthly_maintenance: 3000,
      current_outstanding_balance: 3000,
      created_at: '2026-01-01T00:00:00Z',
    },
    {
      id: 'b0000000-0000-0000-0000-000000000402',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      wing: 'A',
      flat_number: '402',
      monthly_maintenance: 3000,
      current_outstanding_balance: 3000,
      created_at: '2026-01-01T00:00:00Z',
    },
  ];

  public profiles: Profile[] = [
    {
      id: 'u0000000-0000-0000-0000-000000000402',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      flat_id: 'b0000000-0000-0000-0000-000000000402',
      full_name: 'Rahul Sharma',
      email: 'rahul.sharma@pearlsociety.in',
      phone: '+91 98201 12345',
      role: 'resident',
      created_at: '2026-01-01T00:00:00Z',
    },
    {
      id: 'u0000000-0000-0000-0000-000000000001',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      full_name: 'Vikram Mehta (Treasurer)',
      email: 'treasurer@pearlsociety.in',
      phone: '+91 98200 99999',
      role: 'admin',
      created_at: '2026-01-01T00:00:00Z',
    },
  ];

  public invoices: Invoice[] = [
    {
      id: 'c0000000-0000-0000-0000-000000000402',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      flat_id: 'b0000000-0000-0000-0000-000000000402',
      month: 'November 2026',
      due_date: '2026-11-25',
      total_amount: 3000,
      paid_amount: 0,
      balance_amount: 3000,
      status: 'unpaid',
      created_at: '2026-11-01T00:00:00Z',
    },
  ];

  public bank_transactions: BankTransaction[] = [
    {
      id: 'd0000000-0000-0000-0000-000000000001',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      utr: 'TXN12345678',
      amount: 3000,
      transaction_date: '2026-11-18',
      transaction_time: '14:30',
      payer_name: 'Rahul Sharma',
      payer_account_or_vpa: 'rahul@okhdfcbank',
      raw_narration: 'UPI/TXN12345678/CR/3000/PEARLSOC',
      is_credited: false,
      source: 'csv_import',
      created_at: '2026-11-18T14:31:00Z',
    },
    {
      id: 'd0000000-0000-0000-0000-000000000002',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      utr: 'TXN87654321',
      amount: 2000,
      transaction_date: '2026-11-18',
      transaction_time: '15:10',
      payer_name: 'Rahul Sharma',
      payer_account_or_vpa: 'rahul@okhdfcbank',
      raw_narration: 'UPI/TXN87654321/CR/2000/PEARLSOC',
      is_credited: false,
      source: 'csv_import',
      created_at: '2026-11-18T15:11:00Z',
    },
    {
      id: 'd0000000-0000-0000-0000-000000000003',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      utr: 'TXN99998888',
      amount: 1000,
      transaction_date: '2026-11-19',
      transaction_time: '09:45',
      payer_name: 'Rahul Sharma',
      payer_account_or_vpa: 'rahul@okhdfcbank',
      raw_narration: 'UPI/TXN99998888/CR/1000/PEARLSOC',
      is_credited: false,
      source: 'csv_import',
      created_at: '2026-11-19T09:46:00Z',
    },
    {
      id: 'd0000000-0000-0000-0000-000000000004',
      society_id: 'a0000000-0000-0000-0000-000000000001',
      utr: 'TXN55554444',
      amount: 3000,
      transaction_date: '2026-11-15',
      transaction_time: '11:00',
      payer_name: 'Amit Verma',
      payer_account_or_vpa: 'amit@okaxis',
      raw_narration: 'UPI/TXN55554444/CR/3000/PEARLSOC',
      is_credited: true,
      credited_at: '2026-11-15T11:05:00Z',
      source: 'csv_import',
      created_at: '2026-11-15T11:01:00Z',
    },
  ];

  public payment_submissions: PaymentSubmission[] = [];
  public ledger_entries: LedgerEntry[] = [];
  public audit_logs: AuditLog[] = [];

  // Reset database to initial state
  public reset() {
    this.payment_submissions = [];
    this.ledger_entries = [];
    this.audit_logs = [];
    this.flats.forEach((f) => {
      if (f.flat_number === '402') f.current_outstanding_balance = 3000;
    });
    this.invoices.forEach((inv) => {
      if (inv.id === 'c0000000-0000-0000-0000-000000000402') {
        inv.paid_amount = 0;
        inv.balance_amount = 3000;
        inv.status = 'unpaid';
      }
    });
    this.bank_transactions.forEach((bt) => {
      if (bt.utr === 'TXN12345678' || bt.utr === 'TXN87654321' || bt.utr === 'TXN99998888') {
        bt.is_credited = false;
        bt.credited_at = undefined;
        bt.credited_submission_id = undefined;
      }
    });
  }
}

export const mockDb = new MockDatabase();
