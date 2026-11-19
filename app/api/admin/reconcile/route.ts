// PEARL SOCIETY — PHASE 7: ADMIN MANUAL RECONCILIATION API
// "Smart Society. Seamless Payments."
// POST /api/admin/reconcile

import { NextRequest, NextResponse } from 'next/server';
import { mockDb } from '@/lib/db';
import { postPaymentToLedger } from '@/lib/payments/ledger-service';

export const dynamic = 'force-dynamic';

export async function POST(req: NextRequest) {
  try {
    const body = await req.json();
    const { submission_id, action, bank_transaction_id, notes } = body;

    if (!submission_id || !action) {
      return NextResponse.json(
        { success: false, error: 'submission_id and action (approve | reject) are required' },
        { status: 400 }
      );
    }

    const submission = mockDb.payment_submissions.find((s) => s.id === submission_id);
    if (!submission) {
      return NextResponse.json({ success: false, error: 'Submission not found' }, { status: 404 });
    }

    if (action === 'reject') {
      submission.status = 'rejected';
      submission.review_notes = notes || 'Rejected by society admin / treasurer';
      submission.updated_at = new Date().toISOString();

      return NextResponse.json({
        success: true,
        status: 'rejected',
        message: 'Payment submission marked as rejected',
      });
    }

    if (action === 'approve') {
      let targetBankTxId = bank_transaction_id || submission.reconciled_bank_transaction_id;

      if (!targetBankTxId && submission.extracted_utr) {
        const found = mockDb.bank_transactions.find(
          (bt) => bt.utr === submission.extracted_utr && !bt.is_credited
        );
        if (found) targetBankTxId = found.id;
      }

      if (!targetBankTxId) {
        return NextResponse.json(
          {
            success: false,
            error: 'Cannot approve without an uncredited matching bank transaction record.',
          },
          { status: 400 }
        );
      }

      const ledgerResult = await postPaymentToLedger({
        submission_id: submission.id,
        bank_transaction_id: targetBankTxId,
        actor_id: 'u0000000-0000-0000-0000-000000000001', // Admin
        verification_method: 'admin_manual_verified',
      });

      return NextResponse.json(ledgerResult);
    }

    return NextResponse.json({ success: false, error: 'Invalid action' }, { status: 400 });
  } catch (error: any) {
    return NextResponse.json({ success: false, error: error.message }, { status: 500 });
  }
}
