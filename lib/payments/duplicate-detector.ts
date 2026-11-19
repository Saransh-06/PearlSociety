// PEARL SOCIETY — PHASE 4: DUPLICATE DETECTION ENGINE
// "Smart Society. Seamless Payments."
// lib/payments/duplicate-detector.ts

import crypto from 'crypto';
import type { DuplicateCheckResult } from '@/lib/types';
import { mockDb, supabaseAdmin } from '@/lib/db';

export function normalizeUtr(utr: string): string {
  return utr.replace(/[\s\-_]/g, '').trim().toUpperCase();
}

export function computeImageSha256(buffer: Buffer): string {
  return crypto.createHash('sha256').update(buffer).digest('hex');
}

export async function checkForDuplicates(params: {
  society_id: string;
  utr?: string | null;
  screenshot_hash?: string;
  exclude_submission_id?: string;
}): Promise<DuplicateCheckResult> {
  const { society_id, utr, screenshot_hash, exclude_submission_id } = params;

  // 1. EXACT SCREENSHOT HASH CHECK (Identical file uploaded again)
  if (screenshot_hash) {
    if (supabaseAdmin) {
      let query = supabaseAdmin
        .from('payment_submissions')
        .select('id, status, extracted_utr')
        .eq('society_id', society_id)
        .eq('screenshot_hash', screenshot_hash);

      if (exclude_submission_id) {
        query = query.neq('id', exclude_submission_id);
      }

      const { data } = await query.limit(1);
      if (data && data.length > 0) {
        return {
          is_duplicate: true,
          reason: 'This exact screenshot file has already been uploaded previously.',
          status: 'duplicate',
          existing_submission_id: data[0].id,
          existing_utr: data[0].extracted_utr,
        };
      }
    } else {
      const match = mockDb.payment_submissions.find(
        (sub) =>
          sub.society_id === society_id &&
          sub.screenshot_hash === screenshot_hash &&
          sub.id !== exclude_submission_id
      );
      if (match) {
        return {
          is_duplicate: true,
          reason: 'This exact screenshot file has already been uploaded previously.',
          status: 'duplicate',
          existing_submission_id: match.id,
          existing_utr: match.extracted_utr || undefined,
        };
      }
    }
  }

  // 2. UTR DUPLICATION CHECK
  if (utr) {
    const normalized = normalizeUtr(utr);

    // A. Check in ledger_entries (already permanently posted and credited)
    if (supabaseAdmin) {
      const { data } = await supabaseAdmin
        .from('ledger_entries')
        .select('id, utr, amount_paid, payment_date')
        .eq('society_id', society_id)
        .eq('utr', normalized)
        .limit(1);

      if (data && data.length > 0) {
        return {
          is_duplicate: true,
          reason: `UTR ${normalized} has already been verified and credited in the society ledger.`,
          status: 'duplicate',
          existing_utr: normalized,
        };
      }
    } else {
      const ledgerMatch = mockDb.ledger_entries.find(
        (le) => le.society_id === society_id && normalizeUtr(le.utr) === normalized
      );
      if (ledgerMatch) {
        return {
          is_duplicate: true,
          reason: `UTR ${normalized} has already been verified and credited in the society ledger.`,
          status: 'duplicate',
          existing_utr: normalized,
        };
      }
    }

    // B. Check in bank_transactions (is already marked credited)
    if (supabaseAdmin) {
      const { data } = await supabaseAdmin
        .from('bank_transactions')
        .select('id, utr, is_credited')
        .eq('society_id', society_id)
        .eq('utr', normalized)
        .limit(1);

      if (data && data.length > 0 && data[0].is_credited) {
        return {
          is_duplicate: true,
          reason: `Bank transaction for UTR ${normalized} is already marked as credited.`,
          status: 'duplicate',
          existing_utr: normalized,
        };
      }
    } else {
      const bankMatch = mockDb.bank_transactions.find(
        (bt) => bt.society_id === society_id && normalizeUtr(bt.utr) === normalized
      );
      if (bankMatch && bankMatch.is_credited) {
        return {
          is_duplicate: true,
          reason: `Bank transaction for UTR ${normalized} is already marked as credited.`,
          status: 'duplicate',
          existing_utr: normalized,
        };
      }
    }

    // C. Check in existing payment_submissions (avoid concurrent/duplicate pending submissions)
    if (supabaseAdmin) {
      let subQuery = supabaseAdmin
        .from('payment_submissions')
        .select('id, status, extracted_utr')
        .eq('society_id', society_id)
        .eq('extracted_utr', normalized)
        .in('status', ['verified', 'processing', 'pending_verification']);

      if (exclude_submission_id) {
        subQuery = subQuery.neq('id', exclude_submission_id);
      }

      const { data } = await subQuery.limit(1);
      if (data && data.length > 0) {
        return {
          is_duplicate: true,
          reason: `A submission with UTR ${normalized} is already ${data[0].status}.`,
          status: 'duplicate',
          existing_submission_id: data[0].id,
          existing_utr: normalized,
        };
      }
    } else {
      const subMatch = mockDb.payment_submissions.find(
        (sub) =>
          sub.society_id === society_id &&
          sub.extracted_utr &&
          normalizeUtr(sub.extracted_utr) === normalized &&
          sub.id !== exclude_submission_id &&
          ['verified', 'processing', 'pending_verification'].includes(sub.status)
      );
      if (subMatch) {
        return {
          is_duplicate: true,
          reason: `A submission with UTR ${normalized} is already ${subMatch.status}.`,
          status: 'duplicate',
          existing_submission_id: subMatch.id,
          existing_utr: normalized,
        };
      }
    }
  }

  return {
    is_duplicate: false,
  };
}
