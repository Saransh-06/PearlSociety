// PEARL SOCIETY — PHASE 7: CSV BANK STATEMENT IMPORT API
// "Smart Society. Seamless Payments."
// POST /api/admin/import-bank-statement

import { NextRequest, NextResponse } from 'next/server';
import crypto from 'crypto';
import { mockDb } from '@/lib/db';
import { parseBankStatementCsv } from '@/lib/payments/reconciliation-engine';

export const dynamic = 'force-dynamic';

export async function POST(req: NextRequest) {
  try {
    const contentType = req.headers.get('content-type') || '';
    let csvContent = '';

    if (contentType.includes('multipart/form-data')) {
      const formData = await req.formData();
      const file = formData.get('file') as File | null;
      if (!file) {
        return NextResponse.json({ success: false, error: 'No CSV file provided' }, { status: 400 });
      }
      csvContent = await file.text();
    } else {
      const body = await req.json();
      csvContent = body.csv || '';
    }

    if (!csvContent.trim()) {
      return NextResponse.json({ success: false, error: 'Empty CSV content' }, { status: 400 });
    }

    const rows = parseBankStatementCsv(csvContent);
    let importedCount = 0;
    let duplicateCount = 0;

    const societyId = mockDb.societies[0].id;

    for (const row of rows) {
      // Check for existing UTR in bank_transactions
      const exists = mockDb.bank_transactions.some((bt) => bt.utr === row.utr);
      if (exists) {
        duplicateCount++;
        continue;
      }

      mockDb.bank_transactions.push({
        id: crypto.randomUUID(),
        society_id: societyId,
        utr: row.utr,
        amount: row.amount,
        transaction_date: row.date,
        transaction_time: row.time || '12:00',
        payer_name: row.payer_name || 'UPI Payer',
        raw_narration: row.narration || `UPI/${row.utr}/${row.amount}`,
        is_credited: false,
        source: 'csv_import',
        created_at: new Date().toISOString(),
      });
      importedCount++;
    }

    return NextResponse.json({
      success: true,
      message: `Bank statement processed. ${importedCount} transactions imported, ${duplicateCount} duplicates skipped.`,
      imported_count: importedCount,
      duplicate_count: duplicateCount,
      total_rows: rows.length,
    });
  } catch (error: any) {
    return NextResponse.json({ success: false, error: error.message }, { status: 500 });
  }
}
