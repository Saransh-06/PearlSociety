// PEARL SOCIETY — API ROUTES INTEGRATION TEST
// "Smart Society. Seamless Payments."
// tests/api-routes.test.ts

import { describe, it, expect, beforeEach } from 'vitest';
import { NextRequest } from 'next/server';
import { mockDb } from '../lib/db';
import { POST as uploadRoute } from '../app/api/payments/upload/route';
import { GET as residentDashboardRoute } from '../app/api/dashboard/resident/route';
import { GET as adminDashboardRoute } from '../app/api/dashboard/admin/route';
import { POST as reconcileRoute } from '../app/api/admin/reconcile/route';
import { POST as importCsvRoute } from '../app/api/admin/import-bank-statement/route';

describe('PEARL SOCIETY — API Routes Verification', () => {
  beforeEach(() => {
    mockDb.reset();
  });

  it('GET /api/dashboard/resident returns resident details and maintenance dues', async () => {
    const req = new NextRequest('http://localhost:3000/api/dashboard/resident');
    const res = await residentDashboardRoute(req);
    const data = await res.json();

    expect(res.status).toBe(200);
    expect(data.success).toBe(true);
    expect(data.data.society.name).toBe('Pearl Society');
    expect(data.data.resident.name).toBe('Rahul Sharma');
    expect(data.data.flat.flat_number).toBe('402');
    expect(data.data.flat.outstanding_balance).toBe(3000);
    expect(data.data.invoices).toHaveLength(1);
  });

  it('GET /api/dashboard/admin returns society metrics and reconciliation stats', async () => {
    const req = new NextRequest('http://localhost:3000/api/dashboard/admin');
    const res = await adminDashboardRoute(req);
    const data = await res.json();

    expect(res.status).toBe(200);
    expect(data.success).toBe(true);
    expect(data.data.metrics.totalFlats).toBeGreaterThanOrEqual(3);
    expect(data.data.metrics.totalBilled).toBeGreaterThan(0);
    expect(data.data.bankTransactions.length).toBeGreaterThan(0);
  });

  it('POST /api/payments/upload processes valid payment screenshot and auto-reconciles', async () => {
    const sampleScreenshotContent = `
      UPI Payment Successful
      Paid to Pearl Society
      pearlsociety@hdfcbank
      ₹3,000.00
      Nov 18, 2026
      UPI Ref ID: TXN12345678
    `;

    const blob = new Blob([sampleScreenshotContent], { type: 'image/png' });
    const formData = new FormData();
    formData.append('file', blob, 'screenshot.png');
    formData.append('hint_text', sampleScreenshotContent);

    const req = new NextRequest('http://localhost:3000/api/payments/upload', {
      method: 'POST',
      body: formData,
    });

    const res = await uploadRoute(req);
    const json = await res.json();

    expect(res.status).toBe(200);
    expect(json.success).toBe(true);
    expect(json.status).toBe('verified');
    expect(json.extraction.amount).toBe(3000);
    expect(json.extraction.utr).toBe('TXN12345678');
    expect(json.reconciliation.matched).toBe(true);
    expect(json.ledger.success).toBe(true);

    // Verify resident's outstanding dues are now 0
    const flat = mockDb.flats.find((f) => f.flat_number === '402');
    expect(flat?.current_outstanding_balance).toBe(0);
  });

  it('POST /api/payments/upload prevents duplicate upload of same transaction', async () => {
    const sampleContent = `
      Paid to Pearl Society
      ₹3,000
      Nov 18, 2026
      Ref: TXN12345678
    `;

    const blob1 = new Blob([sampleContent], { type: 'image/png' });
    const formData1 = new FormData();
    formData1.append('file', blob1, 'first.png');
    formData1.append('hint_text', sampleContent);

    // First upload: succeeds & verifies
    const req1 = new NextRequest('http://localhost:3000/api/payments/upload', {
      method: 'POST',
      body: formData1,
    });
    const res1 = await uploadRoute(req1);
    expect(res1.status).toBe(200);

    // Second upload of same screenshot or UTR: must reject as duplicate
    const blob2 = new Blob([sampleContent], { type: 'image/png' });
    const formData2 = new FormData();
    formData2.append('file', blob2, 'second.png');
    formData2.append('hint_text', sampleContent);

    const req2 = new NextRequest('http://localhost:3000/api/payments/upload', {
      method: 'POST',
      body: formData2,
    });
    const res2 = await uploadRoute(req2);
    const json2 = await res2.json();

    expect(res2.status).toBe(409);
    expect(json2.is_duplicate).toBe(true);
    expect(json2.status).toBe('duplicate');
  });

  it('POST /api/admin/import-bank-statement successfully imports new bank transactions', async () => {
    const csvData = `Date,Reference No,Description,Credit\n19/11/2026,TXN_NEW_001,UPI/CR,4000.00`;
    const req = new NextRequest('http://localhost:3000/api/admin/import-bank-statement', {
      method: 'POST',
      headers: { 'Content-Type': 'application/json' },
      body: JSON.stringify({ csv: csvData }),
    });

    const res = await importCsvRoute(req);
    const data = await res.json();

    expect(res.status).toBe(200);
    expect(data.success).toBe(true);
    expect(data.imported_count).toBe(1);

    const exists = mockDb.bank_transactions.some((bt) => bt.utr === 'TXNNEW001');
    expect(exists).toBe(true);
  });
});
