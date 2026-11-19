'use client';

import React, { useState, useEffect } from 'react';
import {
  Building2,
  User,
  ShieldCheck,
  CreditCard,
  History,
  FileCheck2,
  TrendingUp,
  AlertCircle,
  Clock,
  CheckCircle2,
  AlertTriangle,
  UploadCloud,
  FileText,
  DollarSign,
  Users,
  Search,
  Filter,
  Eye,
  Check,
  X,
  RefreshCw,
  Copy,
  Receipt,
  Sparkles,
  ArrowUpRight,
  ShieldAlert,
} from 'lucide-react';
import {
  BarChart,
  Bar,
  XAxis,
  YAxis,
  CartesianGrid,
  Tooltip,
  ResponsiveContainer,
  PieChart,
  Pie,
  Cell,
  Legend,
} from 'recharts';

import { Navbar } from '@/components/layout/Navbar';
import { StatCard } from '@/components/dashboard/StatCard';
import { ScreenshotUploader } from '@/components/payments/ScreenshotUploader';
import { ExtractionViewer } from '@/components/payments/ExtractionViewer';
import { ScreenshotModal } from '@/components/modals/ScreenshotModal';
import {
  fetchResidentDashboard,
  fetchAdminDashboard,
  reviewSubmission,
  importBankStatement,
  ResidentDashboardData,
  AdminDashboardData,
} from '@/lib/api-client';

export default function PearlSocietyHome() {
  const [role, setRole] = useState<'resident' | 'admin'>('resident');
  const [residentSubTab, setResidentSubTab] = useState<'overview' | 'upload' | 'ledger' | 'profile'>('overview');
  const [adminSubTab, setAdminSubTab] = useState<'overview' | 'queue' | 'bank_feed' | 'flats'>('overview');

  const [residentData, setResidentData] = useState<ResidentDashboardData | null>(null);
  const [adminData, setAdminData] = useState<AdminDashboardData | null>(null);
  const [loading, setLoading] = useState(true);

  // Upload & Extraction State
  const [lastUploadResult, setLastUploadResult] = useState<any>(null);

  // Modal inspection state
  const [inspectingSubmission, setInspectingSubmission] = useState<any>(null);

  // Admin CSV state
  const [csvText, setCsvText] = useState('');
  const [csvStatus, setCsvStatus] = useState<string | null>(null);
  const [importingCsv, setImportingCsv] = useState(false);

  // Search filters
  const [statusFilter, setStatusFilter] = useState<string>('all');

  const loadData = async () => {
    setLoading(true);
    try {
      const [res, admin] = await Promise.all([
        fetchResidentDashboard(),
        fetchAdminDashboard(),
      ]);
      setResidentData(res);
      setAdminData(admin);
    } catch (err) {
      console.error('Error fetching dashboard data:', err);
    } finally {
      setLoading(false);
    }
  };

  useEffect(() => {
    loadData();
  }, []);

  const handleUploadComplete = (result: any) => {
    setLastUploadResult(result);
    loadData(); // Update balances, invoices & submissions
  };

  const handleReviewAction = async (submissionId: string, action: 'approve' | 'reject') => {
    try {
      const res = await reviewSubmission({ submission_id: submissionId, action });
      if (res.success) {
        loadData();
        if (inspectingSubmission?.id === submissionId) {
          setInspectingSubmission(null);
        }
      } else {
        alert(res.error || 'Action failed');
      }
    } catch (err: any) {
      alert(err.message || 'Network error');
    }
  };

  const handleCsvImport = async () => {
    if (!csvText.trim()) return;
    setImportingCsv(true);
    setCsvStatus(null);
    try {
      const res = await importBankStatement(csvText);
      if (res.success) {
        setCsvStatus(res.message);
        setCsvText('');
        loadData();
      } else {
        setCsvStatus(`Error: ${res.error}`);
      }
    } catch (err: any) {
      setCsvStatus(`Error: ${err.message}`);
    } finally {
      setImportingCsv(false);
    }
  };

  // Chart data for Admin
  const monthlyData = [
    { name: 'Sep 2026', billed: 9500, collected: 9500 },
    { name: 'Oct 2026', billed: 9500, collected: 9500 },
    {
      name: 'Nov 2026',
      billed: adminData?.metrics?.totalBilled || 9500,
      collected: adminData?.metrics?.totalCollected || 0,
    },
  ];

  const pieData = [
    { name: 'Verified', value: adminData?.metrics?.verifiedCount || 1, color: '#10b981' },
    { name: 'Pending Review', value: adminData?.metrics?.pendingReviewsCount || 1, color: '#f59e0b' },
    { name: 'Unmatched/Dues', value: Math.max(1, (adminData?.metrics?.totalFlats || 4) - (adminData?.metrics?.verifiedCount || 1)), color: '#ef4444' },
  ];

  return (
    <div className="min-h-screen bg-slate-50/50 text-slate-800">
      {/* Navigation Header */}
      <Navbar
        currentRole={role}
        onRoleChange={setRole}
        societyName={residentData?.society?.name}
        societyUpi={residentData?.society?.upi_id}
        userName={residentData?.resident?.name}
        userFlat={`${residentData?.flat?.wing}-${residentData?.flat?.flat_number}`}
      />

      <div className="mx-auto max-w-7xl px-4 py-6 sm:px-6 lg:px-8">
        {/* Sub-Navigation Bar */}
        <div className="mb-6 flex flex-col gap-4 border-b border-slate-200/80 pb-4 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h1 className="text-xl font-extrabold tracking-tight text-slate-900 sm:text-2xl">
              {role === 'resident'
                ? `Resident Maintenance Portal`
                : `Society Treasurer Administration`}
            </h1>
            <p className="text-xs text-slate-500 mt-0.5">
              {role === 'resident'
                ? `Flat ${residentData?.flat?.wing}-${residentData?.flat?.flat_number} • ${residentData?.society?.name}`
                : `Verified Ledger & Bank Feed Reconciliation Engine`}
            </p>
          </div>

          {/* Subtabs */}
          <div className="flex flex-wrap items-center gap-1.5 rounded-xl bg-slate-100 p-1 text-xs font-semibold">
            {role === 'resident' ? (
              <>
                <button
                  onClick={() => setResidentSubTab('overview')}
                  className={`rounded-lg px-3 py-1.5 transition ${
                    residentSubTab === 'overview'
                      ? 'bg-white text-sky-700 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Overview & Dues
                </button>
                <button
                  onClick={() => setResidentSubTab('upload')}
                  className={`rounded-lg px-3 py-1.5 transition ${
                    residentSubTab === 'upload'
                      ? 'bg-white text-sky-700 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Upload Screenshot
                </button>
                <button
                  onClick={() => setResidentSubTab('ledger')}
                  className={`rounded-lg px-3 py-1.5 transition ${
                    residentSubTab === 'ledger'
                      ? 'bg-white text-sky-700 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Payment History ({residentData?.ledger?.length || 0})
                </button>
                <button
                  onClick={() => setResidentSubTab('profile')}
                  className={`rounded-lg px-3 py-1.5 transition ${
                    residentSubTab === 'profile'
                      ? 'bg-white text-sky-700 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Flat Profile
                </button>
              </>
            ) : (
              <>
                <button
                  onClick={() => setAdminSubTab('overview')}
                  className={`rounded-lg px-3 py-1.5 transition ${
                    adminSubTab === 'overview'
                      ? 'bg-white text-indigo-700 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Financial Overview
                </button>
                <button
                  onClick={() => setAdminSubTab('queue')}
                  className={`flex items-center space-x-1.5 rounded-lg px-3 py-1.5 transition ${
                    adminSubTab === 'queue'
                      ? 'bg-white text-indigo-700 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  <span>Verification Queue</span>
                  {(adminData?.metrics?.pendingReviewsCount || 0) > 0 && (
                    <span className="rounded-full bg-amber-500 px-1.5 py-0.2 text-[10px] text-white">
                      {adminData?.metrics?.pendingReviewsCount}
                    </span>
                  )}
                </button>
                <button
                  onClick={() => setAdminSubTab('bank_feed')}
                  className={`rounded-lg px-3 py-1.5 transition ${
                    adminSubTab === 'bank_feed'
                      ? 'bg-white text-indigo-700 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Bank Statement & Feeds
                </button>
                <button
                  onClick={() => setAdminSubTab('flats')}
                  className={`rounded-lg px-3 py-1.5 transition ${
                    adminSubTab === 'flats'
                      ? 'bg-white text-indigo-700 shadow-xs'
                      : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Flat-Wise Ledgers
                </button>
              </>
            )}
          </div>
        </div>

        {/* LOADING INDICATOR */}
        {loading ? (
          <div className="flex h-64 flex-col items-center justify-center space-y-3">
            <RefreshCw className="h-8 w-8 animate-spin text-sky-600" />
            <p className="text-xs font-semibold text-slate-500">
              Synchronizing Pearl Society Financial Records...
            </p>
          </div>
        ) : role === 'resident' ? (
          /* =================================================================================== */
          /* RESIDENT VIEWS                                                                      */
          /* =================================================================================== */
          <div className="space-y-6">
            {/* SUBTAB 1: OVERVIEW */}
            {residentSubTab === 'overview' && (
              <>
                {/* Outstanding Dues Banner */}
                <div className="relative overflow-hidden rounded-3xl border border-sky-100 bg-gradient-to-br from-sky-500/15 via-indigo-500/10 to-transparent p-6 sm:p-8">
                  <div className="flex flex-col gap-6 lg:flex-row lg:items-center lg:justify-between">
                    <div>
                      <span className="inline-flex items-center space-x-1.5 rounded-full bg-white/80 px-3 py-1 text-xs font-bold text-sky-800 shadow-xs">
                        <Sparkles className="h-3.5 w-3.5 text-amber-500" />
                        <span>November 2026 Maintenance Billing</span>
                      </span>
                      <h2 className="mt-3 text-2xl font-black text-slate-900 sm:text-3xl">
                        {residentData?.flat?.outstanding_balance === 0
                          ? 'All Maintenance Paid in Full!'
                          : `₹${residentData?.flat?.outstanding_balance?.toLocaleString('en-IN')} Outstanding`}
                      </h2>
                      <p className="mt-1 text-xs text-slate-600 sm:text-sm max-w-xl">
                        {residentData?.flat?.outstanding_balance === 0
                          ? 'Thank you! Your payment was verified against the society bank account and credited to your ledger.'
                          : 'Please pay via UPI to the society bank account and upload your payment screenshot for instant auto-verification.'}
                      </p>
                    </div>

                    <div className="flex flex-wrap items-center gap-3">
                      <button
                        onClick={() => setResidentSubTab('upload')}
                        className="flex items-center space-x-2 rounded-2xl bg-sky-600 px-5 py-3 text-xs font-bold text-white shadow-lg shadow-sky-600/20 hover:bg-sky-700 transition"
                      >
                        <UploadCloud className="h-4 w-4" />
                        <span>Upload Screenshot</span>
                      </button>

                      <button
                        onClick={() => setResidentSubTab('ledger')}
                        className="flex items-center space-x-2 rounded-2xl border border-slate-200 bg-white px-5 py-3 text-xs font-bold text-slate-700 shadow-xs hover:bg-slate-50 transition"
                      >
                        <Receipt className="h-4 w-4" />
                        <span>View Receipts</span>
                      </button>
                    </div>
                  </div>
                </div>

                {/* Stat cards */}
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
                  <StatCard
                    label="Monthly Maintenance Rate"
                    value={`₹${residentData?.flat?.monthly_maintenance?.toLocaleString('en-IN') || '3,000'}`}
                    subValue="Standard fixed monthly fee"
                    icon={DollarSign}
                    iconColor="text-sky-600"
                    iconBg="bg-sky-50"
                  />
                  <StatCard
                    label="Verified Paid This Month"
                    value={`₹${(residentData?.invoices?.[0]?.paid_amount || 0).toLocaleString('en-IN')}`}
                    subValue={
                      residentData?.invoices?.[0]?.status === 'paid'
                        ? 'Fully settled'
                        : residentData?.invoices?.[0]?.status === 'partially_paid'
                        ? 'Partially paid'
                        : 'No payment credited'
                    }
                    trend={residentData?.invoices?.[0]?.status}
                    trendType={residentData?.invoices?.[0]?.status === 'paid' ? 'positive' : 'neutral'}
                    icon={FileCheck2}
                    iconColor="text-emerald-600"
                    iconBg="bg-emerald-50"
                  />
                  <StatCard
                    label="Current Balance Due"
                    value={`₹${residentData?.flat?.outstanding_balance?.toLocaleString('en-IN') || '0'}`}
                    subValue={`Due by ${residentData?.invoices?.[0]?.due_date || '2026-11-25'}`}
                    trend={residentData?.flat?.outstanding_balance === 0 ? 'Clear' : 'Pending'}
                    trendType={residentData?.flat?.outstanding_balance === 0 ? 'positive' : 'negative'}
                    icon={CreditCard}
                    iconColor="text-rose-600"
                    iconBg="bg-rose-50"
                  />
                </div>

                {/* Upload Component & Extraction Result */}
                <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
                  <div className="lg:col-span-7 space-y-6">
                    <ScreenshotUploader
                      onUploadComplete={handleUploadComplete}
                      societyUpi={residentData?.society?.upi_id}
                    />

                    {lastUploadResult && (
                      <ExtractionViewer
                        result={lastUploadResult}
                        onDismiss={() => setLastUploadResult(null)}
                      />
                    )}
                  </div>

                  {/* Right side: Active Invoice card & How it works */}
                  <div className="lg:col-span-5 space-y-6">
                    {/* Active Invoice Details */}
                    <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
                      <h3 className="text-sm font-bold text-slate-900 mb-3 flex items-center space-x-1.5">
                        <FileText className="h-4 w-4 text-sky-600" />
                        <span>Active Maintenance Invoice</span>
                      </h3>

                      {residentData?.invoices?.map((inv) => (
                        <div key={inv.id} className="rounded-xl border border-slate-100 bg-slate-50/60 p-4 space-y-2.5">
                          <div className="flex items-center justify-between">
                            <span className="font-extrabold text-sm text-slate-900">{inv.month}</span>
                            <span
                              className={`rounded-full px-2.5 py-0.5 text-[10px] font-extrabold uppercase tracking-wider ${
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

                          <div className="space-y-1.5 text-xs">
                            <div className="flex justify-between text-slate-500">
                              <span>Total Billed</span>
                              <span className="font-bold text-slate-900">₹{inv.total_amount?.toLocaleString('en-IN')}</span>
                            </div>
                            <div className="flex justify-between text-slate-500">
                              <span>Amount Paid</span>
                              <span className="font-bold text-emerald-600">₹{inv.paid_amount?.toLocaleString('en-IN')}</span>
                            </div>
                            <div className="flex justify-between font-bold text-slate-900 pt-2 border-t border-slate-200/70">
                              <span>Remaining Dues</span>
                              <span className="text-rose-600 font-extrabold">₹{inv.balance_amount?.toLocaleString('en-IN')}</span>
                            </div>
                          </div>
                        </div>
                      ))}
                    </div>

                    {/* How Pearl Society Works (MIRROR Concept) */}
                    <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
                      <h3 className="text-xs font-bold uppercase tracking-wider text-slate-400 mb-3">
                        How Screenshot-First Works
                      </h3>
                      <ol className="space-y-3 text-xs text-slate-600">
                        <li className="flex items-start space-x-2.5">
                          <span className="flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-sky-100 text-[11px] font-bold text-sky-700">
                            1
                          </span>
                          <span>
                            <strong>Pay via UPI:</strong> Send maintenance to <span className="font-mono text-sky-700 font-bold">{residentData?.society?.upi_id}</span>.
                          </span>
                        </li>
                        <li className="flex items-start space-x-2.5">
                          <span className="flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-sky-100 text-[11px] font-bold text-sky-700">
                            2
                          </span>
                          <span>
                            <strong>Screenshot & Upload:</strong> Drop your UPI receipt. Gemini Vision AI automatically reads the UTR & amount.
                          </span>
                        </li>
                        <li className="flex items-start space-x-2.5">
                          <span className="flex h-5 w-5 shrink-0 items-center justify-center rounded-full bg-sky-100 text-[11px] font-bold text-sky-700">
                            3
                          </span>
                          <span>
                            <strong>Auto-Reconciliation:</strong> Matched with society bank account. Flat balance immediately credited to zero.
                          </span>
                        </li>
                      </ol>
                    </div>
                  </div>
                </div>
              </>
            )}

            {/* SUBTAB 2: UPLOAD DEDICATED SCREEN */}
            {residentSubTab === 'upload' && (
              <div className="max-w-2xl mx-auto space-y-6">
                <ScreenshotUploader
                  onUploadComplete={handleUploadComplete}
                  societyUpi={residentData?.society?.upi_id}
                />
                {lastUploadResult && (
                  <ExtractionViewer
                    result={lastUploadResult}
                    onDismiss={() => setLastUploadResult(null)}
                  />
                )}
              </div>
            )}

            {/* SUBTAB 3: PAYMENT HISTORY & LEDGER RECEIPTS */}
            {residentSubTab === 'ledger' && (
              <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm space-y-4">
                <div className="flex items-center justify-between">
                  <div>
                    <h3 className="text-base font-bold text-slate-900">Verified Payment Receipts</h3>
                    <p className="text-xs text-slate-500">Immutable ledger records credited to Flat A-402.</p>
                  </div>
                  <span className="rounded-full bg-emerald-50 px-3 py-1 text-xs font-bold text-emerald-700">
                    {residentData?.ledger?.length || 0} Verified Records
                  </span>
                </div>

                {residentData?.ledger?.length === 0 ? (
                  <div className="text-center py-12 text-slate-400 text-xs">
                    No payment receipts yet. Upload your first payment screenshot to verify your payment.
                  </div>
                ) : (
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 font-semibold uppercase tracking-wider">
                          <th className="pb-3">Payment Date</th>
                          <th className="pb-3">UTR / Ref Number</th>
                          <th className="pb-3">Amount Paid</th>
                          <th className="pb-3">Verification Method</th>
                          <th className="pb-3">Ledger Timestamp</th>
                          <th className="pb-3">Receipt</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {residentData?.ledger?.map((item) => (
                          <tr key={item.id} className="hover:bg-slate-50/50">
                            <td className="py-3.5 font-bold text-slate-900">{item.payment_date}</td>
                            <td className="py-3.5 font-mono text-slate-700">{item.utr}</td>
                            <td className="py-3.5 font-black text-emerald-600">
                              ₹{item.amount_paid?.toLocaleString('en-IN')}
                            </td>
                            <td className="py-3.5 text-slate-500">{item.verification_method}</td>
                            <td className="py-3.5 text-slate-400 font-mono text-[11px]">
                              {new Date(item.posted_at).toLocaleString()}
                            </td>
                            <td className="py-3.5">
                              <span className="inline-flex items-center space-x-1 rounded-full bg-emerald-100 px-2.5 py-0.5 text-[10px] font-bold text-emerald-800">
                                <CheckCircle2 className="h-3 w-3" />
                                <span>Verified Receipt</span>
                              </span>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </div>
            )}

            {/* SUBTAB 4: FLAT PROFILE */}
            {residentSubTab === 'profile' && (
              <div className="max-w-2xl mx-auto rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm space-y-4">
                <h3 className="text-base font-bold text-slate-900">Registered Flat & Member Profile</h3>
                <div className="space-y-3 text-xs divide-y divide-slate-100">
                  <div className="flex justify-between py-2">
                    <span className="text-slate-500">Full Name</span>
                    <span className="font-bold text-slate-900">{residentData?.resident?.name}</span>
                  </div>
                  <div className="flex justify-between py-2">
                    <span className="text-slate-500">Email Address</span>
                    <span className="font-bold text-slate-900">{residentData?.resident?.email}</span>
                  </div>
                  <div className="flex justify-between py-2">
                    <span className="text-slate-500">Society Name</span>
                    <span className="font-bold text-slate-900">{residentData?.society?.name}</span>
                  </div>
                  <div className="flex justify-between py-2">
                    <span className="text-slate-500">Wing & Flat</span>
                    <span className="font-bold text-slate-900">
                      Wing {residentData?.flat?.wing} — Flat {residentData?.flat?.flat_number}
                    </span>
                  </div>
                  <div className="flex justify-between py-2">
                    <span className="text-slate-500">Society UPI VPA</span>
                    <span className="font-mono font-bold text-sky-700">{residentData?.society?.upi_id}</span>
                  </div>
                </div>
              </div>
            )}
          </div>
        ) : (
          /* =================================================================================== */
          /* ADMIN / TREASURER VIEWS                                                             */
          /* =================================================================================== */
          <div className="space-y-6">
            {/* KPI STATS */}
            <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
              <StatCard
                label="Total Expected Billing"
                value={`₹${(adminData?.metrics?.totalBilled || 0).toLocaleString('en-IN')}`}
                subValue={`${adminData?.metrics?.totalFlats || 0} Registered Society Flats`}
                icon={Building2}
                iconColor="text-slate-700"
                iconBg="bg-slate-100"
              />
              <StatCard
                label="Verified Collected"
                value={`₹${(adminData?.metrics?.totalCollected || 0).toLocaleString('en-IN')}`}
                subValue={`${adminData?.metrics?.reconciliationRate || 0}% Settled in Bank`}
                trend={`${adminData?.metrics?.reconciliationRate || 0}%`}
                trendType="positive"
                icon={TrendingUp}
                iconColor="text-emerald-600"
                iconBg="bg-emerald-50"
              />
              <StatCard
                label="Outstanding Dues"
                value={`₹${(adminData?.metrics?.totalOutstanding || 0).toLocaleString('en-IN')}`}
                subValue="Awaiting payment or bank sync"
                trend="Uncollected"
                trendType="negative"
                icon={AlertCircle}
                iconColor="text-rose-600"
                iconBg="bg-rose-50"
              />
              <StatCard
                label="Pending Review Queue"
                value={adminData?.metrics?.pendingReviewsCount || 0}
                subValue="Submissions requiring action"
                trend={
                  (adminData?.metrics?.pendingReviewsCount || 0) > 0
                    ? 'Needs Attention'
                    : 'Clear'
                }
                trendType={
                  (adminData?.metrics?.pendingReviewsCount || 0) > 0 ? 'negative' : 'positive'
                }
                icon={Clock}
                iconColor="text-amber-600"
                iconBg="bg-amber-50"
              />
            </div>

            {/* SUBTAB 1: FINANCIAL OVERVIEW & CHARTS */}
            {adminSubTab === 'overview' && (
              <>
                <div className="grid grid-cols-1 gap-6 lg:grid-cols-12">
                  {/* Monthly Collection Bar Chart (8 cols) */}
                  <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm lg:col-span-8">
                    <div className="flex items-center justify-between mb-4">
                      <div>
                        <h3 className="text-sm font-bold text-slate-900">Monthly Society Maintenance Collection</h3>
                        <p className="text-xs text-slate-500">Expected vs Verified Collected payments (₹ INR)</p>
                      </div>
                      <span className="rounded-full bg-slate-100 px-2.5 py-1 text-xs font-semibold text-slate-700">
                        Q4 2026
                      </span>
                    </div>

                    <div className="h-64 w-full">
                      <ResponsiveContainer width="100%" height="100%">
                        <BarChart data={monthlyData} margin={{ top: 10, right: 10, left: 0, bottom: 0 }}>
                          <CartesianGrid strokeDasharray="3 3" vertical={false} stroke="#e2e8f0" />
                          <XAxis dataKey="name" tick={{ fontSize: 11 }} />
                          <YAxis tick={{ fontSize: 11 }} />
                          <Tooltip formatter={(val: any) => `₹${Number(val || 0).toLocaleString('en-IN')}`} />
                          <Bar dataKey="billed" name="Total Billed" fill="#cbd5e1" radius={[4, 4, 0, 0]} />
                          <Bar dataKey="collected" name="Verified Collected" fill="#0284c7" radius={[4, 4, 0, 0]} />
                        </BarChart>
                      </ResponsiveContainer>
                    </div>
                  </div>

                  {/* Reconciliation Pie Chart (4 cols) */}
                  <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm lg:col-span-4">
                    <h3 className="text-sm font-bold text-slate-900 mb-1">Reconciliation Status</h3>
                    <p className="text-xs text-slate-500 mb-4">Distribution across society units</p>

                    <div className="h-56 w-full flex items-center justify-center">
                      <ResponsiveContainer width="100%" height="100%">
                        <PieChart>
                          <Pie
                            data={pieData}
                            dataKey="value"
                            nameKey="name"
                            cx="50%"
                            cy="50%"
                            innerRadius={50}
                            outerRadius={75}
                            paddingAngle={4}
                          >
                            {pieData.map((entry, index) => (
                              <Cell key={`cell-${index}`} fill={entry.color} />
                            ))}
                          </Pie>
                          <Tooltip />
                        </PieChart>
                      </ResponsiveContainer>
                    </div>

                    <div className="space-y-1.5 text-xs pt-2 border-t border-slate-100">
                      <div className="flex items-center justify-between">
                        <span className="flex items-center space-x-1.5 text-slate-500">
                          <span className="h-2 w-2 rounded-full bg-emerald-500" />
                          <span>Verified</span>
                        </span>
                        <span className="font-bold text-slate-900">{adminData?.metrics?.verifiedCount || 0}</span>
                      </div>
                      <div className="flex items-center justify-between">
                        <span className="flex items-center space-x-1.5 text-slate-500">
                          <span className="h-2 w-2 rounded-full bg-amber-500" />
                          <span>Pending Review</span>
                        </span>
                        <span className="font-bold text-slate-900">{adminData?.metrics?.pendingReviewsCount || 0}</span>
                      </div>
                    </div>
                  </div>
                </div>

                {/* Recent submissions table */}
                <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm space-y-4">
                  <div className="flex items-center justify-between">
                    <div>
                      <h3 className="text-base font-bold text-slate-900">Recent Payment Submissions Stream</h3>
                      <p className="text-xs text-slate-500">Incoming resident screenshot claims</p>
                    </div>
                    <button
                      onClick={() => setAdminSubTab('queue')}
                      className="text-xs font-bold text-indigo-600 hover:text-indigo-800"
                    >
                      Open Full Review Queue &rarr;
                    </button>
                  </div>

                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 font-semibold uppercase tracking-wider">
                          <th className="pb-3">Flat</th>
                          <th className="pb-3">Resident</th>
                          <th className="pb-3">Extracted UTR</th>
                          <th className="pb-3">Amount</th>
                          <th className="pb-3">Status</th>
                          <th className="pb-3">Action</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {adminData?.submissions?.slice(0, 5).map((sub) => (
                          <tr key={sub.id} className="hover:bg-slate-50/50">
                            <td className="py-3 font-bold text-slate-900">{sub.flat_label}</td>
                            <td className="py-3 text-slate-700">{sub.resident_name}</td>
                            <td className="py-3 font-mono text-slate-600">{sub.extracted_utr || 'Unreadable'}</td>
                            <td className="py-3 font-extrabold text-slate-900">₹{sub.extracted_amount || 0}</td>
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
                            <td className="py-3">
                              <button
                                onClick={() => setInspectingSubmission(sub)}
                                className="flex items-center space-x-1 rounded-lg bg-slate-100 px-2.5 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-200"
                              >
                                <Eye className="h-3 w-3" />
                                <span>Inspect</span>
                              </button>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>
              </>
            )}

            {/* SUBTAB 2: VERIFICATION QUEUE */}
            {adminSubTab === 'queue' && (
              <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm space-y-4">
                <div className="flex flex-col sm:flex-row sm:items-center sm:justify-between gap-3">
                  <div>
                    <h3 className="text-base font-bold text-slate-900">Payment Verification & Audit Queue</h3>
                    <p className="text-xs text-slate-500">
                      Audit claimed screenshots against society bank transactions.
                    </p>
                  </div>

                  {/* Filter chips */}
                  <div className="flex items-center space-x-2 text-xs">
                    <button
                      onClick={() => setStatusFilter('all')}
                      className={`rounded-lg px-2.5 py-1 font-semibold ${
                        statusFilter === 'all' ? 'bg-slate-900 text-white' : 'bg-slate-100 text-slate-600'
                      }`}
                    >
                      All
                    </button>
                    <button
                      onClick={() => setStatusFilter('pending_review')}
                      className={`rounded-lg px-2.5 py-1 font-semibold ${
                        statusFilter === 'pending_review' ? 'bg-amber-600 text-white' : 'bg-slate-100 text-slate-600'
                      }`}
                    >
                      Pending Review
                    </button>
                    <button
                      onClick={() => setStatusFilter('verified')}
                      className={`rounded-lg px-2.5 py-1 font-semibold ${
                        statusFilter === 'verified' ? 'bg-emerald-600 text-white' : 'bg-slate-100 text-slate-600'
                      }`}
                    >
                      Verified
                    </button>
                  </div>
                </div>

                <div className="overflow-x-auto">
                  <table className="w-full text-left text-xs">
                    <thead>
                      <tr className="border-b border-slate-200 text-slate-400 font-semibold uppercase tracking-wider">
                        <th className="pb-3">Flat</th>
                        <th className="pb-3">Resident</th>
                        <th className="pb-3">Extracted UTR</th>
                        <th className="pb-3">Claimed Amount</th>
                        <th className="pb-3">Date</th>
                        <th className="pb-3">Status</th>
                        <th className="pb-3">Review Notes</th>
                        <th className="pb-3">Action</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      {adminData?.submissions
                        ?.filter((s) => (statusFilter === 'all' ? true : s.status === statusFilter))
                        .map((sub) => (
                          <tr key={sub.id} className="hover:bg-slate-50/50">
                            <td className="py-3 font-bold text-slate-900">{sub.flat_label}</td>
                            <td className="py-3 text-slate-700">{sub.resident_name}</td>
                            <td className="py-3 font-mono text-slate-600">{sub.extracted_utr || 'Unreadable'}</td>
                            <td className="py-3 font-extrabold text-slate-900">₹{sub.extracted_amount || 0}</td>
                            <td className="py-3 text-slate-500">{sub.extracted_date || 'N/A'}</td>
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
                              <div className="flex items-center space-x-1.5">
                                <button
                                  onClick={() => setInspectingSubmission(sub)}
                                  className="rounded bg-slate-100 px-2 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-200"
                                >
                                  Inspect
                                </button>
                                {sub.status === 'pending_review' && (
                                  <>
                                    <button
                                      onClick={() => handleReviewAction(sub.id, 'approve')}
                                      className="rounded bg-emerald-600 px-2 py-1 text-[11px] font-semibold text-white hover:bg-emerald-700"
                                    >
                                      Approve
                                    </button>
                                    <button
                                      onClick={() => handleReviewAction(sub.id, 'reject')}
                                      className="rounded bg-rose-600 px-2 py-1 text-[11px] font-semibold text-white hover:bg-rose-700"
                                    >
                                      Reject
                                    </button>
                                  </>
                                )}
                              </div>
                            </td>
                          </tr>
                        ))}
                    </tbody>
                  </table>
                </div>
              </div>
            )}

            {/* SUBTAB 3: BANK FEED & CSV IMPORTER */}
            {adminSubTab === 'bank_feed' && (
              <div className="space-y-6">
                {/* CSV Importer */}
                <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm space-y-4">
                  <div className="flex items-center justify-between">
                    <div>
                      <h3 className="text-base font-bold text-slate-900">
                        Import Society Bank Statement (CSV)
                      </h3>
                      <p className="text-xs text-slate-500">
                        Upload or paste standard HDFC, ICICI, SBI, or Axis Bank CSV statement feeds.
                      </p>
                    </div>
                    <button
                      onClick={() =>
                        setCsvText(
                          `Date,Reference No,Description,Credit\n19/11/2026,TXN_BANK_101,UPI/Kavita Nair Flat 101/CR,3000.00\n19/11/2026,TXN_BANK_202,UPI/Sanjay Patel Flat 202/CR,3000.00`
                        )
                      }
                      className="rounded-lg border border-slate-200 bg-slate-50 px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-100"
                    >
                      Load Sample Statement
                    </button>
                  </div>

                  <textarea
                    rows={4}
                    value={csvText}
                    onChange={(e) => setCsvText(e.target.value)}
                    placeholder="Date,Reference No,Description,Credit..."
                    className="w-full rounded-xl border border-slate-300 p-3 font-mono text-xs focus:border-indigo-500 focus:outline-none"
                  />

                  <div className="flex items-center justify-between">
                    <span className="text-xs text-emerald-600 font-bold">{csvStatus}</span>
                    <button
                      onClick={handleCsvImport}
                      disabled={importingCsv}
                      className="flex items-center space-x-1.5 rounded-xl bg-indigo-600 px-4 py-2 text-xs font-bold text-white shadow-sm hover:bg-indigo-700 disabled:opacity-50 transition"
                    >
                      {importingCsv && <RefreshCw className="h-3.5 w-3.5 animate-spin" />}
                      <span>Sync Bank Feed</span>
                    </button>
                  </div>
                </div>

                {/* Bank Transactions Table */}
                <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm space-y-4">
                  <h3 className="text-base font-bold text-slate-900">
                    Trusted Bank Account Inflow Feed ({adminData?.bankTransactions?.length || 0})
                  </h3>
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 font-semibold uppercase tracking-wider">
                          <th className="pb-3">Value Date</th>
                          <th className="pb-3">Bank UTR</th>
                          <th className="pb-3">Credit Amount</th>
                          <th className="pb-3">Narration / Payer</th>
                          <th className="pb-3">Ledger Status</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {adminData?.bankTransactions?.map((bt) => (
                          <tr key={bt.id} className="hover:bg-slate-50/50">
                            <td className="py-3 font-medium text-slate-900">{bt.transaction_date}</td>
                            <td className="py-3 font-mono text-slate-700">{bt.utr}</td>
                            <td className="py-3 font-black text-slate-900">
                              ₹{bt.amount?.toLocaleString('en-IN')}
                            </td>
                            <td className="py-3 text-slate-500">{bt.payer_name || bt.raw_narration}</td>
                            <td className="py-3">
                              {bt.is_credited ? (
                                <span className="inline-flex items-center space-x-1 rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-800">
                                  <Check className="h-3 w-3" />
                                  <span>Credited to Flat</span>
                                </span>
                              ) : (
                                <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[10px] font-bold text-slate-600">
                                  Uncredited / Awaiting Claim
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

            {/* SUBTAB 4: FLAT-WISE LEDGERS */}
            {adminSubTab === 'flats' && (
              <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm space-y-4">
                <h3 className="text-base font-bold text-slate-900">
                  Society Unit-Wise Financial Ledger & Dues
                </h3>
                <div className="overflow-x-auto">
                  <table className="w-full text-left text-xs">
                    <thead>
                      <tr className="border-b border-slate-200 text-slate-400 font-semibold uppercase tracking-wider">
                        <th className="pb-3">Unit / Flat</th>
                        <th className="pb-3">Registered Member</th>
                        <th className="pb-3">Monthly Dues</th>
                        <th className="pb-3">Current Balance</th>
                        <th className="pb-3">Status</th>
                      </tr>
                    </thead>
                    <tbody className="divide-y divide-slate-100">
                      <tr className="hover:bg-slate-50/50">
                        <td className="py-3 font-bold text-slate-900">A-101</td>
                        <td className="py-3 text-slate-700">Amit Verma</td>
                        <td className="py-3">₹3,000</td>
                        <td className="py-3 font-bold text-emerald-600">₹0 (Paid)</td>
                        <td className="py-3">
                          <span className="rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-800">
                            Clear
                          </span>
                        </td>
                      </tr>
                      <tr className="hover:bg-slate-50/50">
                        <td className="py-3 font-bold text-slate-900">A-102</td>
                        <td className="py-3 text-slate-700">Priya Shah</td>
                        <td className="py-3">₹3,000</td>
                        <td className="py-3 font-bold text-rose-600">₹3,000</td>
                        <td className="py-3">
                          <span className="rounded-full bg-rose-100 px-2 py-0.5 text-[10px] font-bold text-rose-800">
                            Unpaid
                          </span>
                        </td>
                      </tr>
                      <tr className="hover:bg-slate-50/50">
                        <td className="py-3 font-bold text-slate-900">A-201</td>
                        <td className="py-3 text-slate-700">Anand Rao</td>
                        <td className="py-3">₹3,500</td>
                        <td className="py-3 font-bold text-rose-600">₹3,500</td>
                        <td className="py-3">
                          <span className="rounded-full bg-rose-100 px-2 py-0.5 text-[10px] font-bold text-rose-800">
                            Unpaid
                          </span>
                        </td>
                      </tr>
                      <tr className="hover:bg-slate-50/50">
                        <td className="py-3 font-bold text-slate-900">A-402</td>
                        <td className="py-3 text-slate-700">{residentData?.resident?.name || 'Rahul Sharma'}</td>
                        <td className="py-3">₹3,000</td>
                        <td className="py-3 font-bold text-slate-900">
                          ₹{residentData?.flat?.outstanding_balance?.toLocaleString('en-IN') || '0'}
                        </td>
                        <td className="py-3">
                          <span
                            className={`rounded-full px-2 py-0.5 text-[10px] font-bold ${
                              residentData?.flat?.outstanding_balance === 0
                                ? 'bg-emerald-100 text-emerald-800'
                                : 'bg-rose-100 text-rose-800'
                            }`}
                          >
                            {residentData?.flat?.outstanding_balance === 0 ? 'Clear' : 'Pending'}
                          </span>
                        </td>
                      </tr>
                    </tbody>
                  </table>
                </div>
              </div>
            )}
          </div>
        )}
      </div>

      {/* Screenshot Inspection Modal */}
      <ScreenshotModal
        isOpen={Boolean(inspectingSubmission)}
        onClose={() => setInspectingSubmission(null)}
        submission={inspectingSubmission}
      />
    </div>
  );
}
