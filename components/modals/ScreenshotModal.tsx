import React from 'react';
import { X, ExternalLink, ShieldCheck, Hash, IndianRupee, Calendar } from 'lucide-react';

interface ScreenshotModalProps {
  isOpen: boolean;
  onClose: () => void;
  submission: {
    id: string;
    flat_label?: string;
    resident_name?: string;
    screenshot_url: string;
    extracted_amount: number | null;
    extracted_utr: string | null;
    extracted_date: string | null;
    status: string;
    review_notes?: string;
    created_at: string;
  } | null;
}

export function ScreenshotModal({ isOpen, onClose, submission }: ScreenshotModalProps) {
  if (!isOpen || !submission) return null;

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4 backdrop-blur-xs">
      <div className="relative flex max-h-[90vh] w-full max-w-4xl flex-col overflow-hidden rounded-2xl bg-white shadow-2xl border border-slate-200">
        {/* Header */}
        <div className="flex items-center justify-between border-b border-slate-200 px-6 py-4">
          <div>
            <h3 className="text-base font-bold text-slate-900">
              Payment Screenshot & AI Audit Inspection
            </h3>
            <p className="text-xs text-slate-500">
              Submission ID: <span className="font-mono">{submission.id}</span>
            </p>
          </div>
          <button
            onClick={onClose}
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700 transition"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        {/* Body: Two columns (Screenshot preview + Extracted claims) */}
        <div className="grid grid-cols-1 md:grid-cols-12 overflow-y-auto">
          {/* Screenshot view (7 cols) */}
          <div className="flex items-center justify-center bg-slate-950/90 p-6 md:col-span-7">
            <div className="relative max-h-[60vh] overflow-hidden rounded-xl border border-slate-800 shadow-lg">
              <img
                src={submission.screenshot_url}
                alt="Payment Screenshot"
                className="max-h-[55vh] w-auto object-contain"
                onError={(e) => {
                  // Fallback for demo mock paths
                  (e.target as HTMLElement).style.display = 'none';
                }}
              />
              <div className="p-4 text-center text-xs text-slate-400">
                <span>Original upload path: {submission.screenshot_url}</span>
              </div>
            </div>
          </div>

          {/* Audit Details (5 cols) */}
          <div className="p-6 md:col-span-5 space-y-5 bg-slate-50/50">
            <div>
              <span className="text-[11px] font-bold uppercase tracking-wider text-slate-400">
                Submission Status
              </span>
              <div className="mt-1 flex items-center space-x-2">
                <span
                  className={`rounded-full px-2.5 py-0.5 text-xs font-bold uppercase tracking-wider ${
                    submission.status === 'verified'
                      ? 'bg-emerald-100 text-emerald-800'
                      : submission.status === 'duplicate'
                      ? 'bg-amber-100 text-amber-800'
                      : submission.status === 'pending_review'
                      ? 'bg-rose-100 text-rose-800'
                      : 'bg-slate-200 text-slate-800'
                  }`}
                >
                  {submission.status}
                </span>
                <span className="text-xs text-slate-500">
                  {new Date(submission.created_at).toLocaleString()}
                </span>
              </div>
            </div>

            <div className="rounded-xl bg-white p-4 border border-slate-200/80 shadow-xs space-y-3">
              <h4 className="text-xs font-bold uppercase tracking-wider text-slate-500 flex items-center space-x-1.5">
                <ShieldCheck className="h-4 w-4 text-sky-600" />
                <span>Extracted Values</span>
              </h4>

              <div className="space-y-2 text-xs">
                <div className="flex justify-between py-1 border-b border-slate-100">
                  <span className="text-slate-500">Claimed Flat</span>
                  <span className="font-bold text-slate-900">{submission.flat_label || 'A-402'}</span>
                </div>
                <div className="flex justify-between py-1 border-b border-slate-100">
                  <span className="text-slate-500">Resident</span>
                  <span className="font-medium text-slate-800">{submission.resident_name || 'Rahul Sharma'}</span>
                </div>
                <div className="flex justify-between py-1 border-b border-slate-100">
                  <span className="text-slate-500">Amount</span>
                  <span className="font-extrabold text-emerald-600">
                    ₹{submission.extracted_amount?.toLocaleString('en-IN') || 'Unreadable'}
                  </span>
                </div>
                <div className="flex justify-between py-1 border-b border-slate-100">
                  <span className="text-slate-500">UTR Number</span>
                  <span className="font-mono font-bold text-slate-900">
                    {submission.extracted_utr || 'Unreadable'}
                  </span>
                </div>
                <div className="flex justify-between py-1">
                  <span className="text-slate-500">Date</span>
                  <span className="font-medium text-slate-800">
                    {submission.extracted_date || 'N/A'}
                  </span>
                </div>
              </div>
            </div>

            {submission.review_notes && (
              <div className="rounded-xl bg-white p-3.5 border border-slate-200/80 text-xs">
                <span className="font-bold text-slate-700 block mb-1">Reconciliation Notes:</span>
                <p className="text-slate-600">{submission.review_notes}</p>
              </div>
            )}
          </div>
        </div>

        {/* Footer */}
        <div className="flex justify-end border-t border-slate-200 bg-white px-6 py-3">
          <button
            onClick={onClose}
            className="rounded-xl bg-slate-900 px-4 py-2 text-xs font-bold text-white hover:bg-slate-800 transition"
          >
            Close Audit View
          </button>
        </div>
      </div>
    </div>
  );
}
