// PEARL SOCIETY — PHASE 6: AUTOMATIC PAYMENT LEDGER UPDATE ENGINE
// "Smart Society. Seamless Payments."
// lib/payments/ledger-service.ts

import crypto from 'crypto';
import type { LedgerPostingResult } from '@/lib/types';
import { mockDb, supabaseAdmin } from '@/lib/db';
import { normalizeUtr } from '@/lib/payments/duplicate-detector';

export interface PostPaymentParams {
  submission_id: string;
  bank_transaction_id: string;
  actor_id?: string;
  verification_method?: 'automatic_gemini_reconciled' | 'admin_manual_verified';
}

/**
 * Atomically records verified payment in society ledger, marks bank transaction as credited,
 * updates invoice balance, reduces flat maintenance dues, and writes an audit log.
 */
export async function postPaymentToLedger(
  params: PostPaymentParams
): Promise<LedgerPostingResult> {
  const {
    submission_id,
    bank_transaction_id,
    actor_id,
    verification_method = 'automatic_gemini_reconciled',
  } = params;

  // If live Supabase is configured, use the atomic PostgreSQL RPC function
  if (supabaseAdmin) {
    const { data, error } = await supabaseAdmin.rpc('reconcile_and_credit_payment', {
      p_submission_id: submission_id,
      p_bank_transaction_id: bank_transaction_id,
      p_verifier_id: actor_id || null,
    });

    if (error) {
      return {
        success: false,
        status: 'failed',
        message: error.message,
        error: error.message,
      };
    }

    return {
      success: data.success,
      ledger_id: data.ledger_id,
      status: data.status,
      message: data.message,
    };
  }

  // ATOMIC IN-MEMORY TRANSACTION IMPLEMENTATION (For Local Dev / Tests / Standalone Evaluation)
  // 1. Validate submission
  const submission = mockDb.payment_submissions.find((s) => s.id === submission_id);
  if (!submission) {
    return {
      success: false,
      status: 'failed',
      message: 'Payment submission record not found.',
      error: 'SUBMISSION_NOT_FOUND',
    };
  }

  if (submission.status === 'verified') {
    return {
      success: false,
      status: 'verified',
      message: 'Payment submission is already verified and credited.',
      error: 'ALREADY_VERIFIED',
    };
  }

  // 2. Validate bank transaction
  const bankTx = mockDb.bank_transactions.find((bt) => bt.id === bank_transaction_id);
  if (!bankTx) {
    return {
      success: false,
      status: 'failed',
      message: 'Bank transaction record not found.',
      error: 'BANK_TX_NOT_FOUND',
    };
  }

  if (bankTx.is_credited) {
    return {
      success: false,
      status: 'duplicate',
      message: 'Bank transaction is already credited to another submission.',
      error: 'BANK_TX_ALREADY_CREDITED',
    };
  }

  if (bankTx.society_id !== submission.society_id) {
    return {
      success: false,
      status: 'failed',
      message: 'Society mismatch between bank transaction and submission.',
      error: 'SOCIETY_MISMATCH',
    };
  }

  // 3. Amount integrity check
  const paymentAmount = submission.extracted_amount || 0;
  if (Math.abs(Number(bankTx.amount) - Number(paymentAmount)) > 0.01) {
    return {
      success: false,
      status: 'pending_review',
      message: `Amount mismatch: Submission ₹${paymentAmount} vs Bank ₹${bankTx.amount}`,
      error: 'AMOUNT_MISMATCH',
    };
  }

  // 4. Check for double ledger entry posting
  const existingLedger = mockDb.ledger_entries.find(
    (le) => le.submission_id === submission.id || le.bank_transaction_id === bankTx.id
  );
  if (existingLedger) {
    return {
      success: false,
      status: 'duplicate',
      message: 'A ledger entry has already been created for this transaction.',
      error: 'LEDGER_ENTRY_EXISTS',
    };
  }

  // 5. Fetch associated open invoice for flat
  const invoice = mockDb.invoices.find(
    (inv) => inv.flat_id === submission.flat_id && ['unpaid', 'partially_paid'].includes(inv.status)
  );

  // 6. Calculate Partial Payment & Allocations
  let remainingInvoiceBalance = 0;
  if (invoice) {
    const allocated = Math.min(invoice.balance_amount, paymentAmount);
    invoice.paid_amount += allocated;
    invoice.balance_amount = Math.max(0, invoice.balance_amount - allocated);
    invoice.status = invoice.balance_amount <= 0 ? 'paid' : 'partially_paid';
    remainingInvoiceBalance = invoice.balance_amount;
  }

  // 7. Update flat outstanding balance
  const flat = mockDb.flats.find((f) => f.id === submission.flat_id);
  if (flat) {
    flat.current_outstanding_balance = Math.max(0, flat.current_outstanding_balance - paymentAmount);
  }

  // 8. Mark bank transaction as credited
  bankTx.is_credited = true;
  bankTx.credited_at = new Date().toISOString();
  bankTx.credited_submission_id = submission.id;

  // 9. Generate and insert ledger entry
  const ledgerId = crypto.randomUUID();
  const ledgerEntry = {
    id: ledgerId,
    society_id: submission.society_id,
    flat_id: submission.flat_id,
    submission_id: submission.id,
    bank_transaction_id: bankTx.id,
    invoice_id: invoice?.id,
    amount_paid: paymentAmount,
    utr: normalizeUtr(submission.extracted_utr || bankTx.utr),
    payment_date: submission.extracted_date || bankTx.transaction_date,
    verification_method,
    posted_at: new Date().toISOString(),
  };
  mockDb.ledger_entries.push(ledgerEntry);

  // 10. Update submission status to verified
  submission.status = 'verified';
  submission.reconciled_bank_transaction_id = bankTx.id;
  submission.review_notes = `Reconciled & ledger updated. UTR: ${ledgerEntry.utr}, Amount: ₹${paymentAmount}`;
  submission.updated_at = new Date().toISOString();

  // 11. Write audit log
  mockDb.audit_logs.push({
    id: crypto.randomUUID(),
    society_id: submission.society_id,
    action: 'PAYMENT_RECONCILED_AND_CREDITED',
    entity_type: 'ledger_entry',
    entity_id: ledgerId,
    actor_id: actor_id || submission.user_id,
    details: {
      submission_id: submission.id,
      bank_transaction_id: bankTx.id,
      utr: ledgerEntry.utr,
      amount: paymentAmount,
      flat_id: submission.flat_id,
      remaining_invoice_balance: remainingInvoiceBalance,
    },
    created_at: new Date().toISOString(),
  });

  return {
    success: true,
    ledger_id: ledgerId,
    status: 'verified',
    message: `Payment of ₹${paymentAmount} successfully verified and posted to flat ledger.`,
    invoice,
    remaining_balance: remainingInvoiceBalance,
  };
}
