// PEARL SOCIETY — COMPREHENSIVE BACKEND VERIFICATION TEST SUITE
// "Smart Society. Seamless Payments."
// tests/reconciliation.test.ts

import { describe, it, expect, beforeEach } from 'vitest';
import { mockDb } from '../lib/db';
import { extractFromTextHeuristics } from '../lib/ai/payment-extractor';
import { validateExtraction } from '../lib/validation/payment-validator';
import { checkForDuplicates, normalizeUtr, computeImageSha256 } from '../lib/payments/duplicate-detector';
import { reconcileScreenshotWithBank, parseBankStatementCsv } from '../lib/payments/reconciliation-engine';
import { postPaymentToLedger } from '../lib/payments/ledger-service';

describe('PEARL SOCIETY — Backend Engine Verification', () => {
  beforeEach(() => {
    mockDb.reset();
  });

  describe('PHASE 2: AI Extraction Engine', () => {
    it('accurately extracts amount, UTR, date, recipient from sample UPI screenshot text', () => {
      const sampleGPayText = `
        Google Pay
        Paid to Pearl Society
        pearlsociety@hdfcbank
        ₹3,000.00
        Completed
        Nov 18, 2026 2:30 PM
        UPI transaction ID: TXN12345678
        To: Pearl Society
        From: Rahul Sharma (HDFC Bank)
      `;

      const result = extractFromTextHeuristics(sampleGPayText);

      expect(result.amount).toBe(3000);
      expect(result.utr).toBe('TXN12345678');
      expect(result.transaction_date).toBe('2026-11-18');
      expect(result.recipient).toContain('Pearl Society');
      expect(result.displayed_status).toBe('SUCCESS');
      expect(result.missing_fields).toHaveLength(0);
    });

    it('identifies missing fields when screenshot is cropped or unreadable', () => {
      const croppedText = `Payment to Pearl Society - status unknown`;
      const result = extractFromTextHeuristics(croppedText);

      expect(result.amount).toBeNull();
      expect(result.utr).toBeNull();
      expect(result.missing_fields).toContain('amount');
      expect(result.missing_fields).toContain('utr');
    });
  });

  describe('PHASE 3: Extraction Validation Engine', () => {
    it('accepts complete and valid extraction', () => {
      const extraction = {
        amount: 3000,
        utr: 'TXN12345678',
        transaction_date: '2026-11-18',
        transaction_time: '14:30',
        recipient: 'Pearl Society',
        payer_name: 'Rahul Sharma',
        displayed_status: 'SUCCESS',
        confidence: { amount: 0.99, utr: 0.98, date: 0.95, recipient: 0.97 },
        missing_fields: [],
      };

      const val = validateExtraction(extraction);
      expect(val.valid).toBe(true);
      expect(val.requires_review).toBe(false);
      expect(val.errors).toHaveLength(0);
    });

    it('flags invalid amount or missing UTR for human review', () => {
      const invalidExtraction = {
        amount: -500,
        utr: null,
        transaction_date: '2026-11-18',
        recipient: 'Pearl Society',
        payer_name: 'Rahul',
        displayed_status: 'SUCCESS',
        confidence: { amount: 0.5, utr: 0.1, date: 0.9, recipient: 0.9 },
        missing_fields: ['utr'],
      };

      const val = validateExtraction(invalidExtraction);
      expect(val.valid).toBe(false);
      expect(val.requires_review).toBe(true);
      expect(val.errors.length).toBeGreaterThan(0);
    });
  });

  describe('PHASE 4: Duplicate Detection Engine', () => {
    it('normalizes UTR with spaces, dashes and case variance', () => {
      expect(normalizeUtr(' txn-1234 5678 ')).toBe('TXN12345678');
    });

    it('detects already credited bank transaction', async () => {
      const societyId = mockDb.societies[0].id;
      // TXN55554444 is already credited in mockDb
      const dup = await checkForDuplicates({ society_id: societyId, utr: 'TXN55554444' });

      expect(dup.is_duplicate).toBe(true);
      expect(dup.status).toBe('duplicate');
      expect(dup.reason).toContain('already marked as credited');
    });

    it('detects duplicate screenshot image file hashes', async () => {
      const societyId = mockDb.societies[0].id;
      const fakeImage = Buffer.from('binary-image-data-402');
      const hash = computeImageSha256(fakeImage);

      mockDb.payment_submissions.push({
        id: 'existing-sub-1',
        society_id: societyId,
        flat_id: 'b0000000-0000-0000-0000-000000000402',
        user_id: 'u0000000-0000-0000-0000-000000000402',
        screenshot_url: '/uploads/sample.png',
        screenshot_hash: hash,
        extracted_amount: 3000,
        extracted_utr: 'TXN11112222',
        extracted_date: '2026-11-18',
        extracted_time: '14:30',
        extracted_recipient: 'Pearl Society',
        extracted_payer: 'Rahul',
        displayed_status: 'SUCCESS',
        ai_confidence: null,
        ai_raw_response: null,
        status: 'verified',
        created_at: new Date().toISOString(),
        updated_at: new Date().toISOString(),
      });

      const dup = await checkForDuplicates({ society_id: societyId, screenshot_hash: hash });
      expect(dup.is_duplicate).toBe(true);
      expect(dup.reason).toContain('exact screenshot file has already been uploaded');
    });
  });

  describe('PHASE 5: Bank Transaction Reconciliation Engine (Decision Cases)', () => {
    const societyId = 'a0000000-0000-0000-0000-000000000001';

    it('CASE 1 — Exact match: marks as verified and eligible for ledger', async () => {
      const res = await reconcileScreenshotWithBank({
        society_id: societyId,
        extracted_amount: 3000,
        extracted_utr: 'TXN12345678',
        extracted_date: '2026-11-18',
      });

      expect(res.matched).toBe(true);
      expect(res.status).toBe('verified');
      expect(res.decision_case).toBe('CASE_1_EXACT_MATCH');
      expect(res.bank_transaction?.utr).toBe('TXN12345678');
    });

    it('CASE 2 — UTR not found in bank records: routes to pending_review', async () => {
      const res = await reconcileScreenshotWithBank({
        society_id: societyId,
        extracted_amount: 3000,
        extracted_utr: 'TXN_NON_EXISTENT_999',
        extracted_date: '2026-11-18',
      });

      expect(res.matched).toBe(false);
      expect(res.status).toBe('pending_review');
      expect(res.decision_case).toBe('CASE_2_UTR_NOT_FOUND');
    });

    it('CASE 3 — Amount mismatch: routes to pending_review', async () => {
      const res = await reconcileScreenshotWithBank({
        society_id: societyId,
        extracted_amount: 1500, // Bank record has ₹3000
        extracted_utr: 'TXN12345678',
        extracted_date: '2026-11-18',
      });

      expect(res.matched).toBe(false);
      expect(res.status).toBe('pending_review');
      expect(res.decision_case).toBe('CASE_3_AMOUNT_MISMATCH');
    });

    it('CASE 5 — Already credited bank transaction: returns duplicate status', async () => {
      const res = await reconcileScreenshotWithBank({
        society_id: societyId,
        extracted_amount: 3000,
        extracted_utr: 'TXN55554444', // Already credited
        extracted_date: '2026-11-15',
      });

      expect(res.matched).toBe(false);
      expect(res.status).toBe('duplicate');
      expect(res.decision_case).toBe('CASE_5_ALREADY_CREDITED');
    });
  });

  describe('PHASE 6: Automatic Ledger Update & Partial Payments', () => {
    it('executes atomic update, credits ledger, and closes invoice balance', async () => {
      const societyId = 'a0000000-0000-0000-0000-000000000001';
      const flatId = 'b0000000-0000-0000-0000-000000000402';
      const submissionId = 'sub-test-402';
      const bankTxId = 'd0000000-0000-0000-0000-000000000001'; // TXN12345678, ₹3000

      mockDb.payment_submissions.push({
        id: submissionId,
        society_id: societyId,
        flat_id: flatId,
        user_id: 'u0000000-0000-0000-0000-000000000402',
        screenshot_url: '/uploads/test.png',
        screenshot_hash: 'hash-test',
        extracted_amount: 3000,
        extracted_utr: 'TXN12345678',
        extracted_date: '2026-11-18',
        extracted_time: '14:30',
        extracted_recipient: 'Pearl Society',
        extracted_payer: 'Rahul',
        displayed_status: 'SUCCESS',
        ai_confidence: null,
        ai_raw_response: null,
        status: 'pending_verification',
        created_at: new Date().toISOString(),
        updated_at: new Date().toISOString(),
      });

      const ledgerResult = await postPaymentToLedger({
        submission_id: submissionId,
        bank_transaction_id: bankTxId,
      });

      expect(ledgerResult.success).toBe(true);
      expect(ledgerResult.status).toBe('verified');

      // Verify flat balance is now zero
      const flat = mockDb.flats.find((f) => f.id === flatId);
      expect(flat?.current_outstanding_balance).toBe(0);

      // Verify invoice is paid in full
      const invoice = mockDb.invoices.find((inv) => inv.id === 'c0000000-0000-0000-0000-000000000402');
      expect(invoice?.balance_amount).toBe(0);
      expect(invoice?.status).toBe('paid');

      // Verify bank transaction is credited
      const bankTx = mockDb.bank_transactions.find((bt) => bt.id === bankTxId);
      expect(bankTx?.is_credited).toBe(true);

      // Verify ledger entry exists
      const ledgerEntry = mockDb.ledger_entries.find((le) => le.submission_id === submissionId);
      expect(ledgerEntry).toBeDefined();
      expect(ledgerEntry?.amount_paid).toBe(3000);
    });

    it('supports partial payments correctly (₹2000 first, then ₹1000)', async () => {
      const societyId = 'a0000000-0000-0000-0000-000000000001';
      const flatId = 'b0000000-0000-0000-0000-000000000402';

      // 1. First partial payment of ₹2000 (TXN87654321)
      mockDb.payment_submissions.push({
        id: 'sub-part-1',
        society_id: societyId,
        flat_id: flatId,
        user_id: 'u0000000-0000-0000-0000-000000000402',
        screenshot_url: '/uploads/part1.png',
        screenshot_hash: 'hash-part-1',
        extracted_amount: 2000,
        extracted_utr: 'TXN87654321',
        extracted_date: '2026-11-18',
        extracted_time: '15:10',
        extracted_recipient: 'Pearl Society',
        extracted_payer: 'Rahul',
        displayed_status: 'SUCCESS',
        ai_confidence: null,
        ai_raw_response: null,
        status: 'pending_verification',
        created_at: new Date().toISOString(),
        updated_at: new Date().toISOString(),
      });

      const res1 = await postPaymentToLedger({
        submission_id: 'sub-part-1',
        bank_transaction_id: 'd0000000-0000-0000-0000-000000000002',
      });

      expect(res1.success).toBe(true);
      const flat = mockDb.flats.find((f) => f.id === flatId);
      expect(flat?.current_outstanding_balance).toBe(1000); // 3000 - 2000

      const invoice = mockDb.invoices.find((inv) => inv.id === 'c0000000-0000-0000-0000-000000000402');
      expect(invoice?.balance_amount).toBe(1000);
      expect(invoice?.status).toBe('partially_paid');

      // 2. Second partial payment of ₹1000 (TXN99998888)
      mockDb.payment_submissions.push({
        id: 'sub-part-2',
        society_id: societyId,
        flat_id: flatId,
        user_id: 'u0000000-0000-0000-0000-000000000402',
        screenshot_url: '/uploads/part2.png',
        screenshot_hash: 'hash-part-2',
        extracted_amount: 1000,
        extracted_utr: 'TXN99998888',
        extracted_date: '2026-11-19',
        extracted_time: '09:45',
        extracted_recipient: 'Pearl Society',
        extracted_payer: 'Rahul',
        displayed_status: 'SUCCESS',
        ai_confidence: null,
        ai_raw_response: null,
        status: 'pending_verification',
        created_at: new Date().toISOString(),
        updated_at: new Date().toISOString(),
      });

      const res2 = await postPaymentToLedger({
        submission_id: 'sub-part-2',
        bank_transaction_id: 'd0000000-0000-0000-0000-000000000003',
      });

      expect(res2.success).toBe(true);
      expect(flat?.current_outstanding_balance).toBe(0);
      expect(invoice?.balance_amount).toBe(0);
      expect(invoice?.status).toBe('paid');
    });
  });

  describe('PHASE 7: Bank Statement CSV Parser', () => {
    it('parses typical Indian bank statement CSV headers into structured records', () => {
      const csv = `
Date,Reference No,Description,Credit
18/11/2026,TXN11223344,UPI/Priya Shah/CR,3000.00
18/11/2026,TXN55667788,UPI/Karan Patel/CR,3500.00
      `;

      const parsed = parseBankStatementCsv(csv);
      expect(parsed).toHaveLength(2);
      expect(parsed[0].utr).toBe('TXN11223344');
      expect(parsed[0].amount).toBe(3000);
      expect(parsed[1].utr).toBe('TXN55667788');
      expect(parsed[1].amount).toBe(3500);
    });
  });
});
