import React from 'react';
import {
  CheckCircle2,
  AlertTriangle,
  Clock,
  XCircle,
  FileCheck,
  ShieldCheck,
  Building,
  Calendar,
  Hash,
  IndianRupee,
} from 'lucide-react';

interface ExtractionViewerProps {
  result: {
    success: boolean;
    submission_id?: string;
    status: string;
    message?: string;
    error?: string;
    is_duplicate?: boolean;
    extraction?: {
      amount: number | null;
      utr: string | null;
      transaction_date: string | null;
      transaction_time?: string | null;
      recipient: string | null;
      payer_name?: string | null;
      displayed_status?: string | null;
      confidence?: {
        amount: number;
        utr: number;
        date: number;
        recipient: number;
      };
      missing_fields?: string[];
    };
    reconciliation?: {
      matched: boolean;
      status: string;
      decision_case: string;
      reason: string;
      bank_transaction?: {
        utr: string;
        amount: number;
        transaction_date: string;
      };
    };
    ledger?: {
      success: boolean;
      ledger_id?: string;
      status: string;
      message: string;
      remaining_balance?: number;
    };
  } | null;
  onDismiss?: () => void;
}

export function ExtractionViewer({ result, onDismiss }: ExtractionViewerProps) {
  if (!result) return null;

  const isVerified = result.status === 'verified';
  const isDuplicate = result.status === 'duplicate';
  const isPendingReview = result.status === 'pending_review';
  const isFailed = result.status === 'failed' || result.status === 'rejected';

  const badgeConfig = {
    verified: {
      bg: 'bg-emerald-50 border-emerald-200 text-emerald-800',
      icon: CheckCircle2,
      iconColor: 'text-emerald-600',
      title: 'Payment Verified & Credited!',
    },
    duplicate: {
      bg: 'bg-amber-50 border-amber-200 text-amber-800',
      icon: AlertTriangle,
      iconColor: 'text-amber-600',
      title: 'Duplicate Submission Detected',
    },
    pending_review: {
      bg: 'bg-blue-50 border-blue-200 text-blue-800',
      icon: Clock,
      iconColor: 'text-blue-600',
      title: 'Pending Bank Sync & Admin Review',
    },
    failed: {
      bg: 'bg-rose-50 border-rose-200 text-rose-800',
      icon: XCircle,
      iconColor: 'text-rose-600',
      title: 'Verification Failed',
    },
  }[result.status] || {
    bg: 'bg-slate-50 border-slate-200 text-slate-800',
    icon: Clock,
    iconColor: 'text-slate-600',
    title: `Submission: ${result.status}`,
  };

  const IconComponent = badgeConfig.icon;

  return (
    <div
      className={`rounded-2xl border p-5 shadow-sm transition ${badgeConfig.bg}`}
    >
      {/* Top Banner */}
      <div className="flex items-start justify-between">
        <div className="flex items-center space-x-3">
          <div className="rounded-xl bg-white p-2 shadow-sm border border-slate-200/50">
            <IconComponent className={`h-6 w-6 ${badgeConfig.iconColor}`} />
          </div>
          <div>
            <div className="flex items-center space-x-2">
              <h3 className="font-bold text-slate-900 text-sm">{badgeConfig.title}</h3>
              <span className="rounded-full bg-white px-2 py-0.5 text-[10px] font-extrabold uppercase tracking-wider text-slate-800 border border-slate-200 shadow-xs">
                {result.status}
              </span>
            </div>
            <p className="text-xs text-slate-600 mt-0.5">
              {result.message || result.error || 'Processed by Pearl Society AI'}
            </p>
          </div>
        </div>

        {onDismiss && (
          <button
            onClick={onDismiss}
            className="text-slate-400 hover:text-slate-700 text-xs font-semibold px-2 py-1"
          >
            Dismiss
          </button>
        )}
      </div>

      {/* Extracted Details Grid */}
      {result.extraction && (
        <div className="mt-4 rounded-xl bg-white/95 p-4 border border-slate-200/80 shadow-xs space-y-3">
          <div className="flex items-center justify-between border-b border-slate-100 pb-2">
            <span className="text-xs font-bold uppercase tracking-wider text-slate-400 flex items-center space-x-1">
              <ShieldCheck className="h-3.5 w-3.5 text-sky-600" />
              <span>Gemini AI Extracted Payment Claims</span>
            </span>
            {result.submission_id && (
              <span className="font-mono text-[10px] text-slate-400">
                ID: {result.submission_id.substring(0, 8)}...
              </span>
            )}
          </div>

          <div className="grid grid-cols-2 gap-3 sm:grid-cols-4 text-xs">
            <div className="rounded-lg bg-slate-50 p-2.5 border border-slate-100">
              <span className="text-[10px] font-semibold uppercase text-slate-400 flex items-center space-x-1">
                <IndianRupee className="h-3 w-3" />
                <span>Amount</span>
              </span>
              <p className="mt-1 text-sm font-black text-slate-900">
                ₹{result.extraction.amount?.toLocaleString('en-IN') || 'Unreadable'}
              </p>
            </div>

            <div className="rounded-lg bg-slate-50 p-2.5 border border-slate-100">
              <span className="text-[10px] font-semibold uppercase text-slate-400 flex items-center space-x-1">
                <Hash className="h-3 w-3" />
                <span>UTR / Ref</span>
              </span>
              <p className="mt-1 font-mono text-xs font-bold text-slate-800 truncate">
                {result.extraction.utr || 'Unreadable'}
              </p>
            </div>

            <div className="rounded-lg bg-slate-50 p-2.5 border border-slate-100">
              <span className="text-[10px] font-semibold uppercase text-slate-400 flex items-center space-x-1">
                <Calendar className="h-3 w-3" />
                <span>Date</span>
              </span>
              <p className="mt-1 text-xs font-bold text-slate-800">
                {result.extraction.transaction_date || 'N/A'}
              </p>
            </div>

            <div className="rounded-lg bg-slate-50 p-2.5 border border-slate-100">
              <span className="text-[10px] font-semibold uppercase text-slate-400 flex items-center space-x-1">
                <Building className="h-3 w-3" />
                <span>Recipient</span>
              </span>
              <p className="mt-1 text-xs font-bold text-slate-800 truncate">
                {result.extraction.recipient || 'Pearl Society'}
              </p>
            </div>
          </div>

          {/* AI Confidence Scores */}
          {result.extraction.confidence && (
            <div className="pt-2 border-t border-slate-100">
              <div className="flex items-center justify-between text-[11px] text-slate-500 mb-1.5">
                <span>AI Optical Confidence:</span>
                <span className="font-bold text-slate-700">
                  {Math.round(
                    ((result.extraction.confidence.amount + result.extraction.confidence.utr) / 2) * 100
                  )}
                  %
                </span>
              </div>
              <div className="grid grid-cols-4 gap-2 text-[10px] text-slate-500">
                <div>Amount: {Math.round(result.extraction.confidence.amount * 100)}%</div>
                <div>UTR: {Math.round(result.extraction.confidence.utr * 100)}%</div>
                <div>Date: {Math.round(result.extraction.confidence.date * 100)}%</div>
                <div>Recipient: {Math.round(result.extraction.confidence.recipient * 100)}%</div>
              </div>
            </div>
          )}

          {/* Reconciliation Audit Trail */}
          {result.reconciliation && (
            <div className="pt-2 border-t border-slate-100 flex items-center justify-between text-xs">
              <span className="text-slate-500">Reconciliation Engine Rule:</span>
              <span className="font-mono font-bold text-indigo-700 bg-indigo-50 px-2 py-0.5 rounded">
                {result.reconciliation.decision_case}
              </span>
            </div>
          )}

          {/* Verified Ledger Confirmation */}
          {result.ledger?.success && (
            <div className="rounded-lg bg-emerald-50/80 p-3 border border-emerald-200 text-xs text-emerald-900 flex items-center justify-between">
              <div>
                <span className="font-bold">Ledger Credited Successfully:</span>
                <p className="text-[11px] text-emerald-700 mt-0.5">
                  Flat maintenance dues updated. Remaining invoice balance: ₹
                  {result.ledger.remaining_balance?.toLocaleString('en-IN') ?? '0.00'}
                </p>
              </div>
              <FileCheck className="h-5 w-5 text-emerald-600 shrink-0 ml-2" />
            </div>
          )}
        </div>
      )}
    </div>
  );
}
