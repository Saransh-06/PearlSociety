// PEARL SOCIETY — PHASE 7: ADMIN DASHBOARD API
// "Smart Society. Seamless Payments."
// GET /api/dashboard/admin

import { NextRequest, NextResponse } from 'next/server';
import { mockDb } from '@/lib/db';

export const dynamic = 'force-dynamic';

export async function GET(req: NextRequest) {
  try {
    const society = mockDb.societies[0];
    const flats = mockDb.flats.filter((f) => f.society_id === society.id);

    // Compute Metrics
    const totalFlats = flats.length;
    const totalBilled = mockDb.invoices.reduce((sum, inv) => sum + inv.total_amount, 0);
    const totalCollected = mockDb.ledger_entries.reduce((sum, le) => sum + le.amount_paid, 0);
    const totalOutstanding = flats.reduce((sum, f) => sum + f.current_outstanding_balance, 0);
    const pendingReviewsCount = mockDb.payment_submissions.filter((s) => s.status === 'pending_review').length;
    const verifiedCount = mockDb.payment_submissions.filter((s) => s.status === 'verified').length;

    // Submissions
    const submissions = mockDb.payment_submissions.map((sub) => {
      const flat = mockDb.flats.find((f) => f.id === sub.flat_id);
      const resident = mockDb.profiles.find((p) => p.id === sub.user_id);
      return {
        ...sub,
        flat_label: flat ? `${flat.wing}-${flat.flat_number}` : 'N/A',
        resident_name: resident?.full_name || 'Resident',
      };
    });

    // Bank Transactions
    const bankTransactions = mockDb.bank_transactions.sort(
      (a, b) => new Date(b.created_at).getTime() - new Date(a.created_at).getTime()
    );

    // Ledger Entries
    const ledger = mockDb.ledger_entries.map((le) => {
      const flat = mockDb.flats.find((f) => f.id === le.flat_id);
      return {
        ...le,
        flat_label: flat ? `${flat.wing}-${flat.flat_number}` : 'N/A',
      };
    });

    return NextResponse.json({
      success: true,
      data: {
        society: {
          id: society.id,
          name: society.name,
          registration_number: society.registration_number,
          upi_id: society.upi_id,
        },
        metrics: {
          totalFlats,
          totalBilled,
          totalCollected,
          totalOutstanding,
          pendingReviewsCount,
          verifiedCount,
          reconciliationRate: totalBilled > 0 ? Math.round((totalCollected / totalBilled) * 100) : 0,
        },
        submissions,
        bankTransactions,
        ledger,
      },
    });
  } catch (error: any) {
    return NextResponse.json({ success: false, error: error.message }, { status: 500 });
  }
}
