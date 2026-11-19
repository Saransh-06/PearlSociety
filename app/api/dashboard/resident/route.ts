// PEARL SOCIETY — PHASE 7: RESIDENT DASHBOARD API
// "Smart Society. Seamless Payments."
// GET /api/dashboard/resident

import { NextRequest, NextResponse } from 'next/server';
import { mockDb, supabaseAdmin } from '@/lib/db';

export const dynamic = 'force-dynamic';

export async function GET(req: NextRequest) {
  try {
    // 1. Identify Resident (Default: Rahul Sharma, Flat A-402)
    const resident = mockDb.profiles.find((p) => p.role === 'resident');
    if (!resident || !resident.flat_id) {
      return NextResponse.json({ success: false, error: 'Resident not found' }, { status: 404 });
    }

    const flat = mockDb.flats.find((f) => f.id === resident.flat_id);
    const society = mockDb.societies.find((s) => s.id === resident.society_id);

    // 2. Invoices
    const invoices = mockDb.invoices.filter((inv) => inv.flat_id === resident.flat_id);

    // 3. Submissions
    const submissions = mockDb.payment_submissions
      .filter((sub) => sub.flat_id === resident.flat_id)
      .sort((a, b) => new Date(b.created_at).getTime() - new Date(a.created_at).getTime());

    // 4. Ledger Entries (Verified receipts)
    const ledger = mockDb.ledger_entries
      .filter((le) => le.flat_id === resident.flat_id)
      .sort((a, b) => new Date(b.posted_at).getTime() - new Date(a.posted_at).getTime());

    return NextResponse.json({
      success: true,
      data: {
        society: {
          id: society?.id,
          name: society?.name,
          upi_id: society?.upi_id,
        },
        resident: {
          id: resident.id,
          name: resident.full_name,
          email: resident.email,
        },
        flat: {
          id: flat?.id,
          wing: flat?.wing,
          flat_number: flat?.flat_number,
          monthly_maintenance: flat?.monthly_maintenance,
          outstanding_balance: flat?.current_outstanding_balance,
        },
        invoices,
        submissions,
        ledger,
      },
    });
  } catch (error: any) {
    return NextResponse.json({ success: false, error: error.message }, { status: 500 });
  }
}
