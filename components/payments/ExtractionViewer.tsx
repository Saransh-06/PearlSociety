import React from 'react';
import {
  CheckCircle2,
  AlertTriangle,
  Clock,
  XCircle,
  ShieldCheck,
  Building,
  Calendar,
  Hash,
  IndianRupee,
} from 'lucide-react';
import { UploadSubmissionResponse } from '@/lib/api-client';
import { formatInrAmount, formatOptionalText } from '@/lib/format';

interface ExtractionViewerProps {
  result: UploadSubmissionResponse | null;
  onDismiss?: () => void;
}

export function ExtractionViewer({ result, onDismiss }: ExtractionViewerProps) {
  if (!result) return null;

  const badgeConfig: Record<string, { bg: string; icon: typeof Clock; iconColor: string; title: string }> = {
    matched: {
      bg: 'bg-sky-50 border-sky-200 text-sky-900',
      icon: Clock,
      iconColor: 'text-sky-600',
      title: 'Matched With Bank Record — Awaiting Admin Approval',
    },
    pending_review: {
      bg: 'bg-amber-50 border-amber-200 text-amber-900',
      icon: Clock,
      iconColor: 'text-amber-600',
      title: 'Queued for Admin Review (Ledger Not Credited)',
    },
    approved: {
      bg: 'bg-emerald-50 border-emerald-200 text-emerald-900',
      icon: CheckCircle2,
      iconColor: 'text-emerald-600',
      title: 'Approved & Credited to Ledger',
    },
    duplicate: {
      bg: 'bg-amber-50 border-amber-200 text-amber-900',
      icon: AlertTriangle,
      iconColor: 'text-amber-600',
      title: 'Duplicate Submission Detected',
    },
    rejected: {
      bg: 'bg-rose-50 border-rose-200 text-rose-900',
      icon: XCircle,
      iconColor: 'text-rose-600',
      title: 'Submission Rejected',
    },
    failed: {
      bg: 'bg-rose-50 border-rose-200 text-rose-900',
      icon: XCircle,
      iconColor: 'text-rose-600',
      title: 'Processing Failed',
    },
  };

  const cfg = badgeConfig[result.status] || {
    bg: 'bg-slate-50 border-slate-200 text-slate-900',
    icon: Clock,
    iconColor: 'text-slate-600',
    title: `Submission: ${result.status}`,
  };
  const IconComponent = cfg.icon;
  const subId = result.submission_id ?? result.id;

  return (
    <div className={`rounded-2xl border p-5 shadow-sm transition ${cfg.bg}`}>
      <div className="flex items-start justify-between">
        <div className="flex items-center space-x-3">
          <div className="rounded-xl bg-white p-2 shadow-xs border border-slate-200/50">
            <IconComponent className={`h-6 w-6 ${cfg.iconColor}`} />
          </div>
          <div>
            <div className="flex items-center space-x-2">
              <h3 className="font-bold text-slate-900 text-sm">{cfg.title}</h3>
              <span className="rounded-full bg-white px-2 py-0.5 text-[10px] font-extrabold uppercase tracking-wider text-slate-800 border border-slate-200">
                {result.status}
              </span>
            </div>
            <p className="text-xs text-slate-700 mt-0.5">
              {result.message || result.review_notes || 'Submission recorded.'}
            </p>
          </div>
        </div>

        {onDismiss && (
          <button
            type="button"
            onClick={onDismiss}
            className="text-slate-500 hover:text-slate-800 text-xs font-semibold px-2 py-1"
          >
            Dismiss
          </button>
        )}
      </div>

      {result.extraction && (
        <div className="mt-4 rounded-xl bg-white/95 p-4 border border-slate-200/80 space-y-3">
          <div className="flex items-center justify-between border-b border-slate-100 pb-2">
            <span className="text-xs font-bold uppercase tracking-wider text-slate-400 flex items-center space-x-1">
              <ShieldCheck className="h-3.5 w-3.5 text-sky-600" />
              <span>Extracted Payment Claim</span>
            </span>
            {subId !== undefined && (
              <span className="font-mono text-[10px] text-slate-400">Submission #{subId}</span>
            )}
          </div>

          <div className="grid grid-cols-2 gap-3 sm:grid-cols-4 text-xs">
            <div className="rounded-lg bg-slate-50 p-2.5 border border-slate-100">
              <span className="text-[10px] font-semibold uppercase text-slate-400 flex items-center space-x-1">
                <IndianRupee className="h-3 w-3" />
                <span>Amount</span>
              </span>
              <p className="mt-1 text-sm font-black text-slate-900">
                {formatInrAmount(result.extraction.amount, 'Not extracted')}
              </p>
            </div>

            <div className="rounded-lg bg-slate-50 p-2.5 border border-slate-100">
              <span className="text-[10px] font-semibold uppercase text-slate-400 flex items-center space-x-1">
                <Hash className="h-3 w-3" />
                <span>UTR / Ref</span>
              </span>
              <p className="mt-1 font-mono text-xs font-bold text-slate-800 truncate">
                {formatOptionalText(result.extraction.utr, 'Not extracted')}
              </p>
            </div>

            <div className="rounded-lg bg-slate-50 p-2.5 border border-slate-100">
              <span className="text-[10px] font-semibold uppercase text-slate-400 flex items-center space-x-1">
                <Calendar className="h-3 w-3" />
                <span>Date</span>
              </span>
              <p className="mt-1 text-xs font-bold text-slate-800">
                {formatOptionalText(result.extraction.transaction_date, 'Not extracted')}
              </p>
            </div>

            <div className="rounded-lg bg-slate-50 p-2.5 border border-slate-100">
              <span className="text-[10px] font-semibold uppercase text-slate-400 flex items-center space-x-1">
                <Building className="h-3 w-3" />
                <span>Recipient</span>
              </span>
              <p className="mt-1 text-xs font-bold text-slate-800 truncate">
                {result.extraction.recipient || 'N/A'}
              </p>
            </div>
          </div>

          {result.decision_case && (
            <div className="pt-2 border-t border-slate-100 flex items-center justify-between text-xs">
              <span className="text-slate-500">Reconciliation Case:</span>
              <span className="font-mono font-bold text-indigo-700 bg-indigo-50 px-2 py-0.5 rounded">
                {result.decision_case}
              </span>
            </div>
          )}
        </div>
      )}
    </div>
  );
}
