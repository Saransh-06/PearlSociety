// PEARL SOCIETY — PHASE 5: BANK RECONCILIATION ENGINE
// "Smart Society. Seamless Payments."
// lib/payments/reconciliation-engine.ts

import Papa from 'papaparse';
import type { BankTransaction, ReconciliationResult } from '@/lib/types';
import { mockDb, supabaseAdmin } from '@/lib/db';
import { normalizeUtr } from '@/lib/payments/duplicate-detector';

export interface ReconciliationInput {
  society_id: string;
  extracted_amount: number | null;
  extracted_utr: string | null;
  extracted_date?: string | null;
  extracted_recipient?: string | null;
}

/**
 * Compares extracted screenshot payment data against trusted bank transaction records
 */
export async function reconcileScreenshotWithBank(
  input: ReconciliationInput
): Promise<ReconciliationResult> {
  const { society_id, extracted_amount, extracted_utr, extracted_date } = input;

  // CASE 6: Screenshot details incomplete
  if (!extracted_utr || extracted_amount === null || extracted_amount <= 0) {
    return {
      matched: false,
      status: 'pending_review',
      decision_case: 'CASE_6_DETAILS_INCOMPLETE',
      reason: 'Screenshot details are incomplete. UTR or valid amount could not be determined.',
    };
  }

  const normalizedUtr = normalizeUtr(extracted_utr);

  // Retrieve matching bank transaction
  let bankTx: BankTransaction | null = null;

  if (supabaseAdmin) {
    const { data } = await supabaseAdmin
      .from('bank_transactions')
      .select('*')
      .eq('utr', normalizedUtr)
      .limit(1);

    if (data && data.length > 0) {
      bankTx = data[0] as BankTransaction;
    }
  } else {
    const match = mockDb.bank_transactions.find(
      (bt) => normalizeUtr(bt.utr) === normalizedUtr
    );
    if (match) {
      bankTx = { ...match };
    }
  }

  // CASE 2: UTR not found in bank transactions
  if (!bankTx) {
    return {
      matched: false,
      status: 'pending_review',
      decision_case: 'CASE_2_UTR_NOT_FOUND',
      reason: `UTR ${normalizedUtr} was not found in society bank transaction records. Awaiting bank feed sync.`,
    };
  }

  // CASE 4: Transaction belongs to a different society
  if (bankTx.society_id !== society_id) {
    return {
      matched: false,
      status: 'pending_review',
      decision_case: 'CASE_4_SOCIETY_MISMATCH',
      reason: `Security Alert: Transaction ${normalizedUtr} belongs to a different society account.`,
      bank_transaction: bankTx,
    };
  }

  // CASE 5: Transaction already credited
  if (bankTx.is_credited) {
    return {
      matched: false,
      status: 'duplicate',
      decision_case: 'CASE_5_ALREADY_CREDITED',
      reason: `Bank transaction for UTR ${normalizedUtr} has already been credited to another submission/flat.`,
      bank_transaction: bankTx,
    };
  }

  // CASE 3: UTR exists, but amount does not match exactly (decimal-safe check)
  const amountDiff = Math.abs(Number(bankTx.amount) - Number(extracted_amount));
  if (amountDiff > 0.01) {
    return {
      matched: false,
      status: 'pending_review',
      decision_case: 'CASE_3_AMOUNT_MISMATCH',
      reason: `Amount mismatch: Screenshot shows ₹${extracted_amount}, but bank transaction record shows ₹${bankTx.amount}.`,
      bank_transaction: bankTx,
    };
  }

  // CASE 7: Date inconsistency check (warning flag)
  if (extracted_date && bankTx.transaction_date) {
    const dateDiffDays = Math.abs(
      (new Date(extracted_date).getTime() - new Date(bankTx.transaction_date).getTime()) /
        (1000 * 60 * 60 * 24)
    );
    if (dateDiffDays > 5) {
      return {
        matched: false,
        status: 'pending_review',
        decision_case: 'CASE_7_DATE_INCONSISTENCY',
        reason: `Date discrepancy: Screenshot date (${extracted_date}) differs from bank value date (${bankTx.transaction_date}) by ${Math.round(dateDiffDays)} days.`,
        bank_transaction: bankTx,
      };
    }
  }

  // CASE 1: Exact match! Verified and eligible for ledger posting
  return {
    matched: true,
    status: 'verified',
    decision_case: 'CASE_1_EXACT_MATCH',
    reason: `Bank transaction verified. Exact match on UTR ${normalizedUtr} and amount ₹${bankTx.amount}.`,
    bank_transaction: bankTx,
  };
}

/**
 * Bank Statement CSV Parser & Ingestion Service
 */
export interface BankCsvRow {
  utr: string;
  amount: number;
  date: string;
  time?: string;
  payer_name?: string;
  narration?: string;
}

export function parseBankStatementCsv(csvContent: string): BankCsvRow[] {
  const parsed = Papa.parse<Record<string, string>>(csvContent.trim(), {
    header: true,
    skipEmptyLines: true,
  });

  const records: BankCsvRow[] = [];

  for (const row of parsed.data) {
    // Dynamically match common column names from HDFC, ICICI, SBI, Axis CSV statements
    const utr =
      row['UTR'] ||
      row['Reference No'] ||
      row['Txn ID'] ||
      row['Transaction ID'] ||
      row['Ref No'] ||
      row['Cheque/Ref No'] ||
      '';

    const amountStr =
      row['Credit'] ||
      row['Deposit'] ||
      row['Amount'] ||
      row['Credit (INR)'] ||
      row['Txn Amount'] ||
      '0';

    const date =
      row['Date'] ||
      row['Transaction Date'] ||
      row['Value Date'] ||
      row['Post Date'] ||
      new Date().toISOString().split('T')[0];

    const payer =
      row['Payer Name'] ||
      row['Description'] ||
      row['Narration'] ||
      row['Particulars'] ||
      '';

    const parsedAmount = parseFloat(amountStr.replace(/[^0-9.]/g, ''));

    if (utr && !isNaN(parsedAmount) && parsedAmount > 0) {
      records.push({
        utr: normalizeUtr(utr),
        amount: parsedAmount,
        date: date.includes('/') ? date.split('/').reverse().join('-') : date,
        payer_name: payer.substring(0, 100),
        narration: payer,
      });
    }
  }

  return records;
}
