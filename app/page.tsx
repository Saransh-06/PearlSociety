'use client';

import React, { useState, useEffect, useRef } from 'react';
import {
  ShieldCheck,
  UploadCloud,
  CheckCircle2,
  AlertTriangle,
  Clock,
  FileText,
  Building2,
  User,
  ArrowRight,
  RefreshCw,
  Eye,
  AlertCircle,
  Copy,
  Check,
  TrendingUp,
  CreditCard,
  Sparkles,
} from 'lucide-react';

export default function PearlSocietyApp() {
  const [activeTab, setActiveTab] = useState<'resident' | 'admin'>('resident');
  const [residentData, setResidentData] = useState<any>(null);
  const [adminData, setAdminData] = useState<any>(null);
  const [loading, setLoading] = useState(true);
  const [uploading, setUploading] = useState(false);
  const [uploadResult, setUploadResult] = useState<any>(null);
  const [csvInput, setCsvInput] = useState('');
  const [csvMessage, setCsvMessage] = useState('');
  const [copiedUpi, setCopiedUpi] = useState(false);
  const fileInputRef = useRef<HTMLInputElement>(null);

  // Load Dashboards
  const fetchData = async () => {
    try {
      const [resRes, adminRes] = await Promise.all([
        fetch('/api/dashboard/resident').then((r) => r.json()),
        fetch('/api/dashboard/admin').then((r) => r.json()),
      ]);

      if (resRes.success) setResidentData(resRes.data);
      if (adminRes.success) setAdminData(adminRes.data);
    } catch (err) {
      console.error('Error fetching dashboard data:', err);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    fetchData();
  }, []);

  // Upload handler
  const handleUpload = async (file: File, hintText?: string) => {
    setUploading(true);
    setUploadResult(null);

    const formData = new FormData();
    formData.append('file', file);
    if (hintText) formData.append('hint_text', hintText);

    try {
      const res = await fetch('/api/payments/upload', {
        method: 'POST',
        body: formData,
      });

      const data = await res.json();
      setUploadResult(data);
      fetchData(); // Refresh balances and ledgers
    } catch (err: any) {
      setUploadResult({
        success: false,
        error: err.message || 'Upload failed',
      });
    } finally {
      setUploading(false);
    }
  };

  // Quick Demo Scenario Simulation
  const simulateScenario = (scenario: 'valid_full' | 'valid_partial' | 'duplicate' | 'unmatched') => {
    let text = '';
    let filename = 'screenshot.png';

    if (scenario === 'valid_full') {
      text = `Google Pay\nPaid to Pearl Society\npearlsociety@hdfcbank\n₹3,000.00\nCompleted\nNov 18, 2026 2:30 PM\nUPI transaction ID: TXN12345678\nFrom: Rahul Sharma`;
      filename = 'gpay_3000.png';
    } else if (scenario === 'valid_partial') {
      text = `PhonePe\nPaid to Pearl Society\n₹2,000.00\nSuccessful\nNov 18, 2026\nTransaction ID: TXN87654321`;
      filename = 'phonepe_2000.png';
    } else if (scenario === 'duplicate') {
      text = `Google Pay\nPaid to Pearl Society\n₹3,000.00\nCompleted\nNov 15, 2026\nUPI Ref: TXN55554444`;
      filename = 'duplicate_screenshot.png';
    } else if (scenario === 'unmatched') {
      text = `Paytm\nPaid to Pearl Society\n₹3,000.00\nSuccessful\nNov 18, 2026\nUPI Ref No: TXN99990000`;
      filename = 'unmatched_bank.png';
    }

    const blob = new Blob([text], { type: 'image/png' });
    const file = new File([blob], filename, { type: 'image/png' });
    handleUpload(file, text);
  };

  // Admin Manual Review Actions
  const handleAdminAction = async (submissionId: string, action: 'approve' | 'reject') => {
    try {
      const res = await fetch('/api/admin/reconcile', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ submission_id: submissionId, action }),
      });
      const data = await res.json();
      if (data.success) {
        fetchData();
      } else {
        alert(data.error || 'Action failed');
      }
    } catch (e: any) {
      alert(e.message);
    }
  };

  // CSV Bank Statement Import
  const handleCsvImport = async () => {
    if (!csvInput.trim()) return;
    try {
      const res = await fetch('/api/admin/import-bank-statement', {
        method: 'POST',
        headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ csv: csvInput }),
      });
      const data = await res.json();
      if (data.success) {
        setCsvMessage(data.message);
        setCsvInput('');
        fetchData();
      } else {
        setCsvMessage(`Error: ${data.error}`);
      }
    } catch (err: any) {
      setCsvMessage(`Error: ${err.message}`);
    }
  };

  const copyUpi = () => {
    navigator.clipboard.writeText('pearlsociety@hdfcbank');
    setCopiedUpi(true);
    setTimeout(() => setCopiedUpi(false), 2000);
  };

  return (
    <div className="min-h-screen bg-slate-50 text-slate-800">
      {/* Top Navigation */}
      <header className="sticky top-0 z-30 border-b border-slate-200 bg-white/95 backdrop-blur-md">
        <div className="mx-auto flex max-w-7xl items-center justify-between px-4 py-3 sm:px-6">
          <div className="flex items-center space-x-3">
            <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-gradient-to-tr from-sky-600 to-indigo-600 text-white shadow-md shadow-sky-500/20">
              <Building2 className="h-6 w-6" />
            </div>
            <div>
              <div className="flex items-center space-x-2">
                <span className="text-xl font-bold tracking-tight text-slate-900">PEARL SOCIETY</span>
                <span className="rounded-full bg-sky-100 px-2.5 py-0.5 text-xs font-semibold text-sky-800">
                  REWIRED Hackathon
                </span>
              </div>
              <p className="text-xs font-medium text-slate-500">Smart Society. Seamless Payments.</p>
            </div>
          </div>

          {/* Role Mode Selector */}
          <div className="flex items-center space-x-2 rounded-xl bg-slate-100 p-1">
            <button
              onClick={() => setActiveTab('resident')}
              className={`flex items-center space-x-1.5 rounded-lg px-3.5 py-1.5 text-xs font-semibold transition ${
                activeTab === 'resident'
                  ? 'bg-white text-sky-700 shadow-sm'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              <User className="h-3.5 w-3.5" />
              <span>Resident Portal (Flat A-402)</span>
            </button>
            <button
              onClick={() => setActiveTab('admin')}
              className={`flex items-center space-x-1.5 rounded-lg px-3.5 py-1.5 text-xs font-semibold transition ${
                activeTab === 'admin'
                  ? 'bg-white text-indigo-700 shadow-sm'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              <ShieldCheck className="h-3.5 w-3.5" />
              <span>Treasurer / Admin View</span>
            </button>
          </div>
        </div>
      </header>

      {/* Main Content Area */}
      <main className="mx-auto max-w-7xl px-4 py-8 sm:px-6">
        {loading ? (
          <div className="flex h-64 items-center justify-center">
            <RefreshCw className="h-8 w-8 animate-spin text-sky-600" />
          </div>
        ) : activeTab === 'resident' ? (
          /* ========================================================================= */
          /* RESIDENT PORTAL                                                           */
          /* ========================================================================= */
          <div className="space-y-8">
            {/* Banner Statement */}
            <div className="rounded-2xl border border-sky-100 bg-gradient-to-r from-sky-500/10 via-indigo-500/10 to-transparent p-6">
              <div className="flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
                <div>
                  <h1 className="text-2xl font-extrabold tracking-tight text-slate-900">
                    Welcome, {residentData?.resident?.name || 'Resident'}
                  </h1>
                  <p className="mt-1 text-sm text-slate-600">
                    Registered Flat: <strong className="text-slate-900">Wing {residentData?.flat?.wing} — Flat {residentData?.flat?.flat_number}</strong> • {residentData?.society?.name}
                  </p>
                </div>
                <div className="flex items-center space-x-3">
                  <div className="rounded-xl bg-white p-3 shadow-sm border border-slate-200/80">
                    <span className="block text-xs font-medium text-slate-500">Outstanding Balance</span>
                    <span className={`text-2xl font-black ${residentData?.flat?.outstanding_balance === 0 ? 'text-emerald-600' : 'text-rose-600'}`}>
                      ₹{residentData?.flat?.outstanding_balance?.toLocaleString('en-IN') || '0'}
                    </span>
                  </div>
                </div>
              </div>
            </div>

            {/* Two-Column Grid: Upload + Payment Info */}
            <div className="grid grid-cols-1 gap-8 lg:grid-cols-12">
              {/* Left Column: Screenshot Upload (8 cols) */}
              <div className="space-y-6 lg:col-span-7">
                <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
                  <div className="flex items-center justify-between pb-4 border-b border-slate-100">
                    <div>
                      <h2 className="text-lg font-bold text-slate-900">Submit Payment Screenshot</h2>
                      <p className="text-xs text-slate-500">
                        Upload your UPI payment screenshot from Google Pay, PhonePe, Paytm, or BHIM.
                      </p>
                    </div>
                    <span className="inline-flex items-center rounded-full bg-emerald-50 px-2.5 py-1 text-xs font-semibold text-emerald-700">
                      <Sparkles className="mr-1 h-3.5 w-3.5" /> AI Auto-Reconciliation
                    </span>
                  </div>

                  {/* Drag-and-drop file upload */}
                  <div
                    onClick={() => fileInputRef.current?.click()}
                    className={`mt-6 flex flex-col items-center justify-center rounded-xl border-2 border-dashed p-8 transition cursor-pointer ${
                      uploading
                        ? 'border-sky-400 bg-sky-50/50'
                        : 'border-slate-300 hover:border-sky-500 hover:bg-slate-50'
                    }`}
                  >
                    <input
                      ref={fileInputRef}
                      type="file"
                      accept="image/png,image/jpeg,image/webp"
                      className="hidden"
                      onChange={(e) => {
                        const file = e.target.files?.[0];
                        if (file) handleUpload(file);
                      }}
                    />
                    {uploading ? (
                      <div className="flex flex-col items-center">
                        <RefreshCw className="h-10 w-10 animate-spin text-sky-600" />
                        <span className="mt-3 font-semibold text-slate-800">Processing with Gemini Vision AI...</span>
                        <span className="text-xs text-slate-500">Extracting UTR, matching against society bank records</span>
                      </div>
                    ) : (
                      <div className="flex flex-col items-center text-center">
                        <div className="rounded-full bg-sky-50 p-3 text-sky-600">
                          <UploadCloud className="h-8 w-8" />
                        </div>
                        <span className="mt-3 text-sm font-semibold text-slate-800">
                          Click to upload or drag & drop payment screenshot
                        </span>
                        <span className="text-xs text-slate-500 mt-1">PNG, JPG, or WEBP up to 5MB</span>
                      </div>
                    )}
                  </div>

                  {/* Quick-Test Screenshot Scenarios for Hackathon Reviewers */}
                  <div className="mt-6 pt-5 border-t border-slate-100">
                    <span className="block text-xs font-semibold uppercase tracking-wider text-slate-400 mb-3">
                      ⚡ Quick Test Scenarios (1-Click Evaluation)
                    </span>
                    <div className="grid grid-cols-2 gap-2 sm:grid-cols-4">
                      <button
                        onClick={() => simulateScenario('valid_full')}
                        disabled={uploading}
                        className="rounded-lg border border-emerald-200 bg-emerald-50/70 p-2 text-left text-xs font-medium text-emerald-800 hover:bg-emerald-100 transition"
                      >
                        <div className="font-bold">Full ₹3,000</div>
                        <div className="text-[10px] text-emerald-600">Exact Bank Match</div>
                      </button>
                      <button
                        onClick={() => simulateScenario('valid_partial')}
                        disabled={uploading}
                        className="rounded-lg border border-sky-200 bg-sky-50/70 p-2 text-left text-xs font-medium text-sky-800 hover:bg-sky-100 transition"
                      >
                        <div className="font-bold">Partial ₹2,000</div>
                        <div className="text-[10px] text-sky-600">Splits Balance</div>
                      </button>
                      <button
                        onClick={() => simulateScenario('duplicate')}
                        disabled={uploading}
                        className="rounded-lg border border-amber-200 bg-amber-50/70 p-2 text-left text-xs font-medium text-amber-800 hover:bg-amber-100 transition"
                      >
                        <div className="font-bold">Duplicate UTR</div>
                        <div className="text-[10px] text-amber-600">Prevents Double Credit</div>
                      </button>
                      <button
                        onClick={() => simulateScenario('unmatched')}
                        disabled={uploading}
                        className="rounded-lg border border-slate-200 bg-slate-100 p-2 text-left text-xs font-medium text-slate-800 hover:bg-slate-200 transition"
                      >
                        <div className="font-bold">Unknown UTR</div>
                        <div className="text-[10px] text-slate-600">Flags for Review</div>
                      </button>
                    </div>
                  </div>
                </div>

                {/* Upload & Verification Result Card */}
                {uploadResult && (
                  <div
                    className={`rounded-2xl border p-6 shadow-sm transition ${
                      uploadResult.status === 'verified'
                        ? 'border-emerald-200 bg-emerald-50/60'
                        : uploadResult.status === 'duplicate'
                        ? 'border-amber-200 bg-amber-50/60'
                        : uploadResult.status === 'pending_review'
                        ? 'border-blue-200 bg-blue-50/60'
                        : 'border-rose-200 bg-rose-50/60'
                    }`}
                  >
                    <div className="flex items-start justify-between">
                      <div className="flex items-center space-x-3">
                        {uploadResult.status === 'verified' ? (
                          <CheckCircle2 className="h-6 w-6 text-emerald-600" />
                        ) : uploadResult.status === 'duplicate' ? (
                          <AlertTriangle className="h-6 w-6 text-amber-600" />
                        ) : (
                          <Clock className="h-6 w-6 text-blue-600" />
                        )}
                        <div>
                          <h3 className="font-bold text-slate-900">
                            {uploadResult.status === 'verified'
                              ? 'Payment Successfully Reconciled & Credited!'
                              : uploadResult.status === 'duplicate'
                              ? 'Duplicate Submission Detected'
                              : 'Submitted — Pending Bank Sync'}
                          </h3>
                          <p className="text-xs text-slate-600 mt-0.5">
                            {uploadResult.message || uploadResult.error}
                          </p>
                        </div>
                      </div>
                      <span className="rounded-full bg-white px-2.5 py-1 text-xs font-bold uppercase tracking-wider text-slate-800 shadow-sm">
                        {uploadResult.status}
                      </span>
                    </div>

                    {uploadResult.extraction && (
                      <div className="mt-4 rounded-xl bg-white/90 p-4 border border-slate-200/60 text-xs space-y-1.5">
                        <div className="font-semibold text-slate-800 mb-2">Gemini AI Extracted Details:</div>
                        <div className="grid grid-cols-2 gap-2">
                          <div>
                            <span className="text-slate-500">Amount Extracted:</span>{' '}
                            <strong>₹{uploadResult.extraction.amount || 'N/A'}</strong>
                          </div>
                          <div>
                            <span className="text-slate-500">Extracted UTR:</span>{' '}
                            <strong className="font-mono">{uploadResult.extraction.utr || 'N/A'}</strong>
                          </div>
                          <div>
                            <span className="text-slate-500">Transaction Date:</span>{' '}
                            <strong>{uploadResult.extraction.transaction_date || 'N/A'}</strong>
                          </div>
                          <div>
                            <span className="text-slate-500">Recipient VPA:</span>{' '}
                            <strong>{uploadResult.extraction.recipient || 'N/A'}</strong>
                          </div>
                        </div>
                      </div>
                    )}
                  </div>
                )}
              </div>

              {/* Right Column: Society Payment Details & Invoices (5 cols) */}
              <div className="space-y-6 lg:col-span-5">
                {/* Official UPI Details */}
                <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
                  <h3 className="font-bold text-slate-900 mb-1">Society UPI Payment Details</h3>
                  <p className="text-xs text-slate-500 mb-4">Pay via any UPI app and upload the receipt screenshot.</p>

                  <div className="rounded-xl bg-slate-50 p-4 border border-slate-200/60 space-y-3">
                    <div className="flex items-center justify-between">
                      <span className="text-xs text-slate-500">Society Name</span>
                      <span className="text-xs font-bold text-slate-900">Pearl Society</span>
                    </div>
                    <div className="flex items-center justify-between">
                      <span className="text-xs text-slate-500">Official UPI ID</span>
                      <div className="flex items-center space-x-1.5">
                        <span className="font-mono text-xs font-bold text-sky-700">pearlsociety@hdfcbank</span>
                        <button
                          onClick={copyUpi}
                          className="rounded p-1 text-slate-400 hover:text-slate-600 transition"
                        >
                          {copiedUpi ? <Check className="h-3.5 w-3.5 text-emerald-600" /> : <Copy className="h-3.5 w-3.5" />}
                        </button>
                      </div>
                    </div>
                    <div className="flex items-center justify-between">
                      <span className="text-xs text-slate-500">Bank & Account</span>
                      <span className="text-xs font-medium text-slate-700">HDFC Bank ••••• 0123</span>
                    </div>
                  </div>
                </div>

                {/* Maintenance Invoice Card */}
                <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
                  <h3 className="font-bold text-slate-900 mb-1">Current Maintenance Bill</h3>
                  <p className="text-xs text-slate-500 mb-4">Invoice for November 2026</p>

                  {residentData?.invoices?.map((inv: any) => (
                    <div key={inv.id} className="rounded-xl border border-slate-200 p-4 space-y-2">
                      <div className="flex items-center justify-between">
                        <span className="font-semibold text-sm text-slate-800">{inv.month}</span>
                        <span
                          className={`rounded-full px-2 py-0.5 text-[11px] font-bold uppercase ${
                            inv.status === 'paid'
                              ? 'bg-emerald-100 text-emerald-800'
                              : inv.status === 'partially_paid'
                              ? 'bg-sky-100 text-sky-800'
                              : 'bg-rose-100 text-rose-800'
                          }`}
                        >
                          {inv.status}
                        </span>
                      </div>
                      <div className="flex items-center justify-between text-xs text-slate-500">
                        <span>Total Due</span>
                        <span className="font-bold text-slate-900">₹{inv.total_amount?.toLocaleString('en-IN')}</span>
                      </div>
                      <div className="flex items-center justify-between text-xs text-slate-500">
                        <span>Paid So Far</span>
                        <span className="font-bold text-emerald-600">₹{inv.paid_amount?.toLocaleString('en-IN')}</span>
                      </div>
                      <div className="flex items-center justify-between text-xs font-semibold text-slate-800 pt-2 border-t border-slate-100">
                        <span>Remaining Balance</span>
                        <span className="text-rose-600 font-bold">₹{inv.balance_amount?.toLocaleString('en-IN')}</span>
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            </div>

            {/* Resident Verified Payment Ledger */}
            <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
              <h3 className="text-lg font-bold text-slate-900 mb-1">Your Payment & Ledger History</h3>
              <p className="text-xs text-slate-500 mb-4">Official immutable financial records credited to Flat A-402.</p>

              {residentData?.ledger?.length === 0 ? (
                <div className="text-center py-8 text-sm text-slate-400">
                  No verified ledger receipts yet. Upload a payment screenshot above to begin.
                </div>
              ) : (
                <div className="overflow-x-auto">
                  <table className="w-full text-left text-xs">
                    <thead>
                      <tr className="border-b border-slate-200 text-slate-400 font-semibold uppercase tracking-wider">
                        <th className="pb-3">Date</th>
                        <th className="pb-3">UTR / Ref</th>
                        <th className="pb-3">Amount</th>
                        <th className="pb-3">Verification Method</th>
                        <th className="pb-3">Status</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {residentData?.ledger?.map((item: any) => (
                        <tr key={item.id} className="hover:bg-slate-50/50">
                          <td className="py-3 font-medium text-slate-800">{item.payment_date}</td>
                          <td className="py-3 font-mono text-slate-600">{item.utr}</td>
                          <td className="py-3 font-bold text-emerald-600">₹{item.amount_paid?.toLocaleString('en-IN')}</td>
                          <td className="py-3 text-slate-500">{item.verification_method}</td>
                          <td className="py-3">
                            <span className="inline-flex items-center rounded-full bg-emerald-100 px-2.5 py-0.5 text-[11px] font-semibold text-emerald-800">
                              Verified & Credited
                            </span>
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </div>
          </div>
        ) : (
          /* ========================================================================= */
          /* TREASURER / ADMIN DASHBOARD                                               */
          /* ========================================================================= */
          <div className="space-y-8">
            {/* KPI Metric Cards */}
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
              <div className="rounded-2xl border border-slate-200/80 bg-white p-5 shadow-sm">
                <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider">Total Monthly Billed</span>
                <div className="mt-2 flex items-baseline justify-between">
                  <span className="text-2xl font-black text-slate-900">
                    ₹{adminData?.metrics?.totalBilled?.toLocaleString('en-IN')}
                  </span>
                  <span className="text-xs font-medium text-slate-500">{adminData?.metrics?.totalFlats} Flats</span>
                </div>
              </div>

              <div className="rounded-2xl border border-slate-200/80 bg-white p-5 shadow-sm">
                <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider">Total Verified Collected</span>
                <div className="mt-2 flex items-baseline justify-between">
                  <span className="text-2xl font-black text-emerald-600">
                    ₹{adminData?.metrics?.totalCollected?.toLocaleString('en-IN')}
                  </span>
                  <span className="text-xs font-bold text-emerald-700 bg-emerald-50 px-2 py-0.5 rounded-full">
                    {adminData?.metrics?.reconciliationRate}% Reconciled
                  </span>
                </div>
              </div>

              <div className="rounded-2xl border border-slate-200/80 bg-white p-5 shadow-sm">
                <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider">Outstanding Dues</span>
                <div className="mt-2 flex items-baseline justify-between">
                  <span className="text-2xl font-black text-rose-600">
                    ₹{adminData?.metrics?.totalOutstanding?.toLocaleString('en-IN')}
                  </span>
                  <span className="text-xs font-medium text-rose-500">Uncollected</span>
                </div>
              </div>

              <div className="rounded-2xl border border-slate-200/80 bg-white p-5 shadow-sm">
                <span className="text-xs font-semibold text-slate-400 uppercase tracking-wider">Pending Admin Reviews</span>
                <div className="mt-2 flex items-baseline justify-between">
                  <span className="text-2xl font-black text-amber-600">
                    {adminData?.metrics?.pendingReviewsCount || 0}
                  </span>
                  <span className="text-xs font-medium text-amber-600">Requires Review</span>
                </div>
              </div>
            </div>

            {/* CSV Bank Statement Ingestion */}
            <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
              <div className="flex items-center justify-between mb-3">
                <div>
                  <h3 className="text-base font-bold text-slate-900">Import Society Bank Statement (CSV)</h3>
                  <p className="text-xs text-slate-500">
                    Import trusted incoming bank transactions from HDFC, ICICI, SBI, or Axis Bank statements.
                  </p>
                </div>
                <button
                  onClick={() =>
                    setCsvInput(
                      `Date,Reference No,Description,Credit\n19/11/2026,TXN11223344,UPI/Priya Shah Flat 102/CR,3000.00\n19/11/2026,TXN77889900,UPI/Anand Rao Flat 201/CR,3500.00`
                    )
                  }
                  className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-1 text-xs font-semibold text-slate-700 hover:bg-slate-100"
                >
                  Load Sample CSV
                </button>
              </div>

              <div className="space-y-3">
                <textarea
                  rows={3}
                  value={csvInput}
                  onChange={(e) => setCsvInput(e.target.value)}
                  placeholder="Paste bank statement CSV with headers: Date, Reference No, Description, Credit"
                  className="w-full rounded-xl border border-slate-300 p-3 font-mono text-xs focus:border-sky-500 focus:outline-none"
                />
                <div className="flex items-center justify-between">
                  <span className="text-xs text-emerald-600 font-medium">{csvMessage}</span>
                  <button
                    onClick={handleCsvImport}
                    className="rounded-xl bg-sky-600 px-4 py-2 text-xs font-bold text-white shadow-sm hover:bg-sky-700 transition"
                  >
                    Import & Sync Bank Feed
                  </button>
                </div>
              </div>
            </div>

            {/* Submissions & Reconciliation Review Table */}
            <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
              <h3 className="text-base font-bold text-slate-900 mb-1">Recent Resident Submissions</h3>
              <p className="text-xs text-slate-500 mb-4">
                Real-time stream of incoming resident payment claims and AI reconciliation results.
              </p>

              {adminData?.submissions?.length === 0 ? (
                <div className="py-8 text-center text-xs text-slate-400">No submissions received yet.</div>
              ) : (
                <div className="overflow-x-auto">
                  <table className="w-full text-left text-xs">
                    <thead>
                      <tr className="border-b border-slate-200 text-slate-400 font-semibold uppercase tracking-wider">
                        <th className="pb-3">Flat</th>
                        <th className="pb-3">Resident</th>
                        <th className="pb-3">Extracted UTR</th>
                        <th className="pb-3">Amount</th>
                        <th className="pb-3">Status</th>
                        <th className="pb-3">Review Notes</th>
                        <th className="pb-3">Action</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {adminData?.submissions?.map((sub: any) => (
                        <tr key={sub.id} className="hover:bg-slate-50/50">
                          <td className="py-3 font-bold text-slate-900">{sub.flat_label}</td>
                          <td className="py-3 text-slate-700">{sub.resident_name}</td>
                          <td className="py-3 font-mono text-slate-600">{sub.extracted_utr || 'Unreadable'}</td>
                          <td className="py-3 font-bold text-slate-900">₹{sub.extracted_amount || 0}</td>
                          <td className="py-3">
                            <span
                              className={`rounded-full px-2.5 py-0.5 text-[10px] font-bold uppercase tracking-wider ${
                                sub.status === 'verified'
                                  ? 'bg-emerald-100 text-emerald-800'
                                  : sub.status === 'duplicate'
                                  ? 'bg-amber-100 text-amber-800'
                                  : sub.status === 'pending_review'
                                  ? 'bg-rose-100 text-rose-800'
                                  : 'bg-slate-100 text-slate-800'
                              }`}
                            >
                              {sub.status}
                            </span>
                          </td>
                          <td className="py-3 text-slate-500 max-w-xs truncate">{sub.review_notes || '—'}</td>
                          <td className="py-3">
                            {sub.status === 'pending_review' ? (
                              <div className="flex space-x-1.5">
                                <button
                                  onClick={() => handleAdminAction(sub.id, 'approve')}
                                  className="rounded bg-emerald-600 px-2 py-1 text-[11px] font-semibold text-white hover:bg-emerald-700"
                                >
                                  Approve
                                </button>
                                <button
                                  onClick={() => handleAdminAction(sub.id, 'reject')}
                                  className="rounded bg-rose-600 px-2 py-1 text-[11px] font-semibold text-white hover:bg-rose-700"
                                >
                                  Reject
                                </button>
                              </div>
                            ) : (
                              <span className="text-slate-400 text-[11px]">—</span>
                            )}
                          </td>
                        </tr>
                      ))}
                    </tbody>
                  </table>
                </div>
              )}
            </div>

            {/* Bank Transactions Feed */}
            <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
              <h3 className="text-base font-bold text-slate-900 mb-1">Trusted Bank Account Transactions</h3>
              <p className="text-xs text-slate-500 mb-4">Direct incoming transactions from society bank statement.</p>

              <div className="overflow-x-auto">
                <table className="w-full text-left text-xs">
                  <thead>
                    <tr className="border-b border-slate-200 text-slate-400 font-semibold uppercase tracking-wider">
                      <th className="pb-3">Date</th>
                      <th className="pb-3">UTR Number</th>
                      <th className="pb-3">Amount</th>
                      <th className="pb-3">Payer Details</th>
                      <th className="pb-3">Credited in Ledger?</th>
                    </tr>
                  </thead>
                  <tbody className="divide-y divide-slate-100">
                    {adminData?.bankTransactions?.map((bt: any) => (
                      <tr key={bt.id} className="hover:bg-slate-50/50">
                        <td className="py-3 font-medium text-slate-800">{bt.transaction_date}</td>
                        <td className="py-3 font-mono text-slate-600">{bt.utr}</td>
                        <td className="py-3 font-bold text-slate-900">₹{bt.amount?.toLocaleString('en-IN')}</td>
                        <td className="py-3 text-slate-500">{bt.payer_name || bt.raw_narration}</td>
                        <td className="py-3">
                          {bt.is_credited ? (
                            <span className="rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-800">
                              Credited
                            </span>
                          ) : (
                            <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[10px] font-bold text-slate-600">
                              Unused / Awaiting Claim
                            </span>
                          )}
                        </td>
                      </tr>
                    ))}
                  </tbody>
                </table>
              </div>
            </div>
          </div>
        )}
      </main>
    </div>
  );
}
