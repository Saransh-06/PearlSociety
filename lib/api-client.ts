// PEARL SOCIETY — FRONTEND API CLIENT SERVICE
// "Smart Society. Seamless Payments."
// lib/api-client.ts

export interface ResidentDashboardData {
  society: {
    id: string;
    name: string;
    upi_id: string;
  };
  resident: {
    id: string;
    name: string;
    email: string;
  };
  flat: {
    id: string;
    wing: string;
    flat_number: string;
    monthly_maintenance: number;
    outstanding_balance: number;
  };
  invoices: Array<{
    id: string;
    month: string;
    due_date: string;
    total_amount: number;
    paid_amount: number;
    balance_amount: number;
    status: 'unpaid' | 'partially_paid' | 'paid' | 'overdue';
  }>;
  submissions: Array<{
    id: string;
    screenshot_url: string;
    extracted_amount: number | null;
    extracted_utr: string | null;
    extracted_date: string | null;
    extracted_recipient: string | null;
    status: string;
    review_notes?: string;
    created_at: string;
  }>;
  ledger: Array<{
    id: string;
    payment_date: string;
    utr: string;
    amount_paid: number;
    verification_method: string;
    posted_at: string;
  }>;
}

export interface AdminDashboardData {
  society: {
    id: string;
    name: string;
    registration_number: string;
    upi_id: string;
  };
  metrics: {
    totalFlats: number;
    totalBilled: number;
    totalCollected: number;
    totalOutstanding: number;
    pendingReviewsCount: number;
    verifiedCount: number;
    reconciliationRate: number;
  };
  submissions: Array<{
    id: string;
    flat_label: string;
    resident_name: string;
    screenshot_url: string;
    extracted_amount: number | null;
    extracted_utr: string | null;
    extracted_date: string | null;
    status: string;
    review_notes?: string;
    created_at: string;
  }>;
  bankTransactions: Array<{
    id: string;
    utr: string;
    amount: number;
    transaction_date: string;
    payer_name?: string;
    is_credited: boolean;
    raw_narration?: string;
  }>;
  ledger: Array<{
    id: string;
    flat_label: string;
    payment_date: string;
    utr: string;
    amount_paid: number;
    verification_method: string;
    posted_at: string;
  }>;
}

export async function fetchResidentDashboard(): Promise<ResidentDashboardData> {
  const res = await fetch('/api/dashboard/resident', { cache: 'no-store' });
  const json = await res.json();
  if (!json.success) throw new Error(json.error || 'Failed to fetch resident dashboard');
  return json.data;
}

export async function fetchAdminDashboard(): Promise<AdminDashboardData> {
  const res = await fetch('/api/dashboard/admin', { cache: 'no-store' });
  const json = await res.json();
  if (!json.success) throw new Error(json.error || 'Failed to fetch admin dashboard');
  return json.data;
}

export async function uploadScreenshot(file: File, hintText?: string) {
  const formData = new FormData();
  formData.append('file', file);
  if (hintText) formData.append('hint_text', hintText);

  const res = await fetch('/api/payments/upload', {
    method: 'POST',
    body: formData,
  });
  return res.json();
}

export async function reviewSubmission(params: {
  submission_id: string;
  action: 'approve' | 'reject';
  notes?: string;
}) {
  const res = await fetch('/api/admin/reconcile', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify(params),
  });
  return res.json();
}

export async function importBankStatement(csvContent: string) {
  const res = await fetch('/api/admin/import-bank-statement', {
    method: 'POST',
    headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ csv: csvContent }),
  });
  return res.json();
}
