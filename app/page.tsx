'use client';

import React, { useState, useEffect, useCallback, useRef } from 'react';
import {
  Building2,
  CreditCard,
  FileCheck2,
  TrendingUp,
  AlertCircle,
  Clock,
  CheckCircle2,
  FileText,
  IndianRupee,
  Eye,
  RefreshCw,
  UploadCloud,
  Check,
  ShieldAlert,
  KeyRound,
  X,
} from 'lucide-react';

import { Navbar } from '@/components/layout/Navbar';
import { StatCard } from '@/components/dashboard/StatCard';
import { ScreenshotUploader } from '@/components/payments/ScreenshotUploader';
import { ExtractionViewer } from '@/components/payments/ExtractionViewer';
import { ScreenshotModal } from '@/components/modals/ScreenshotModal';
import { AuthScreen } from '@/components/auth/AuthScreen';
import { OnboardingScreen } from '@/components/auth/OnboardingScreen';
import { PearlLoadingScreen } from '@/components/auth/PearlLoadingScreen';
import { SocietyRegistrationScreen } from '@/components/auth/SocietyRegistrationScreen';
import { formatInrAmount, formatOptionalText } from '@/lib/format';
import {
  AdminDashboardData,
  AdminFlatSummary,
  ApiError,
  AuditLogRecord,
  BankImportRecord,
  BankTransactionRecord,
  CurrentUser,
  DecisionRecord,
  InvoiceRecord,
  JoinRequestItem,
  LedgerRecord,
  MembershipInfo,
  MembershipListItem,
  NotificationRecord,
  ResidentDashboardData,
  SocietyTransparencyLedgerRecord,
  SubmissionRecord,
  UploadSubmissionResponse,
  approveJoinRequest,
  approveSubmission,
  assignTreasurer,
  changeAdminPassword,
  confirmBankImport,
  createBill,
  deleteBankTransaction,
  fetchAdminAuditLogs,
  fetchAdminDashboard,
  fetchAdminDecisions,
  fetchAdminFlatsSummary,
  fetchAdminInvoices,
  fetchAdminJoinRequests,
  fetchAdminLedger,
  fetchAdminMemberships,
  fetchAdminSubmissions,
  fetchBankStatements,
  fetchBankTransactions,
  fetchCurrentUser,
  fetchNotifications,
  fetchResidentDashboard,
  fetchResidentLedger,
  fetchResidentSocietyLedger,
  fetchResidentSubmissions,
  generateMonthlyInvoices,
  importBankStatement,
  logout,
  manualSettleInvoice,
  markAllNotificationsRead,
  markNotificationRead,
  previewBill,
  previewReminder,
  rejectJoinRequest,
  rejectSubmission,
  sendReminder,
  setAccessToken,
  setOnSessionExpired,
  setOrChangeResidentPassword,
  tryRefreshAccessToken,
  updateBankTransaction,
} from '@/lib/api-client';

export default function PearlSocietyHome() {
  const [booting, setBooting] = useState(true);
  const [inviteToken, setInviteToken] = useState<string | null>(null);
  const [user, setUser] = useState<CurrentUser | null>(null);
  const [sessionExpiredMsg, setSessionExpiredMsg] = useState<string | null>(null);
  const [selectedMembershipId, setSelectedMembershipId] = useState<number | null>(null);

  const [notifications, setNotifications] = useState<NotificationRecord[]>([]);
  const [loadingData, setLoadingData] = useState(false);
  const [dataError, setDataError] = useState<string | null>(null);

  // Resident state
  const [residentTab, setResidentTab] = useState<'overview' | 'upload' | 'submissions' | 'ledger' | 'society_ledger'>('overview');
  const [residentDashboard, setResidentDashboard] = useState<ResidentDashboardData | null>(null);
  const [residentSubmissions, setResidentSubmissions] = useState<SubmissionRecord[]>([]);
  const [residentLedger, setResidentLedger] = useState<LedgerRecord[]>([]);
  const [societyTransparencyLedger, setSocietyTransparencyLedger] = useState<SocietyTransparencyLedgerRecord[]>([]);
  const [lastUploadResult, setLastUploadResult] = useState<UploadSubmissionResponse | null>(null);

  // Admin / Treasurer state
  const [adminTab, setAdminTab] = useState<'overview' | 'queue' | 'bank_feed' | 'flats' | 'members' | 'audit'>('overview');
  const [adminDashboard, setAdminDashboard] = useState<AdminDashboardData | null>(null);
  const [adminSubmissions, setAdminSubmissions] = useState<SubmissionRecord[]>([]);
  const [statusFilter, setStatusFilter] = useState<string>('all');
  const [bankImports, setBankImports] = useState<BankImportRecord[]>([]);
  const [bankTransactions, setBankTransactions] = useState<BankTransactionRecord[]>([]);
  const [eligibleUnconsumedBankTxs, setEligibleUnconsumedBankTxs] = useState<BankTransactionRecord[]>([]);
  const [bankTxLoadStatus, setBankTxLoadStatus] = useState<'idle' | 'loading' | 'loaded' | 'error'>('idle');
  const [bankTxLoadError, setBankTxLoadError] = useState<string | null>(null);
  const [editingBankTx, setEditingBankTx] = useState<BankTransactionRecord | null>(null);
  const [editTxUtr, setEditTxUtr] = useState('');
  const [editTxAmount, setEditTxAmount] = useState('');
  const [editTxDate, setEditTxDate] = useState('');
  const [editTxPayer, setEditTxPayer] = useState('');
  const [flatsSummary, setFlatsSummary] = useState<AdminFlatSummary[]>([]);
  const [adminInvoices, setAdminInvoices] = useState<InvoiceRecord[]>([]);
  const [selectedAdminFlatId, setSelectedAdminFlatId] = useState<number | 'all'>('all');
  const [adminLedger, setAdminLedger] = useState<LedgerRecord[]>([]);
  const [joinRequests, setJoinRequests] = useState<JoinRequestItem[]>([]);
  const [membershipsList, setMembershipsList] = useState<MembershipListItem[]>([]);
  const [decisions, setDecisions] = useState<DecisionRecord[]>([]);
  const [auditLogs, setAuditLogs] = useState<AuditLogRecord[]>([]);

  // Bank import & invoice generation forms
  const [bankFile, setBankFile] = useState<File | null>(null);
  const [importingBank, setImportingBank] = useState(false);
  const [bankImportFeedback, setBankImportFeedback] = useState<string | null>(null);
  const bankFeedbackRef = useRef<HTMLDivElement>(null);

  // Resident optional password setup/change state
  const [resCurPwd, setResCurPwd] = useState('');
  const [resNewPwd, setResNewPwd] = useState('');
  const [resPwdFeedback, setResPwdFeedback] = useState<string | null>(null);
  const [savingResPwd, setSavingResPwd] = useState(false);
  const [billingPeriod, setBillingPeriod] = useState(() => new Date().toISOString().slice(0, 7));
  const [dueDate, setDueDate] = useState(() => new Date(Date.now() + 15 * 86400000).toISOString().slice(0, 10));
  const [invoiceFeedback, setInvoiceFeedback] = useState<string | null>(null);

  // Admin forced password change state
  const [currentPwd, setCurrentPwd] = useState('');
  const [newPwd, setNewPwd] = useState('');
  const [pwdError, setPwdError] = useState<string | null>(null);
  const [changingPwd, setChangingPwd] = useState(false);

  // Modal inspection
  const [inspectingSubmission, setInspectingSubmission] = useState<SubmissionRecord | null>(null);

  // Separate bill creation state
  const [billTitle, setBillTitle] = useState('');
  const [billCategory, setBillCategory] = useState('water');
  const [billDesc, setBillDesc] = useState('');
  const [billAmount, setBillAmount] = useState('');
  const [billDueDate, setBillDueDate] = useState(() => new Date(Date.now() + 15 * 86400000).toISOString().slice(0, 10));
  const [billApplicability, setBillApplicability] = useState<'single_flat' | 'all_active_flats'>('all_active_flats');
  const [billFlatId, setBillFlatId] = useState<number | ''>('');
  const [billIdemKey, setBillIdemKey] = useState(() => `bill-${Date.now()}`);
  const [billPreview, setBillPreview] = useState<{ affected_flats_count: number; total_amount: number } | null>(null);
  const [billFeedback, setBillFeedback] = useState<string | null>(null);
  const [billError, setBillError] = useState<string | null>(null);

  // Manual settlement modal state
  const [settlingInvoice, setSettlingInvoice] = useState<InvoiceRecord | null>(null);
  const [settleAmount, setSettleAmount] = useState('');
  const [settleMethod, setSettleMethod] = useState('cash');
  const [settleRef, setSettleRef] = useState('');
  const [settleReason, setSettleReason] = useState('');
  const [settleError, setSettleError] = useState<string | null>(null);
  const [settling, setSettling] = useState(false);

  // Payment reminder modal state
  const [reminderFlatId, setReminderFlatId] = useState<number | null>(null);
  const [reminderInvoiceIds, setReminderInvoiceIds] = useState<number[]>([]);
  const [reminderCustomMsg, setReminderCustomMsg] = useState('');
  const [reminderPreviewData, setReminderPreviewData] = useState<{
    unit_number: string;
    resident_name: string;
    resident_has_email: boolean;
    recipient_masked_email: string | null;
    total_balance: number;
    message_preview: string;
    email_provider_configured: boolean;
  } | null>(null);
  const [reminderError, setReminderError] = useState<string | null>(null);
  const [reminderFeedback, setReminderFeedback] = useState<string | null>(null);
  const [sendingReminder, setSendingReminder] = useState(false);

  const activeMemberships: MembershipInfo[] = (user?.memberships || []).filter((m) => m.status === 'active');
  const activeMembership =
    activeMemberships.find((m) => m.membership_id === selectedMembershipId) || activeMemberships[0] || null;

  useEffect(() => {
    if (typeof window !== 'undefined') {
      const params = new URLSearchParams(window.location.search);
      const token = params.get('invite');
      if (token && token.trim()) {
        setInviteToken(token.trim());
      }
    }
    setOnSessionExpired(() => {
      setUser(null);
      setAccessToken(null);
      setSessionExpiredMsg('Your session expired. Please sign in again with your email OTP.');
    });
    return () => setOnSessionExpired(null);
  }, []);

  const refreshProfile = useCallback(async () => {
    const profile = await fetchCurrentUser();
    setUser(profile);
    const notifPage = await fetchNotifications().catch(() => ({ items: [], pagination: { page: 1, page_size: 15, total_items: 0, total_pages: 0 } }));
    setNotifications(notifPage.items);
  }, []);

  useEffect(() => {
    (async () => {
      setBooting(true);
      try {
        const token = await tryRefreshAccessToken();
        if (token) {
          await refreshProfile();
        }
      } catch {
        setAccessToken(null);
        setUser(null);
      } finally {
        await new Promise((resolve) => window.setTimeout(resolve, 3680));
        setBooting(false);
      }
    })();
  }, [refreshProfile]);

  const loadWorkspaceData = useCallback(async () => {
    if (!activeMembership) return;
    const societyId = activeMembership.society_id;
    setLoadingData(true);
    setDataError(null);

    try {
      const notifPromise = fetchNotifications().then((r) => setNotifications(r.items)).catch(() => {});
      if (activeMembership.role === 'resident') {
        const [dash, subs, ledger] = await Promise.all([
          fetchResidentDashboard(societyId),
          fetchResidentSubmissions(societyId),
          fetchResidentLedger(societyId),
          notifPromise,
        ]);
        setResidentDashboard(dash);
        setResidentSubmissions(subs.items);
        setResidentLedger(ledger.items);
        if (dash.society?.resident_society_ledger_enabled) {
          fetchResidentSocietyLedger(societyId)
            .then((r) => setSocietyTransparencyLedger(r.items))
            .catch(() => setSocietyTransparencyLedger([]));
        } else {
          setSocietyTransparencyLedger([]);
        }
      } else {
        const isFullAdmin = activeMembership.role === 'admin';
        setBankTxLoadStatus('loading');
        setBankTxLoadError(null);
        const eligibleTxsPromise = fetchBankTransactions(societyId, {
          isConsumed: false,
          isConfirmed: true,
          pageSize: 100,
        })
          .then((eligibleTxs) => {
            setEligibleUnconsumedBankTxs(eligibleTxs.items);
            setBankTxLoadStatus('loaded');
          })
          .catch((err) => {
            setEligibleUnconsumedBankTxs([]);
            setBankTxLoadStatus('error');
            setBankTxLoadError(
              err instanceof ApiError ? err.message : 'Failed to load confirmed bank transactions',
            );
          });

        const [dash, subs, imports, bankTxs, flats, invs, ledger, decs, audits, joins, members] = await Promise.all([
          fetchAdminDashboard(societyId),
          fetchAdminSubmissions(societyId, statusFilter),
          fetchBankStatements(societyId),
          fetchBankTransactions(societyId),
          fetchAdminFlatsSummary(societyId),
          fetchAdminInvoices(societyId, { pageSize: 100 }),
          fetchAdminLedger(societyId),
          fetchAdminDecisions(societyId),
          fetchAdminAuditLogs(societyId),
          isFullAdmin ? fetchAdminJoinRequests(societyId) : Promise.resolve([]),
          isFullAdmin ? fetchAdminMemberships(societyId) : Promise.resolve([]),
          notifPromise,
        ]);
        await eligibleTxsPromise;
        setAdminDashboard(dash);
        setAdminSubmissions(subs.items);
        setBankImports(imports.items);
        setBankTransactions(bankTxs.items);
        setFlatsSummary(flats);
        setAdminInvoices(invs.items);
        setAdminLedger(ledger.items);
        setDecisions(decs.items);
        setAuditLogs(audits.items);
        setJoinRequests(joins);
        setMembershipsList(members);
      }
    } catch (err) {
      setDataError(err instanceof ApiError ? err.message : 'Failed to load society data from backend');
    } finally {
      setLoadingData(false);
    }
  }, [activeMembership, statusFilter]);

  useEffect(() => {
    if (!bankImportFeedback) return;
    const onPointerDown = (e: PointerEvent) => {
      if (bankFeedbackRef.current && !bankFeedbackRef.current.contains(e.target as Node)) {
        setBankImportFeedback(null);
      }
    };
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setBankImportFeedback(null);
      }
    };
    document.addEventListener('pointerdown', onPointerDown);
    document.addEventListener('keydown', onKeyDown);
    return () => {
      document.removeEventListener('pointerdown', onPointerDown);
      document.removeEventListener('keydown', onKeyDown);
    };
  }, [bankImportFeedback]);

  useEffect(() => {
    if (activeMembership) {
      loadWorkspaceData();
    }
  }, [activeMembership, loadWorkspaceData]);

  const handleLogout = async () => {
    await logout();
    setUser(null);
    setSelectedMembershipId(null);
    setResidentDashboard(null);
    setAdminDashboard(null);
  };

  const handleBankImport = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!activeMembership || !bankFile) return;
    setImportingBank(true);
    setBankImportFeedback(null);
    try {
      const res = await importBankStatement(activeMembership.society_id, bankFile);
      const docLabel = res.document_type === 'transaction_receipt' ? 'Transaction Receipt' : 'Bank Statement';
      const aiNote = res.gemini_called
        ? ` [AI: ${res.gemini_model || 'gemini'} • ${res.gemini_status || 'unknown'}${res.gemini_error_category ? ` (${res.gemini_error_category})` : ''} • ${res.gemini_extracted_rows ?? 0} row(s)]`
        : '';
      const circularNote = res.circular_proof_warning
        ? ' CIRCULAR EVIDENCE WARNING: This file matches a resident payment proof — verify independently against your bank account before confirming.'
        : '';
      const warnSuffix = res.warnings && res.warnings.length > 0 ? ` Warning: ${res.warnings[0]}` : '';
      if (res.ai_unavailable) {
        setBankImportFeedback(
          `AI extraction unavailable${aiNote} (${res.warnings?.[0] || 'try CSV/XLSX/text PDF or manual entry'}).`
        );
      } else if (res.awaiting_confirmation) {
        setBankImportFeedback(
          `${docLabel} processed (${res.total_rows_parsed} parsed): ${res.transactions_imported} candidate row(s) staged as Needs Admin Review, ${res.duplicates_skipped} duplicate(s), ${res.rows_skipped ?? 0} skipped, ${res.rows_failed} failed.${aiNote}${circularNote} Review rows below and click "Confirm Import & Match".${warnSuffix}`
        );
      } else {
        setBankImportFeedback(
          `${docLabel} processed: 0 new candidates (${res.duplicates_skipped} duplicate(s), ${res.rows_skipped ?? 0} skipped, ${res.rows_failed} failed).${aiNote}${warnSuffix}`
        );
      }
      setBankFile(null);
      await loadWorkspaceData();
    } catch (err) {
      setBankImportFeedback(`Error: ${err instanceof ApiError ? err.message : 'Import failed'}`);
    } finally {
      setImportingBank(false);
    }
  };

  const handleGenerateInvoices = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!activeMembership) return;
    setInvoiceFeedback(null);
    try {
      const res = await generateMonthlyInvoices(activeMembership.society_id, {
        billing_period: billingPeriod,
        due_date: dueDate,
      });
      setInvoiceFeedback(
        `Period ${res.billing_period}: created ${res.created_count} invoice(s), skipped ${res.skipped_existing_count} existing.`
      );
      await loadWorkspaceData();
    } catch (err) {
      setInvoiceFeedback(`Error: ${err instanceof ApiError ? err.message : 'Invoice generation failed'}`);
    }
  };

  const handlePreviewBill = async () => {
    if (!activeMembership) return;
    setBillError(null);
    setBillFeedback(null);
    const amt = Number(billAmount);
    if (!billTitle.trim() || !Number.isFinite(amt) || amt <= 0) {
      setBillError('Enter a bill title and positive amount.');
      return;
    }
    try {
      const prev = await previewBill(activeMembership.society_id, {
        title: billTitle.trim(),
        category: billCategory,
        amount: amt,
        due_date: billDueDate,
        applicability: billApplicability,
        flat_id: billApplicability === 'single_flat' && billFlatId !== '' ? Number(billFlatId) : undefined,
      });
      setBillPreview({ affected_flats_count: prev.affected_flats_count, total_amount: prev.total_amount });
    } catch (err) {
      setBillError(err instanceof ApiError ? err.message : 'Failed to preview bill');
    }
  };

  const handleCreateBill = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!activeMembership) return;
    setBillError(null);
    setBillFeedback(null);
    const amt = Number(billAmount);
    if (!billTitle.trim() || !Number.isFinite(amt) || amt <= 0) {
      setBillError('Enter a bill title and positive amount.');
      return;
    }
    try {
      const res = await createBill(activeMembership.society_id, {
        title: billTitle.trim(),
        category: billCategory,
        description: billDesc.trim() || undefined,
        amount: amt,
        due_date: billDueDate,
        applicability: billApplicability,
        flat_id: billApplicability === 'single_flat' && billFlatId !== '' ? Number(billFlatId) : undefined,
        idempotency_key: billIdemKey,
      });
      setBillFeedback(`Created bill "${res.title}" (${res.billing_period}) for ${res.flats_billed_count} flat(s), total ₹${Number(res.total_amount).toLocaleString('en-IN')}.`);
      setBillTitle('');
      setBillDesc('');
      setBillAmount('');
      setBillPreview(null);
      setBillIdemKey(`bill-${Date.now()}`);
      await loadWorkspaceData();
    } catch (err) {
      setBillError(err instanceof ApiError ? err.message : 'Failed to create bill');
    }
  };

  const handleManualSettle = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!activeMembership || !settlingInvoice) return;
    setSettleError(null);
    const amt = Number(settleAmount);
    if (!Number.isFinite(amt) || amt <= 0) {
      setSettleError('Settlement amount must be positive.');
      return;
    }
    if (!settleRef.trim() || !settleReason.trim()) {
      setSettleError('Reference number and reason are required.');
      return;
    }
    setSettling(true);
    try {
      await manualSettleInvoice(activeMembership.society_id, settlingInvoice.id, {
        amount: amt,
        payment_method: settleMethod,
        reference_number: settleRef.trim(),
        reason: settleReason.trim(),
        idempotency_key: `settle-${settlingInvoice.id}-${amt}-${settleRef.trim()}`,
      });
      setSettlingInvoice(null);
      setSettleAmount('');
      setSettleRef('');
      setSettleReason('');
      await loadWorkspaceData();
    } catch (err) {
      setSettleError(err instanceof ApiError ? err.message : 'Manual settlement failed');
    } finally {
      setSettling(false);
    }
  };

  const handleOpenReminder = async (flatId: number, customMsg = '') => {
    if (!activeMembership) return;
    setReminderError(null);
    setReminderFeedback(null);
    const openInvIds = adminInvoices
      .filter((inv) => inv.flat_id === flatId && Number(inv.balance_amount) > 0 && inv.status !== 'cancelled')
      .map((inv) => inv.id);
    if (openInvIds.length === 0) {
      setReminderError('Selected flat has no unpaid invoices.');
      setReminderFlatId(flatId);
      setReminderInvoiceIds([]);
      setReminderPreviewData(null);
      return;
    }
    setReminderFlatId(flatId);
    setReminderInvoiceIds(openInvIds);
    try {
      const prev = await previewReminder(activeMembership.society_id, {
        flat_id: flatId,
        invoice_ids: openInvIds,
        message: customMsg.trim() || undefined,
      });
      setReminderPreviewData(prev);
    } catch (err) {
      setReminderError(err instanceof ApiError ? err.message : 'Unable to load reminder preview');
      setReminderPreviewData(null);
    }
  };

  const handleSendReminder = async () => {
    if (!activeMembership || !reminderFlatId || reminderInvoiceIds.length === 0) return;
    setSendingReminder(true);
    setReminderError(null);
    try {
      const res = await sendReminder(activeMembership.society_id, {
        flat_id: reminderFlatId,
        invoice_ids: reminderInvoiceIds,
        message: reminderCustomMsg.trim() || undefined,
      });
      setReminderFeedback(`Reminder sent to Flat ${res.unit_number} for ${res.invoice_count} invoice(s).`);
      setReminderFlatId(null);
      setReminderPreviewData(null);
      setReminderCustomMsg('');
      await loadWorkspaceData();
    } catch (err) {
      setReminderError(err instanceof ApiError ? err.message : 'Failed to send reminder');
    } finally {
      setSendingReminder(false);
    }
  };

  if (booting) {
    return <PearlLoadingScreen />;
  }

  if (!user) {
    if (inviteToken) {
      return (
        <SocietyRegistrationScreen
          inviteToken={inviteToken}
          onExit={() => {
            setInviteToken(null);
            if (typeof window !== 'undefined') {
              window.history.replaceState({}, '', window.location.pathname);
            }
          }}
          onAuthenticated={async (session, registeredSocietyId) => {
            setInviteToken(null);
            if (typeof window !== 'undefined') {
              window.history.replaceState({}, '', window.location.pathname);
            }
            setSessionExpiredMsg(null);
            setUser(session.user);
            const matchingAdmin = session.user.memberships.find(
              (m) => m.society_id === registeredSocietyId && m.status === 'active'
            );
            if (matchingAdmin) setSelectedMembershipId(matchingAdmin.membership_id);
            const notifPage = await fetchNotifications().catch(() => ({ items: [] as NotificationRecord[] }));
            setNotifications(notifPage.items);
          }}
        />
      );
    }
    return (
      <AuthScreen
        sessionExpiredMessage={sessionExpiredMsg}
        onAuthenticated={async (session, selectedSocietyId) => {
          setSessionExpiredMsg(null);
          setUser(session.user);
          if (session.portal === 'admin' && selectedSocietyId) {
            const matchingAdmin = session.user.memberships.find(
              (m) =>
                m.society_id === selectedSocietyId &&
                m.status === 'active' &&
                (m.role === 'admin' || m.role === 'treasurer')
            );
            if (matchingAdmin) setSelectedMembershipId(matchingAdmin.membership_id);
          }
          const notifPage = await fetchNotifications().catch(() => ({ items: [] as NotificationRecord[] }));
          setNotifications(notifPage.items);
        }}
      />
    );
  }

  if (!activeMembership) {
    return (
      <OnboardingScreen
        user={user}
        onRefreshProfile={refreshProfile}
        onLogout={handleLogout}
      />
    );
  }

  if (
    (activeMembership.role === 'admin' || activeMembership.role === 'treasurer') &&
    activeMembership.must_change_password
  ) {
    return (
      <div className="min-h-screen bg-slate-50 flex items-center justify-center p-4">
        <form
          onSubmit={async (e) => {
            e.preventDefault();
            setPwdError(null);
            setChangingPwd(true);
            try {
              await changeAdminPassword({
                society_id: activeMembership.society_id,
                current_password: currentPwd,
                new_password: newPwd,
              });
              setCurrentPwd('');
              setNewPwd('');
              await refreshProfile();
            } catch (err) {
              setPwdError(err instanceof ApiError ? err.message : 'Unable to update password');
            } finally {
              setChangingPwd(false);
            }
          }}
          className="w-full max-w-md rounded-3xl border border-slate-200 bg-white p-8 shadow-sm space-y-4"
        >
          <h1 className="text-lg font-extrabold text-slate-900">Change Temporary Admin Password</h1>
          <p className="text-xs text-slate-600">
            A temporary password was provisioned for <strong>{activeMembership.society_name}</strong>. You must set a new password (min 12 characters) before accessing the admin portal.
          </p>
          {pwdError && (
            <div role="alert" className="rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700">
              {pwdError}
            </div>
          )}
          <div>
            <label htmlFor="chg-cur" className="block text-xs font-semibold text-slate-700 mb-1">Current Password</label>
            <input
              id="chg-cur"
              type="password"
              required
              value={currentPwd}
              onChange={(e) => setCurrentPwd(e.target.value)}
              className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
            />
          </div>
          <div>
            <label htmlFor="chg-new" className="block text-xs font-semibold text-slate-700 mb-1">New Password (min 12 chars)</label>
            <input
              id="chg-new"
              type="password"
              required
              minLength={12}
              value={newPwd}
              onChange={(e) => setNewPwd(e.target.value)}
              className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
            />
          </div>
          <div className="flex items-center justify-between pt-2">
            <button type="button" onClick={handleLogout} className="text-xs font-semibold text-slate-500 hover:text-slate-800">
              Sign Out
            </button>
            <button
              type="submit"
              disabled={changingPwd || newPwd.length < 12}
              className="rounded-xl bg-indigo-600 px-5 py-2.5 text-xs font-bold text-white hover:bg-indigo-700 disabled:opacity-50"
            >
              {changingPwd ? 'Updating...' : 'Update Password & Continue'}
            </button>
          </div>
        </form>
      </div>
    );
  }

  const societyId = activeMembership.society_id;
  const isResident = activeMembership.role === 'resident';
  const totalResidentOutstanding = (residentDashboard?.flats || []).reduce(
    (sum, f) => sum + Number(f.outstanding_balance || 0),
    0
  );
  const unconsumedBankTxs = bankTransactions.filter((bt) => !bt.is_consumed);

  return (
    <div className="min-h-screen bg-slate-50/50 text-slate-800">
      <Navbar
        userName={user.full_name}
        memberships={activeMemberships}
        activeMembership={activeMembership}
        onSelectMembership={setSelectedMembershipId}
        societyUpi={isResident ? residentDashboard?.society?.upi_id : adminDashboard?.society?.upi_id}
        notifications={notifications}
        onMarkNotificationRead={async (id) => {
          await markNotificationRead(id);
          setNotifications((prev) => prev.map((n) => (n.id === id ? { ...n, is_read: true } : n)));
        }}
        onMarkAllNotificationsRead={async () => {
          await markAllNotificationsRead();
          setNotifications((prev) => prev.map((n) => ({ ...n, is_read: true })));
        }}
        onLogout={handleLogout}
      />

      <main className="mx-auto max-w-7xl px-4 py-6 sm:px-6 lg:px-8 space-y-6">
        {/* Sub-Navigation */}
        <div className="flex flex-col gap-4 border-b border-slate-200 pb-4 sm:flex-row sm:items-center sm:justify-between">
          <div>
            <h1 className="text-xl font-extrabold text-slate-900 sm:text-2xl">
              {isResident ? 'Resident Maintenance Portal' : 'Society Administration & Reconciliation'}
            </h1>
            <p className="text-xs text-slate-500 mt-0.5">
              {activeMembership.society_name} • Signed in as {user.full_name} ({activeMembership.role})
            </p>
          </div>

          <div className="flex flex-wrap items-center gap-1.5 rounded-xl bg-slate-100 p-1 text-xs font-semibold">
            {isResident ? (
              <>
                {(['overview', 'upload', 'submissions', 'ledger', ...(residentDashboard?.society?.resident_society_ledger_enabled ? ['society_ledger'] as const : [])] as const).map((tab) => (
                  <button
                    key={tab}
                    type="button"
                    onClick={() => setResidentTab(tab)}
                    className={`rounded-lg px-3 py-1.5 capitalize transition ${
                      residentTab === tab ? 'bg-white text-sky-700 shadow-xs' : 'text-slate-600 hover:text-slate-900'
                    }`}
                  >
                    {tab === 'overview' ? 'Overview & Invoices'
                      : tab === 'upload' ? 'Upload Proof'
                      : tab === 'submissions' ? `Submissions (${residentSubmissions.length})`
                      : tab === 'ledger' ? `Verified Ledger (${residentLedger.length})`
                      : 'Society Ledger'}
                  </button>
                ))}
              </>
            ) : (
              <>
                {(['overview', 'queue', 'bank_feed', 'flats', ...(activeMembership.role === 'admin' ? ['members'] as const : []), 'audit'] as const).map((tab) => (
                  <button
                    key={tab}
                    type="button"
                    onClick={() => setAdminTab(tab)}
                    className={`rounded-lg px-3 py-1.5 transition ${
                      adminTab === tab ? 'bg-white text-indigo-700 shadow-xs' : 'text-slate-600 hover:text-slate-900'
                    }`}
                  >
                    {tab === 'overview' ? 'Overview'
                      : tab === 'queue' ? 'Review Queue'
                      : tab === 'bank_feed' ? 'Bank Imports'
                      : tab === 'flats' ? 'Flats & Invoices'
                      : tab === 'members' ? `Members (${joinRequests.length} pending)`
                      : 'Decisions & Audit'}
                  </button>
                ))}
              </>
            )}
          </div>
        </div>

        {dataError && (
          <div role="alert" className="flex items-center justify-between rounded-2xl border border-rose-200 bg-rose-50 p-4 text-xs text-rose-800">
            <div className="flex items-center space-x-2">
              <AlertCircle className="h-4 w-4 shrink-0" />
              <span>{dataError}</span>
            </div>
            <button
              type="button"
              onClick={loadWorkspaceData}
              className="rounded-lg bg-rose-600 px-3 py-1.5 font-bold text-white hover:bg-rose-700"
            >
              Retry
            </button>
          </div>
        )}

        {loadingData ? (
          <div className="flex h-48 flex-col items-center justify-center space-y-2">
            <RefreshCw className="h-7 w-7 animate-spin text-sky-600" />
            <p className="text-xs text-slate-500">Loading live records...</p>
          </div>
        ) : isResident ? (
          /* ================= RESIDENT PORTAL ================= */
          <div className="space-y-6">
            {residentTab === 'overview' && (
              <>
                <div className="rounded-3xl border border-sky-100 bg-gradient-to-br from-sky-500/10 via-indigo-500/5 to-white p-6 flex flex-col gap-4 sm:flex-row sm:items-center sm:justify-between">
                  <div>
                    <h2 className="text-2xl font-black text-slate-900">
                      {totalResidentOutstanding === 0
                        ? 'All Maintenance Dues Settled'
                        : `₹${totalResidentOutstanding.toLocaleString('en-IN')} Total Outstanding`}
                    </h2>
                    <p className="text-xs text-slate-600 mt-1">
                      Balances update only after an admin or treasurer approves a submission backed by a matching bank transaction.
                    </p>
                  </div>
                  <button
                    type="button"
                    onClick={() => setResidentTab('upload')}
                    className="flex items-center space-x-2 rounded-2xl bg-sky-600 px-5 py-3 text-xs font-bold text-white hover:bg-sky-700"
                  >
                    <UploadCloud className="h-4 w-4" />
                    <span>Upload Payment Proof</span>
                  </button>
                </div>

                <div className="grid grid-cols-1 gap-4 sm:grid-cols-3">
                  <StatCard
                    label="Linked Flats"
                    value={residentDashboard?.flats?.map((f) => f.unit_number).join(', ') || 'None'}
                    subValue="Active flat membership"
                    icon={Building2}
                    iconColor="text-sky-600"
                    iconBg="bg-sky-50"
                  />
                  <StatCard
                    label="Open Invoices"
                    value={(residentDashboard?.invoices || []).filter((i) => i.status !== 'paid' && i.status !== 'cancelled').length}
                    subValue="Unpaid or partially paid"
                    icon={FileText}
                    iconColor="text-amber-600"
                    iconBg="bg-amber-50"
                  />
                  <StatCard
                    label="Total Outstanding"
                    value={`₹${totalResidentOutstanding.toLocaleString('en-IN')}`}
                    subValue="Computed from verified invoices"
                    icon={CreditCard}
                    iconColor="text-rose-600"
                    iconBg="bg-rose-50"
                  />
                </div>

                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <h3 className="text-sm font-bold text-slate-900">Maintenance Invoices</h3>
                  {(residentDashboard?.invoices || []).length === 0 ? (
                    <p className="py-8 text-center text-xs text-slate-400">No invoices billed yet for your flat.</p>
                  ) : (
                    <div className="overflow-x-auto">
                      <table className="w-full text-left text-xs">
                        <thead>
                          <tr className="border-b border-slate-200 text-slate-400 uppercase">
                            <th className="pb-2">Flat</th>
                            <th className="pb-2">Period</th>
                            <th className="pb-2">Due Date</th>
                            <th className="pb-2">Total</th>
                            <th className="pb-2">Paid</th>
                            <th className="pb-2">Balance</th>
                            <th className="pb-2">Status</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-slate-100">
                          {residentDashboard?.invoices.map((inv) => {
                            const isNoCharge =
                              inv.display_status === 'no_charge' ||
                              (Number(inv.total_amount) === 0 && Number(inv.balance_amount) === 0 && inv.status !== 'cancelled');
                            return (
                              <tr key={inv.id}>
                                <td className="py-3 font-bold">{inv.unit_number}</td>
                                <td className="py-3">
                                  <div className="font-medium text-slate-900">{inv.title || inv.billing_period}</div>
                                  {inv.category && inv.category !== 'maintenance' && (
                                    <span className="text-[10px] uppercase text-indigo-600 font-semibold">{inv.category}</span>
                                  )}
                                </td>
                                <td className="py-3">{inv.due_date}</td>
                                <td className="py-3">₹{Number(inv.total_amount).toLocaleString('en-IN')}</td>
                                <td className="py-3 text-emerald-700 font-semibold">₹{Number(inv.paid_amount).toLocaleString('en-IN')}</td>
                                <td className="py-3 font-bold">₹{Number(inv.balance_amount).toLocaleString('en-IN')}</td>
                                <td className="py-3">
                                  <span className={`rounded-full px-2 py-0.5 text-[10px] font-bold uppercase ${
                                    isNoCharge ? 'bg-slate-100 text-slate-600' : 'bg-slate-100 text-slate-800'
                                  }`}>
                                    {isNoCharge ? 'No charge' : inv.status}
                                  </span>
                                </td>
                              </tr>
                            );
                          })}
                        </tbody>
                      </table>
                    </div>
                  )}
                </div>

                {/* Optional Resident Password Setup / Change */}
                <form
                  onSubmit={async (e) => {
                    e.preventDefault();
                    setResPwdFeedback(null);
                    if (resNewPwd.length < 8) {
                      setResPwdFeedback('Error: Password must be at least 8 characters.');
                      return;
                    }
                    setSavingResPwd(true);
                    try {
                      const res = await setOrChangeResidentPassword({
                        current_password: user?.has_password ? resCurPwd : undefined,
                        new_password: resNewPwd,
                      });
                      setResCurPwd('');
                      setResNewPwd('');
                      setUser((prev) => (prev ? { ...prev, has_password: true } : prev));
                      setResPwdFeedback(res.message);
                    } catch (err) {
                      setResPwdFeedback(`Error: ${err instanceof ApiError ? err.message : 'Unable to save password'}`);
                    } finally {
                      setSavingResPwd(false);
                    }
                  }}
                  className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3"
                >
                  <div className="flex items-center justify-between">
                    <div className="flex items-center space-x-2">
                      <KeyRound className="h-4 w-4 text-emerald-700" />
                      <h3 className="text-sm font-bold text-slate-900">
                        {user?.has_password ? 'Change Password' : 'Set Resident Password (Optional)'}
                      </h3>
                    </div>
                    <span className="rounded-full bg-slate-100 px-2.5 py-0.5 text-[10px] font-bold uppercase text-slate-600">
                      {user?.has_password ? 'Password Enabled' : 'OTP Only'}
                    </span>
                  </div>
                  <p className="text-xs text-slate-500">
                    Sign in faster with a password while keeping Email OTP available anytime as backup or recovery.
                  </p>
                  <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                    {user?.has_password && (
                      <input
                        type="password"
                        required
                        value={resCurPwd}
                        onChange={(e) => setResCurPwd(e.target.value)}
                        placeholder="Current password"
                        className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                      />
                    )}
                    <input
                      type="password"
                      required
                      minLength={8}
                      value={resNewPwd}
                      onChange={(e) => setResNewPwd(e.target.value)}
                      placeholder="New password (min 8 chars)"
                      className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                    />
                  </div>
                  {resPwdFeedback && (
                    <p className={`text-xs font-semibold ${resPwdFeedback.startsWith('Error:') ? 'text-rose-700' : 'text-emerald-700'}`}>
                      {resPwdFeedback}
                    </p>
                  )}
                  <button
                    type="submit"
                    disabled={savingResPwd}
                    className="rounded-xl bg-[#2f5b4d] px-4 py-2 text-xs font-bold text-white hover:bg-[#1d3a33] disabled:opacity-50"
                  >
                    {savingResPwd ? 'Saving...' : user?.has_password ? 'Update Password' : 'Enable Password Login'}
                  </button>
                </form>
              </>
            )}

            {residentTab === 'upload' && (
              <div className="max-w-2xl mx-auto space-y-6">
                <ScreenshotUploader
                  societyId={societyId}
                  flats={residentDashboard?.flats || []}
                  societyUpi={residentDashboard?.society?.upi_id}
                  onUploadComplete={(result) => {
                    setLastUploadResult(result);
                    loadWorkspaceData();
                  }}
                />
                <ExtractionViewer result={lastUploadResult} onDismiss={() => setLastUploadResult(null)} />
              </div>
            )}

            {residentTab === 'submissions' && (
              <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4">
                <h3 className="text-base font-bold text-slate-900">Your Payment Submissions</h3>
                {residentSubmissions.length === 0 ? (
                  <p className="py-8 text-center text-xs text-slate-400">No payment proofs uploaded yet.</p>
                ) : (
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">ID</th>
                          <th className="pb-2">Flat</th>
                          <th className="pb-2">Extracted UTR</th>
                          <th className="pb-2">Amount</th>
                          <th className="pb-2">Status</th>
                          <th className="pb-2">Notes</th>
                          <th className="pb-2">Proof</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {residentSubmissions.map((sub) => (
                          <tr key={sub.id}>
                            <td className="py-3 font-mono">#{sub.id}</td>
                            <td className="py-3 font-bold">{sub.unit_number || sub.flat_id}</td>
                            <td className="py-3 font-mono">{formatOptionalText(sub.extracted_utr, 'Not extracted')}</td>
                            <td className="py-3 font-bold">
                              {formatInrAmount(sub.extracted_amount, 'Not extracted')}
                            </td>
                            <td className="py-3">
                              <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[10px] font-bold uppercase">
                                {sub.status === 'matched'
                                  ? 'Matched — Awaiting Approval'
                                  : sub.status === 'pending_review'
                                    ? 'Needs Review'
                                    : sub.status === 'approved'
                                      ? 'Approved & Settled'
                                      : sub.status}
                              </span>
                            </td>
                            <td className="py-3 max-w-xs truncate text-slate-500">{sub.review_notes || '—'}</td>
                            <td className="py-3">
                              <button
                                type="button"
                                onClick={() => setInspectingSubmission(sub)}
                                className="inline-flex items-center space-x-1 rounded-lg bg-slate-100 px-2.5 py-1 font-semibold hover:bg-slate-200"
                              >
                                <Eye className="h-3 w-3" />
                                <span>View</span>
                              </button>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </div>
            )}

            {residentTab === 'ledger' && (
              <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4">
                <h3 className="text-base font-bold text-slate-900">Verified Ledger Receipts</h3>
                {residentLedger.length === 0 ? (
                  <p className="py-8 text-center text-xs text-slate-400">No verified ledger entries yet.</p>
                ) : (
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">Flat</th>
                          <th className="pb-2">Payment Date</th>
                          <th className="pb-2">UTR</th>
                          <th className="pb-2">Credited</th>
                          <th className="pb-2">Method</th>
                          <th className="pb-2">Posted</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {residentLedger.map((le) => (
                          <tr key={le.id}>
                            <td className="py-3 font-bold">{le.unit_number}</td>
                            <td className="py-3">{le.payment_date}</td>
                            <td className="py-3 font-mono">{le.normalized_utr}</td>
                            <td className="py-3 font-extrabold text-emerald-700">₹{Number(le.amount_credited).toLocaleString('en-IN')}</td>
                            <td className="py-3 text-slate-500">{le.verification_method}</td>
                            <td className="py-3 text-slate-400">{new Date(le.posted_at).toLocaleString()}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </div>
            )}

            {residentTab === 'society_ledger' && residentDashboard?.society?.resident_society_ledger_enabled && (
              <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4">
                <div>
                  <h3 className="text-base font-bold text-slate-900">Society Transparency Ledger</h3>
                  <p className="text-xs text-slate-500">
                    Privacy-redacted view of settled society payments (no personal details, UTRs, or proofs are exposed).
                  </p>
                </div>
                {societyTransparencyLedger.length === 0 ? (
                  <p className="py-8 text-center text-xs text-slate-400">No settled entries yet.</p>
                ) : (
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">Flat / Unit</th>
                          <th className="pb-2">Billing Period(s)</th>
                          <th className="pb-2">Payment Date</th>
                          <th className="pb-2">Amount</th>
                          <th className="pb-2">Status</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {societyTransparencyLedger.map((row, idx) => (
                          <tr key={`${row.flat_unit}-${row.payment_date}-${idx}`}>
                            <td className="py-3 font-bold">{row.flat_unit}</td>
                            <td className="py-3">{row.billing_periods || '—'}</td>
                            <td className="py-3">{row.payment_date}</td>
                            <td className="py-3 font-bold text-emerald-700">₹{Number(row.amount_credited).toLocaleString('en-IN')}</td>
                            <td className="py-3">
                              <span className="rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold uppercase text-emerald-800">
                                {row.status}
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
          </div>
        ) : (
          /* ================= ADMIN / TREASURER PORTAL ================= */
          <div className="space-y-6">
            {adminTab === 'overview' && (
              <>
                <div className="grid grid-cols-1 gap-4 sm:grid-cols-2 lg:grid-cols-4">
                  <StatCard
                    label="Active Flats"
                    value={adminDashboard?.metrics.total_flats ?? 0}
                    subValue="Society units"
                    icon={Building2}
                    iconColor="text-slate-700"
                    iconBg="bg-slate-100"
                  />
                  <StatCard
                    label="Total Billed"
                    value={`₹${Number(adminDashboard?.metrics.total_billed ?? 0).toLocaleString('en-IN')}`}
                    subValue="Across active invoices"
                    icon={IndianRupee}
                    iconColor="text-sky-600"
                    iconBg="bg-sky-50"
                  />
                  <StatCard
                    label="Verified Collected"
                    value={`₹${Number(adminDashboard?.metrics.total_collected ?? 0).toLocaleString('en-IN')}`}
                    subValue="Bank-backed & approved"
                    icon={TrendingUp}
                    iconColor="text-emerald-600"
                    iconBg="bg-emerald-50"
                  />
                  <StatCard
                    label="Total Outstanding"
                    value={`₹${Number(adminDashboard?.metrics.total_outstanding ?? 0).toLocaleString('en-IN')}`}
                    subValue="Remaining dues"
                    icon={Clock}
                    iconColor="text-rose-600"
                    iconBg="bg-rose-50"
                  />
                </div>

                <div className="flex items-start space-x-2 rounded-2xl border border-indigo-200 bg-indigo-50/60 p-4 text-xs text-indigo-900">
                  <ShieldAlert className="h-4 w-4 shrink-0 mt-0.5 text-indigo-600" />
                  <span>
                    Submissions in <strong>matched</strong> or <strong>pending_review</strong> never affect balances until approved against an unconsumed bank transaction.
                  </span>
                </div>
              </>
            )}

            {adminTab === 'queue' && (
              <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4">
                <div className="flex flex-wrap items-center justify-between gap-3">
                  <h3 className="text-base font-bold text-slate-900">Submission Review Queue</h3>
                  <div className="flex flex-wrap gap-1.5 text-xs">
                    {['all', 'matched', 'pending_review', 'approved', 'rejected', 'duplicate'].map((st) => (
                      <button
                        key={st}
                        type="button"
                        onClick={() => setStatusFilter(st)}
                        className={`rounded-lg px-2.5 py-1 font-semibold ${
                          statusFilter === st ? 'bg-slate-900 text-white' : 'bg-slate-100 text-slate-600'
                        }`}
                      >
                        {st}
                      </button>
                    ))}
                  </div>
                </div>

                {adminSubmissions.length === 0 ? (
                  <p className="py-8 text-center text-xs text-slate-400">No submissions match this filter.</p>
                ) : (
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">ID</th>
                          <th className="pb-2">Flat</th>
                          <th className="pb-2">Resident</th>
                          <th className="pb-2">UTR</th>
                          <th className="pb-2">Amount</th>
                          <th className="pb-2">Status</th>
                          <th className="pb-2">Action</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {adminSubmissions.map((sub) => (
                          <tr key={sub.id}>
                            <td className="py-3 font-mono">#{sub.id}</td>
                            <td className="py-3 font-bold">{sub.unit_number || sub.flat_id}</td>
                            <td className="py-3">{sub.resident_name || '—'}</td>
                            <td className="py-3 font-mono">{formatOptionalText(sub.extracted_utr, 'Not extracted')}</td>
                            <td className="py-3 font-bold">
                              {formatInrAmount(sub.extracted_amount, 'Not extracted')}
                            </td>
                            <td className="py-3">
                              <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[10px] font-bold uppercase">
                                {sub.status === 'matched'
                                  ? 'Matched — Awaiting Approval'
                                  : sub.status === 'pending_review'
                                    ? 'Needs Review'
                                    : sub.status === 'approved'
                                      ? 'Approved & Settled'
                                      : sub.status}
                              </span>
                            </td>
                            <td className="py-3">
                              <button
                                type="button"
                                onClick={() => setInspectingSubmission(sub)}
                                className="inline-flex items-center space-x-1 rounded-lg bg-indigo-50 px-2.5 py-1 font-semibold text-indigo-700 hover:bg-indigo-100"
                              >
                                <Eye className="h-3 w-3" />
                                <span>Inspect / Decide</span>
                              </button>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                )}
              </div>
            )}

            {adminTab === 'bank_feed' && (
              <div className="space-y-6">
                <form onSubmit={handleBankImport} className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4">
                  <h3 className="text-base font-bold text-slate-900">Import Bank Statement or Transaction Record</h3>
                  <p className="text-xs text-slate-500">
                    Supports CSV, Excel (.xlsx), text or scanned PDFs (up to 25 pages), bank screenshots, and single-transaction UPI receipts (PNG/JPEG/WEBP/PDF) up to 10 MB. New rows are staged as Needs Admin Review before matching.
                  </p>
                  <input
                    type="file"
                    accept=".csv,.xlsx,text/csv,application/vnd.openxmlformats-officedocument.spreadsheetml.sheet,application/pdf,image/png,image/jpeg,image/webp"
                    onChange={(e) => setBankFile(e.target.files?.[0] || null)}
                    className="block w-full text-xs text-slate-600"
                  />
                  {bankImportFeedback && (
                    <div
                      ref={bankFeedbackRef}
                      role="status"
                      className="flex items-start justify-between gap-2 rounded-xl border border-indigo-200 bg-indigo-50/70 px-3 py-2 text-xs font-semibold text-indigo-800"
                    >
                      <span>{bankImportFeedback}</span>
                      <button
                        type="button"
                        onClick={() => setBankImportFeedback(null)}
                        aria-label="Dismiss import notification"
                        className="shrink-0 rounded-md p-0.5 text-indigo-600 hover:bg-indigo-100"
                      >
                        <X className="h-3.5 w-3.5" />
                      </button>
                    </div>
                  )}
                  <button
                    type="submit"
                    disabled={!bankFile || importingBank}
                    className="rounded-xl bg-indigo-600 px-4 py-2 text-xs font-bold text-white hover:bg-indigo-700 disabled:opacity-50"
                  >
                    {importingBank ? 'Importing...' : 'Upload & Import Statement'}
                  </button>
                </form>

                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <h3 className="text-sm font-bold text-slate-900">Import History ({bankImports.length})</h3>
                  {bankImports.length === 0 ? (
                    <p className="text-xs text-slate-400">No bank statements imported yet.</p>
                  ) : (
                    <div className="overflow-x-auto">
                      <table className="w-full text-left text-xs">
                        <thead>
                          <tr className="border-b border-slate-200 text-slate-400 uppercase">
                            <th className="pb-2">File</th>
                            <th className="pb-2">Type</th>
                            <th className="pb-2">Imported</th>
                            <th className="pb-2">Duplicates</th>
                            <th className="pb-2">Skipped</th>
                            <th className="pb-2">Failed</th>
                            <th className="pb-2">Status</th>
                            <th className="pb-2">Confirmation</th>
                          </tr>
                        </thead>
                        <tbody className="divide-y divide-slate-100">
                          {bankImports.map((imp) => (
                            <tr key={imp.id}>
                              <td className="py-2.5 font-semibold">
                                <div>{imp.original_filename}</div>
                                <div className="flex flex-wrap gap-1 mt-0.5">
                                  {imp.document_type === 'transaction_receipt' && (
                                    <span className="rounded bg-indigo-50 px-1.5 py-0.5 text-[10px] font-semibold text-indigo-700">
                                      Transaction Receipt
                                    </span>
                                  )}
                                  {imp.circular_proof_warning && (
                                    <span className="rounded bg-rose-100 px-1.5 py-0.5 text-[10px] font-semibold text-rose-800">
                                      Matches Resident Proof — Verify Independently
                                    </span>
                                  )}
                                </div>
                              </td>
                              <td className="py-2.5 uppercase">{imp.source_type}</td>
                              <td className="py-2.5">{imp.transactions_imported}</td>
                              <td className="py-2.5">{imp.duplicates_skipped}</td>
                              <td className="py-2.5">{imp.rows_skipped ?? 0}</td>
                              <td className="py-2.5">{imp.rows_failed}</td>
                              <td className="py-2.5">{imp.import_status}</td>
                              <td className="py-2.5">
                                {imp.confirmed_at ? (
                                  <span className="rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-800">
                                    Confirmed
                                  </span>
                                ) : imp.transactions_imported > 0 ? (
                                  <button
                                    type="button"
                                    onClick={async () => {
                                      setBankImportFeedback(null);
                                      const isReceipt = imp.document_type === 'transaction_receipt';
                                      const isCircular = Boolean(imp.circular_proof_warning);
                                      if (isReceipt || isCircular) {
                                        const msg = isCircular
                                          ? 'WARNING: This exact file was uploaded as a resident payment proof. Confirm ONLY if you have independently verified this credit in your society bank account.'
                                          : 'Confirm that this standalone transaction receipt represents an actual credit received by the society?';
                                        if (!window.confirm(msg)) return;
                                      }
                                      try {
                                        const res = await confirmBankImport(societyId, imp.id, {
                                          acknowledge_receipt_credit: isReceipt,
                                          acknowledge_circular_proof: isCircular,
                                        });
                                        setBankImportFeedback(
                                          `Confirmed import #${imp.id}; ${res.newly_matched_submissions} submission(s) matched.`
                                        );
                                        await loadWorkspaceData();
                                      } catch (err) {
                                        setBankImportFeedback(err instanceof ApiError ? err.message : 'Confirmation failed');
                                      }
                                    }}
                                    className="rounded-lg bg-indigo-600 px-2.5 py-1 text-[11px] font-bold text-white hover:bg-indigo-700"
                                  >
                                    Confirm Import & Match
                                  </button>
                                ) : (
                                  <span className="text-[11px] text-slate-400">No rows</span>
                                )}
                              </td>
                            </tr>
                          ))}
                        </tbody>
                      </table>
                    </div>
                  )}
                </div>

                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <h3 className="text-sm font-bold text-slate-900">Imported Bank Transactions ({bankTransactions.length})</h3>
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">Date</th>
                          <th className="pb-2">UTR</th>
                          <th className="pb-2">Amount</th>
                          <th className="pb-2">Narration</th>
                          <th className="pb-2">Status</th>
                          <th className="pb-2">Action</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {bankTransactions.map((bt) => (
                          <tr key={bt.id}>
                            <td className="py-2.5">{formatOptionalText(bt.transaction_date, 'Missing Date')}</td>
                            <td className="py-2.5 font-mono font-bold">{formatOptionalText(bt.normalized_utr, 'Missing UTR')}</td>
                            <td className="py-2.5 font-bold">{formatInrAmount(bt.amount, 'Missing Amount')}</td>
                            <td className="py-2.5 text-slate-500 max-w-xs truncate">
                              {bt.payer_name || bt.raw_narration || '—'}
                              {bt.payment_app ? ` (${bt.payment_app})` : ''}
                            </td>
                            <td className="py-2.5 space-x-1">
                              {bt.is_consumed ? (
                                <span className="inline-flex items-center space-x-1 rounded-full bg-emerald-100 px-2 py-0.5 text-[10px] font-bold text-emerald-800">
                                  <Check className="h-3 w-3" />
                                  <span>Consumed</span>
                                </span>
                              ) : bt.is_confirmed === false ? (
                                <span className="rounded-full bg-amber-100 px-2 py-0.5 text-[10px] font-bold text-amber-800">
                                  Needs Admin Review
                                </span>
                              ) : (
                                <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[10px] font-bold text-slate-600">Confirmed • Unconsumed</span>
                              )}
                              {bt.record_type === 'transaction_receipt' && (
                                <span className="rounded-full bg-indigo-50 px-2 py-0.5 text-[10px] font-semibold text-indigo-700">Receipt</span>
                              )}
                              {bt.circular_proof_match && (
                                <span className="rounded-full bg-rose-100 px-2 py-0.5 text-[10px] font-semibold text-rose-800">Circular Proof</span>
                              )}
                            </td>
                            <td className="py-2.5 space-x-1.5">
                              {!bt.is_consumed && (
                                <>
                                  <button
                                    type="button"
                                    onClick={() => {
                                      setEditingBankTx(bt);
                                      setEditTxUtr(bt.raw_utr || bt.normalized_utr || '');
                                      setEditTxAmount(bt.amount != null ? String(bt.amount) : '');
                                      setEditTxDate(bt.transaction_date || '');
                                      setEditTxPayer(bt.payer_name || '');
                                    }}
                                    className="rounded-lg border border-slate-200 px-2 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-50"
                                  >
                                    Edit
                                  </button>
                                  {bt.is_confirmed === false && (
                                    <button
                                      type="button"
                                      onClick={async () => {
                                        setBankImportFeedback(null);
                                        try {
                                          await deleteBankTransaction(societyId, bt.id);
                                          setBankImportFeedback(`Removed staged bank transaction #${bt.id}.`);
                                          await loadWorkspaceData();
                                        } catch (err) {
                                          setBankImportFeedback(err instanceof ApiError ? err.message : 'Failed to remove transaction');
                                        }
                                      }}
                                      className="rounded-lg border border-rose-200 px-2 py-1 text-[11px] font-semibold text-rose-700 hover:bg-rose-50"
                                    >
                                      Remove
                                    </button>
                                  )}
                                </>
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

            {adminTab === 'flats' && (
              <div className="space-y-6">
                {activeMembership.role === 'admin' && (
                  <form onSubmit={handleGenerateInvoices} className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4">
                    <h3 className="text-sm font-bold text-slate-900">Generate Monthly Invoices (Idempotent)</h3>
                    <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                      <input
                        type="text"
                        required
                        pattern="\d{4}-(0[1-9]|1[0-2])"
                        value={billingPeriod}
                        onChange={(e) => setBillingPeriod(e.target.value)}
                        placeholder="YYYY-MM"
                        className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                      />
                      <input
                        type="date"
                        required
                        value={dueDate}
                        onChange={(e) => setDueDate(e.target.value)}
                        className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                      />
                      <button
                        type="submit"
                        className="rounded-xl bg-indigo-600 px-4 py-2 text-xs font-bold text-white hover:bg-indigo-700"
                      >
                        Generate Monthly Bills
                      </button>
                    </div>
                    {invoiceFeedback && <p className="text-xs font-semibold text-indigo-700">{invoiceFeedback}</p>}
                  </form>
                )}

                {activeMembership.role === 'admin' && (
                  <form onSubmit={handleCreateBill} className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4">
                    <h3 className="text-sm font-bold text-slate-900">Create Separate Bill (Water, Repairs, Parking, etc.)</h3>
                    <div className="grid grid-cols-1 gap-3 sm:grid-cols-3">
                      <input
                        type="text"
                        required
                        value={billTitle}
                        onChange={(e) => setBillTitle(e.target.value)}
                        placeholder="Bill Title (e.g. Lift Repair)"
                        className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                      />
                      <select
                        value={billCategory}
                        onChange={(e) => setBillCategory(e.target.value)}
                        className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                      >
                        <option value="water">Water</option>
                        <option value="repairs">Repairs</option>
                        <option value="parking">Parking</option>
                        <option value="other">Other</option>
                      </select>
                      <input
                        type="number"
                        required
                        min="0.01"
                        step="0.01"
                        value={billAmount}
                        onChange={(e) => setBillAmount(e.target.value)}
                        placeholder="Amount per flat (₹)"
                        className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                      />
                      <input
                        type="date"
                        required
                        value={billDueDate}
                        onChange={(e) => setBillDueDate(e.target.value)}
                        className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                      />
                      <select
                        value={billApplicability}
                        onChange={(e) => setBillApplicability(e.target.value as 'single_flat' | 'all_active_flats')}
                        className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                      >
                        <option value="all_active_flats">All active flats</option>
                        <option value="single_flat">Single flat</option>
                      </select>
                      {billApplicability === 'single_flat' ? (
                        <select
                          required
                          value={billFlatId}
                          onChange={(e) => setBillFlatId(e.target.value ? Number(e.target.value) : '')}
                          className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                        >
                          <option value="">Select flat...</option>
                          {flatsSummary.filter((f) => f.active).map((f) => (
                            <option key={f.flat_id} value={f.flat_id}>{f.unit_number}</option>
                          ))}
                        </select>
                      ) : (
                        <input
                          type="text"
                          value={billDesc}
                          onChange={(e) => setBillDesc(e.target.value)}
                          placeholder="Optional description"
                          className="rounded-xl border border-slate-300 px-3 py-2 text-xs"
                        />
                      )}
                    </div>
                    <div className="flex flex-wrap items-center gap-2">
                      <button
                        type="button"
                        onClick={handlePreviewBill}
                        className="rounded-xl border border-indigo-200 bg-indigo-50 px-3 py-2 text-xs font-bold text-indigo-700 hover:bg-indigo-100"
                      >
                        Preview Affected Flats & Total
                      </button>
                      <button
                        type="submit"
                        className="rounded-xl bg-indigo-600 px-4 py-2 text-xs font-bold text-white hover:bg-indigo-700"
                      >
                        Create Bill
                      </button>
                    </div>
                    {billPreview && (
                      <p className="text-xs text-slate-700 bg-slate-50 border border-slate-200 rounded-lg p-2.5">
                        Preview: <strong>{billPreview.affected_flats_count}</strong> flat(s) will be billed, total{' '}
                        <strong>₹{Number(billPreview.total_amount).toLocaleString('en-IN')}</strong>.
                      </p>
                    )}
                    {billError && <p className="text-xs font-semibold text-rose-600">{billError}</p>}
                    {billFeedback && <p className="text-xs font-semibold text-emerald-700">{billFeedback}</p>}
                  </form>
                )}

                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <h3 className="text-sm font-bold text-slate-900">Flat-Wise Dues Summary</h3>
                    {reminderFeedback && <span className="text-xs font-semibold text-emerald-700">{reminderFeedback}</span>}
                  </div>
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">Flat</th>
                          <th className="pb-2">Building</th>
                          <th className="pb-2">Monthly Rate</th>
                          <th className="pb-2">Total Billed</th>
                          <th className="pb-2">Total Paid</th>
                          <th className="pb-2">Outstanding</th>
                          <th className="pb-2">Actions</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {flatsSummary.map((f) => (
                          <tr key={f.flat_id}>
                            <td className="py-2.5 font-bold">{f.unit_number}</td>
                            <td className="py-2.5">{f.building_name || '—'}</td>
                            <td className="py-2.5">₹{Number(f.monthly_maintenance).toLocaleString('en-IN')}</td>
                            <td className="py-2.5">₹{Number(f.total_billed).toLocaleString('en-IN')}</td>
                            <td className="py-2.5 text-emerald-700 font-semibold">₹{Number(f.total_paid).toLocaleString('en-IN')}</td>
                            <td className="py-2.5 font-bold text-rose-700">₹{Number(f.outstanding).toLocaleString('en-IN')}</td>
                            <td className="py-2.5 space-x-2">
                              <button
                                type="button"
                                onClick={() => setSelectedAdminFlatId(f.flat_id)}
                                className="rounded-lg border border-slate-200 px-2 py-1 text-[11px] font-semibold text-slate-700 hover:bg-slate-50"
                              >
                                Invoices
                              </button>
                              {Number(f.outstanding) > 0 && (
                                <button
                                  type="button"
                                  onClick={() => handleOpenReminder(f.flat_id)}
                                  className="rounded-lg border border-amber-200 bg-amber-50 px-2 py-1 text-[11px] font-semibold text-amber-800 hover:bg-amber-100"
                                >
                                  Send Reminder
                                </button>
                              )}
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>

                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <div className="flex flex-wrap items-center justify-between gap-2">
                    <h3 className="text-sm font-bold text-slate-900">Society Invoices & Manual Settlement</h3>
                    <select
                      value={selectedAdminFlatId}
                      onChange={(e) => setSelectedAdminFlatId(e.target.value === 'all' ? 'all' : Number(e.target.value))}
                      className="rounded-lg border border-slate-300 px-2.5 py-1 text-xs"
                    >
                      <option value="all">All Flats</option>
                      {flatsSummary.map((f) => (
                        <option key={f.flat_id} value={f.flat_id}>{f.unit_number}</option>
                      ))}
                    </select>
                  </div>
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">Flat</th>
                          <th className="pb-2">Bill / Period</th>
                          <th className="pb-2">Due Date</th>
                          <th className="pb-2">Total</th>
                          <th className="pb-2">Balance</th>
                          <th className="pb-2">Status</th>
                          <th className="pb-2">Action</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {adminInvoices
                          .filter((inv) => selectedAdminFlatId === 'all' || inv.flat_id === selectedAdminFlatId)
                          .map((inv) => {
                            const isNoCharge =
                              inv.display_status === 'no_charge' ||
                              (Number(inv.total_amount) === 0 && Number(inv.balance_amount) === 0 && inv.status !== 'cancelled');
                            const canSettle = Number(inv.balance_amount) > 0 && inv.status !== 'cancelled';
                            return (
                              <tr key={inv.id}>
                                <td className="py-2.5 font-bold">{inv.unit_number}</td>
                                <td className="py-2.5">
                                  <div className="font-medium">{inv.title || inv.billing_period}</div>
                                  {inv.category && inv.category !== 'maintenance' && (
                                    <span className="text-[10px] uppercase text-indigo-600">{inv.category}</span>
                                  )}
                                </td>
                                <td className="py-2.5">{inv.due_date}</td>
                                <td className="py-2.5">₹{Number(inv.total_amount).toLocaleString('en-IN')}</td>
                                <td className="py-2.5 font-bold">₹{Number(inv.balance_amount).toLocaleString('en-IN')}</td>
                                <td className="py-2.5">
                                  <span className="rounded-full bg-slate-100 px-2 py-0.5 text-[10px] font-bold uppercase">
                                    {isNoCharge ? 'No charge' : inv.status}
                                  </span>
                                </td>
                                <td className="py-2.5">
                                  {canSettle ? (
                                    <button
                                      type="button"
                                      onClick={() => {
                                        setSettlingInvoice(inv);
                                        setSettleAmount(String(inv.balance_amount));
                                        setSettleError(null);
                                      }}
                                      className="rounded-lg bg-emerald-600 px-2.5 py-1 text-[11px] font-bold text-white hover:bg-emerald-700"
                                    >
                                      Settle Manually
                                    </button>
                                  ) : (
                                    <span className="text-[11px] text-slate-400">No amount due</span>
                                  )}
                                </td>
                              </tr>
                            );
                          })}
                      </tbody>
                    </table>
                  </div>
                </div>

                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <h3 className="text-sm font-bold text-slate-900">Society Ledger ({adminLedger.length})</h3>
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">Flat</th>
                          <th className="pb-2">UTR</th>
                          <th className="pb-2">Amount</th>
                          <th className="pb-2">Date</th>
                          <th className="pb-2">Method</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {adminLedger.map((le) => (
                          <tr key={le.id}>
                            <td className="py-2.5 font-bold">{le.unit_number}</td>
                            <td className="py-2.5 font-mono">{le.normalized_utr}</td>
                            <td className="py-2.5 font-bold text-emerald-700">₹{Number(le.amount_credited).toLocaleString('en-IN')}</td>
                            <td className="py-2.5">{le.payment_date}</td>
                            <td className="py-2.5 text-slate-500">{le.verification_method}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>
              </div>
            )}

            {adminTab === 'members' && activeMembership.role === 'admin' && (
              <div className="space-y-6">
                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <h3 className="text-sm font-bold text-slate-900">Pending Join Requests ({joinRequests.length})</h3>
                  {joinRequests.length === 0 ? (
                    <p className="text-xs text-slate-400">No pending join requests.</p>
                  ) : (
                    <div className="space-y-2">
                      {joinRequests.map((jr) => (
                        <div key={jr.membership_id} className="flex items-center justify-between rounded-xl border border-slate-100 bg-slate-50 p-3 text-xs">
                          <div>
                            <p className="font-bold text-slate-900">{jr.full_name} ({jr.email})</p>
                            <p className="text-slate-500">Requested Flat: {jr.unit_number}</p>
                          </div>
                          <div className="flex space-x-2">
                            <button
                              type="button"
                              onClick={async () => { await approveJoinRequest(societyId, jr.membership_id); await loadWorkspaceData(); }}
                              className="rounded-lg bg-emerald-600 px-3 py-1.5 font-bold text-white hover:bg-emerald-700"
                            >
                              Approve
                            </button>
                            <button
                              type="button"
                              onClick={async () => { await rejectJoinRequest(societyId, jr.membership_id); await loadWorkspaceData(); }}
                              className="rounded-lg bg-rose-600 px-3 py-1.5 font-bold text-white hover:bg-rose-700"
                            >
                              Reject
                            </button>
                          </div>
                        </div>
                      ))}
                    </div>
                  )}
                </div>

                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <h3 className="text-sm font-bold text-slate-900">Society Memberships ({membershipsList.length})</h3>
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">Name</th>
                          <th className="pb-2">Email</th>
                          <th className="pb-2">Role</th>
                          <th className="pb-2">Status</th>
                          <th className="pb-2">Action</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {membershipsList.map((m) => (
                          <tr key={m.membership_id}>
                            <td className="py-2.5 font-bold">{m.full_name}</td>
                            <td className="py-2.5">{m.email}</td>
                            <td className="py-2.5 uppercase font-semibold">{m.role}</td>
                            <td className="py-2.5">{m.status}</td>
                            <td className="py-2.5">
                              {m.status === 'active' && m.role === 'resident' && (
                                <button
                                  type="button"
                                  onClick={async () => { await assignTreasurer(societyId, m.membership_id); await loadWorkspaceData(); }}
                                  className="rounded-lg bg-indigo-50 px-2.5 py-1 font-semibold text-indigo-700 hover:bg-indigo-100"
                                >
                                  Assign Treasurer
                                </button>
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

            {adminTab === 'audit' && (
              <div className="space-y-6">
                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <h3 className="text-sm font-bold text-slate-900">Admin Decisions ({decisions.length})</h3>
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">Submission</th>
                          <th className="pb-2">Decision</th>
                          <th className="pb-2">By</th>
                          <th className="pb-2">Reason / Notes</th>
                          <th className="pb-2">Timestamp</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {decisions.map((d) => (
                          <tr key={d.id}>
                            <td className="py-2.5 font-mono">#{d.submission_id}</td>
                            <td className="py-2.5 font-bold uppercase">{d.decision}</td>
                            <td className="py-2.5">{d.decided_by_name}</td>
                            <td className="py-2.5 text-slate-600">{d.reason || '—'}</td>
                            <td className="py-2.5 text-slate-400">{new Date(d.created_at).toLocaleString()}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>

                <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
                  <h3 className="text-sm font-bold text-slate-900">Society Audit Log ({auditLogs.length})</h3>
                  <div className="overflow-x-auto">
                    <table className="w-full text-left text-xs">
                      <thead>
                        <tr className="border-b border-slate-200 text-slate-400 uppercase">
                          <th className="pb-2">Action</th>
                          <th className="pb-2">Entity</th>
                          <th className="pb-2">Actor</th>
                          <th className="pb-2">Time</th>
                        </tr>
                      </thead>
                      <tbody className="divide-y divide-slate-100">
                        {auditLogs.map((a) => (
                          <tr key={a.id}>
                            <td className="py-2.5 font-mono font-semibold">{a.action}</td>
                            <td className="py-2.5">{a.entity_type} #{a.entity_id ?? '—'}</td>
                            <td className="py-2.5">{a.actor_name || 'System'}</td>
                            <td className="py-2.5 text-slate-400">{new Date(a.created_at).toLocaleString()}</td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>
              </div>
            )}
          </div>
        )}
      </main>

      <ScreenshotModal
        isOpen={Boolean(inspectingSubmission)}
        societyId={societyId}
        submission={inspectingSubmission}
        unconsumedBankTransactions={eligibleUnconsumedBankTxs}
        hasPendingUnconfirmedImports={bankImports.some((imp) => !imp.confirmed_at && imp.transactions_imported > 0)}
        bankTxLoadStatus={bankTxLoadStatus}
        bankTxLoadError={bankTxLoadError}
        canDecide={!isResident}
        onApprove={async (subId, payload) => {
          await approveSubmission(societyId, subId, payload);
          await loadWorkspaceData();
        }}
        onReject={async (subId, reason) => {
          await rejectSubmission(societyId, subId, reason);
          await loadWorkspaceData();
        }}
        onClose={() => setInspectingSubmission(null)}
      />

      {editingBankTx && (
        <div role="dialog" aria-modal="true" className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <form
            onSubmit={async (e) => {
              e.preventDefault();
              try {
                await updateBankTransaction(societyId, editingBankTx.id, {
                  raw_utr: editTxUtr.trim(),
                  amount: Number(editTxAmount),
                  transaction_date: editTxDate,
                  payer_name: editTxPayer.trim(),
                });
                setEditingBankTx(null);
                await loadWorkspaceData();
              } catch (err) {
                setBankImportFeedback(err instanceof ApiError ? err.message : 'Failed to update bank row');
              }
            }}
            className="w-full max-w-md rounded-2xl bg-white p-6 shadow-xl border border-slate-200 space-y-3 text-xs"
          >
            <h3 className="text-sm font-bold text-slate-900">Edit Imported Bank Transaction #{editingBankTx.id}</h3>
            <input
              type="text"
              required
              value={editTxUtr}
              onChange={(e) => setEditTxUtr(e.target.value)}
              placeholder="UTR / Reference"
              className="w-full rounded-lg border border-slate-300 px-3 py-2 font-mono"
            />
            <input
              type="number"
              required
              min="0.01"
              step="0.01"
              value={editTxAmount}
              onChange={(e) => setEditTxAmount(e.target.value)}
              placeholder="Amount"
              className="w-full rounded-lg border border-slate-300 px-3 py-2"
            />
            <input
              type="date"
              required
              value={editTxDate}
              onChange={(e) => setEditTxDate(e.target.value)}
              className="w-full rounded-lg border border-slate-300 px-3 py-2"
            />
            <input
              type="text"
              value={editTxPayer}
              onChange={(e) => setEditTxPayer(e.target.value)}
              placeholder="Payer Name (Optional)"
              className="w-full rounded-lg border border-slate-300 px-3 py-2"
            />
            <div className="flex justify-end gap-2 pt-2">
              <button type="button" onClick={() => setEditingBankTx(null)} className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold">
                Cancel
              </button>
              <button type="submit" className="rounded-lg bg-indigo-600 px-4 py-1.5 font-bold text-white hover:bg-indigo-700">
                Save Row
              </button>
            </div>
          </form>
        </div>
      )}

      {settlingInvoice && (
        <div role="dialog" aria-modal="true" className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <form onSubmit={handleManualSettle} className="w-full max-w-md rounded-2xl bg-white p-6 shadow-xl border border-slate-200 space-y-3 text-xs">
            <h3 className="text-sm font-bold text-slate-900">
              Manual Invoice Settlement — Flat {settlingInvoice.unit_number}
            </h3>
            <p className="text-slate-500">
              Invoice: {settlingInvoice.title || settlingInvoice.billing_period} • Remaining Balance: ₹{Number(settlingInvoice.balance_amount).toLocaleString('en-IN')}
            </p>
            {settleError && <div className="rounded-lg bg-rose-50 border border-rose-200 p-2 text-rose-700">{settleError}</div>}
            <input
              type="number"
              required
              min="0.01"
              max={settlingInvoice.balance_amount}
              step="0.01"
              value={settleAmount}
              onChange={(e) => setSettleAmount(e.target.value)}
              placeholder="Amount"
              className="w-full rounded-lg border border-slate-300 px-3 py-2"
            />
            <select
              value={settleMethod}
              onChange={(e) => setSettleMethod(e.target.value)}
              className="w-full rounded-lg border border-slate-300 px-3 py-2"
            >
              <option value="cash">Cash</option>
              <option value="cheque">Cheque</option>
              <option value="upi_direct">UPI Direct</option>
              <option value="bank_transfer">Bank Transfer</option>
              <option value="adjustment">Adjustment</option>
            </select>
            <input
              type="text"
              required
              value={settleRef}
              onChange={(e) => setSettleRef(e.target.value)}
              placeholder="Receipt / Cheque / Reference Number"
              className="w-full rounded-lg border border-slate-300 px-3 py-2"
            />
            <input
              type="text"
              required
              value={settleReason}
              onChange={(e) => setSettleReason(e.target.value)}
              placeholder="Reason / Audit Note"
              className="w-full rounded-lg border border-slate-300 px-3 py-2"
            />
            <div className="flex justify-end gap-2 pt-2">
              <button type="button" onClick={() => setSettlingInvoice(null)} className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold">
                Cancel
              </button>
              <button type="submit" disabled={settling} className="rounded-lg bg-emerald-600 px-4 py-1.5 font-bold text-white hover:bg-emerald-700 disabled:opacity-50">
                {settling ? 'Recording...' : 'Confirm Settlement'}
              </button>
            </div>
          </form>
        </div>
      )}

      {reminderFlatId !== null && (
        <div role="dialog" aria-modal="true" className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4">
          <div className="w-full max-w-lg rounded-2xl bg-white p-6 shadow-xl border border-slate-200 space-y-3 text-xs">
            <h3 className="text-sm font-bold text-slate-900">Send Payment Reminder</h3>
            {reminderError && <div className="rounded-lg bg-rose-50 border border-rose-200 p-2 text-rose-700">{reminderError}</div>}
            {reminderPreviewData && (
              <>
                <div className="rounded-lg bg-slate-50 border border-slate-200 p-3 space-y-1">
                  <div><strong>Resident:</strong> {reminderPreviewData.resident_name} ({reminderPreviewData.recipient_masked_email || 'No verified email'})</div>
                  <div><strong>Flat:</strong> {reminderPreviewData.unit_number} • <strong>Total Due:</strong> ₹{Number(reminderPreviewData.total_balance).toLocaleString('en-IN')}</div>
                  {!reminderPreviewData.email_provider_configured && (
                    <div className="text-rose-700 font-semibold">Email provider is not configured on the server; sending will fail until configured.</div>
                  )}
                </div>
                <textarea
                  rows={2}
                  value={reminderCustomMsg}
                  onChange={(e) => setReminderCustomMsg(e.target.value)}
                  placeholder="Optional custom note..."
                  className="w-full rounded-lg border border-slate-300 px-3 py-2"
                />
                <pre className="whitespace-pre-wrap rounded-lg bg-slate-900 text-slate-100 p-3 text-[11px] max-h-40 overflow-y-auto">
                  {reminderPreviewData.message_preview}
                </pre>
              </>
            )}
            <div className="flex justify-end gap-2 pt-2">
              <button
                type="button"
                onClick={() => { setReminderFlatId(null); setReminderPreviewData(null); setReminderError(null); }}
                className="rounded-lg border border-slate-300 px-3 py-1.5 font-semibold"
              >
                Close
              </button>
              {reminderPreviewData && (
                <button
                  type="button"
                  disabled={sendingReminder || !reminderPreviewData.resident_has_email}
                  onClick={handleSendReminder}
                  className="rounded-lg bg-amber-600 px-4 py-1.5 font-bold text-white hover:bg-amber-700 disabled:opacity-50"
                >
                  {sendingReminder ? 'Sending...' : 'Confirm & Send Reminder'}
                </button>
              )}
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
