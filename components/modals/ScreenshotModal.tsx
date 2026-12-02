'use client';

import React, { useEffect, useState } from 'react';
import { X, ShieldCheck, Check, AlertCircle, RefreshCw } from 'lucide-react';
import {
  ApiError,
  BankTransactionRecord,
  SubmissionRecord,
  fetchProofBlobUrl,
} from '@/lib/api-client';

interface ApprovePayload {
  bank_transaction_id?: number;
  notes?: string;
  verified_utr?: string;
  verified_amount?: number;
  verified_date?: string;
}

interface ScreenshotModalProps {
  isOpen: boolean;
  societyId: number;
  submission: SubmissionRecord | null;
  unconsumedBankTransactions?: BankTransactionRecord[];
  canDecide?: boolean;
  onApprove?: (submissionId: number, payload: ApprovePayload) => Promise<void>;
  onReject?: (submissionId: number, reason: string) => Promise<void>;
  onClose: () => void;
}

export function ScreenshotModal({
  isOpen,
  societyId,
  submission,
  unconsumedBankTransactions = [],
  canDecide = false,
  onApprove,
  onReject,
  onClose,
}: ScreenshotModalProps) {
  const [proofUrl, setProofUrl] = useState<string | null>(null);
  const [proofMime, setProofMime] = useState<string>('');
  const [loadingProof, setLoadingProof] = useState(false);
  const [proofError, setProofError] = useState<string | null>(null);

  const [selectedBankTxId, setSelectedBankTxId] = useState<number | ''>('');
  const [verifiedAmount, setVerifiedAmount] = useState('');
  const [verifiedUtr, setVerifiedUtr] = useState('');
  const [verifiedDate, setVerifiedDate] = useState('');
  const [approvalNotes, setApprovalNotes] = useState('');
  const [rejectReason, setRejectReason] = useState('');
  const [actionError, setActionError] = useState<string | null>(null);
  const [submitting, setSubmitting] = useState(false);

  useEffect(() => {
    if (!isOpen || !submission) return;
    setSelectedBankTxId(submission.matched_bank_tx_id ?? '');
    setVerifiedAmount(submission.extracted_amount !== null && submission.extracted_amount !== undefined ? String(submission.extracted_amount) : '');
    setVerifiedUtr(submission.extracted_utr ?? '');
    setVerifiedDate(submission.extracted_date ?? '');
    setApprovalNotes('');
    setRejectReason('');
    setActionError(null);

    let active = true;
    let createdUrl: string | null = null;
    setLoadingProof(true);
    setProofError(null);

    fetchProofBlobUrl(societyId, submission.id)
      .then((res) => {
        if (!active) {
          URL.revokeObjectURL(res.url);
          return;
        }
        createdUrl = res.url;
        setProofUrl(res.url);
        setProofMime(res.mimeType);
      })
      .catch((err) => {
        if (active) setProofError(err instanceof ApiError ? err.message : 'Unable to load proof file');
      })
      .finally(() => {
        if (active) setLoadingProof(false);
      });

    return () => {
      active = false;
      if (createdUrl) URL.revokeObjectURL(createdUrl);
      setProofUrl(null);
    };
  }, [isOpen, societyId, submission]);

  if (!isOpen || !submission) return null;

  const isActionable = canDecide && (submission.status === 'matched' || submission.status === 'pending_review');

  const handleApprove = async () => {
    if (!onApprove) return;
    setActionError(null);
    const parsedAmount = verifiedAmount.trim() !== '' ? Number(verifiedAmount.trim()) : undefined;
    if (parsedAmount !== undefined && (!Number.isFinite(parsedAmount) || parsedAmount <= 0)) {
      setActionError('Verified amount must be a positive number.');
      return;
    }
    if (verifiedDate.trim() !== '' && !/^\d{4}-\d{2}-\d{2}$/.test(verifiedDate.trim())) {
      setActionError('Verified date must use YYYY-MM-DD format.');
      return;
    }
    setSubmitting(true);
    try {
      await onApprove(submission.id, {
        bank_transaction_id: selectedBankTxId === '' ? undefined : Number(selectedBankTxId),
        notes: approvalNotes.trim() || undefined,
        verified_utr: verifiedUtr.trim() || undefined,
        verified_amount: parsedAmount,
        verified_date: verifiedDate.trim() || undefined,
      });
      onClose();
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : 'Approval failed');
    } finally {
      setSubmitting(false);
    }
  };

  const handleReject = async () => {
    if (!onReject) return;
    if (!rejectReason.trim()) {
      setActionError('A rejection reason is required.');
      return;
    }
    setActionError(null);
    setSubmitting(true);
    try {
      await onReject(submission.id, rejectReason.trim());
      onClose();
    } catch (err) {
      setActionError(err instanceof ApiError ? err.message : 'Rejection failed');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div
      role="dialog"
      aria-modal="true"
      aria-label="Payment Proof Inspection"
      className="fixed inset-0 z-50 flex items-center justify-center bg-slate-900/60 p-4 backdrop-blur-xs"
    >
      <div className="relative flex max-h-[92vh] w-full max-w-5xl flex-col overflow-hidden rounded-2xl bg-white shadow-2xl border border-slate-200">
        <div className="flex items-center justify-between border-b border-slate-200 px-6 py-4">
          <div>
            <h3 className="text-base font-bold text-slate-900">
              Payment Proof & Reconciliation Audit
            </h3>
            <p className="text-xs text-slate-500">
              Submission #{submission.id} • Flat {submission.unit_number || submission.flat_id}
            </p>
          </div>
          <button
            type="button"
            aria-label="Close modal"
            onClick={onClose}
            className="rounded-lg p-1.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700"
          >
            <X className="h-5 w-5" />
          </button>
        </div>

        <div className="grid grid-cols-1 md:grid-cols-12 overflow-y-auto">
          <div className="flex items-center justify-center bg-slate-950 p-6 md:col-span-7 min-h-[300px]">
            {loadingProof ? (
              <div className="flex flex-col items-center space-y-2 text-slate-400 text-xs">
                <RefreshCw className="h-6 w-6 animate-spin" />
                <span>Loading private payment proof...</span>
              </div>
            ) : proofError ? (
              <div className="text-center text-xs text-rose-400 p-4">{proofError}</div>
            ) : proofUrl && proofMime === 'application/pdf' ? (
              <iframe title="Payment Proof PDF" src={proofUrl} className="h-[58vh] w-full rounded-lg bg-white" />
            ) : proofUrl ? (
              <img src={proofUrl} alt="Payment proof" className="max-h-[58vh] w-auto object-contain rounded-lg" />
            ) : null}
          </div>

          <div className="p-6 md:col-span-5 space-y-4 bg-slate-50/60">
            <div className="flex items-center justify-between">
              <span className="rounded-full bg-slate-200 px-2.5 py-0.5 text-xs font-bold uppercase text-slate-800">
                {submission.status}
              </span>
              <span className="text-[11px] text-slate-500">
                {new Date(submission.created_at).toLocaleString()}
              </span>
            </div>

            <div className="rounded-xl bg-white p-4 border border-slate-200 space-y-2.5 text-xs">
              <div className="flex items-center justify-between gap-2">
                <h4 className="font-bold uppercase tracking-wider text-slate-500 flex items-center space-x-1.5">
                  <ShieldCheck className="h-4 w-4 text-sky-600" />
                  <span>AI-Assisted Extraction</span>
                </h4>
                <span className="rounded-full bg-sky-50 px-2 py-0.5 text-[10px] font-semibold text-sky-700 border border-sky-200">
                  {isActionable ? 'Verify & Edit' : 'Advisory'}
                </span>
              </div>
              <p className="text-[11px] text-slate-500">
                Extracted values are AI-assisted and advisory only. Verify against the proof and bank statement before approving.
              </p>
              <div className="flex justify-between py-1 border-b border-slate-100">
                <span className="text-slate-500">Resident</span>
                <span className="font-semibold text-slate-900">{submission.resident_name || '—'}</span>
              </div>
              {isActionable ? (
                <div className="space-y-2 pt-1">
                  <div>
                    <label htmlFor="modal-verified-amount" className="block text-[11px] font-semibold text-slate-600 mb-0.5">
                      Amount (₹)
                    </label>
                    <input
                      id="modal-verified-amount"
                      type="number"
                      step="0.01"
                      min="0"
                      value={verifiedAmount}
                      onChange={(e) => setVerifiedAmount(e.target.value)}
                      placeholder="Unreadable — enter amount"
                      className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-xs font-semibold text-slate-900"
                    />
                  </div>
                  <div>
                    <label htmlFor="modal-verified-utr" className="block text-[11px] font-semibold text-slate-600 mb-0.5">
                      UTR / Reference
                    </label>
                    <input
                      id="modal-verified-utr"
                      type="text"
                      value={verifiedUtr}
                      onChange={(e) => setVerifiedUtr(e.target.value)}
                      placeholder="Unreadable — enter UTR"
                      className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-xs font-mono font-semibold text-slate-900"
                    />
                  </div>
                  <div>
                    <label htmlFor="modal-verified-date" className="block text-[11px] font-semibold text-slate-600 mb-0.5">
                      Transaction Date (YYYY-MM-DD)
                    </label>
                    <input
                      id="modal-verified-date"
                      type="date"
                      value={verifiedDate}
                      onChange={(e) => setVerifiedDate(e.target.value)}
                      className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-xs text-slate-900"
                    />
                  </div>
                </div>
              ) : (
                <>
                  <div className="flex justify-between py-1 border-b border-slate-100">
                    <span className="text-slate-500">Amount</span>
                    <span className="font-extrabold text-slate-900">
                      {submission.extracted_amount !== null ? `₹${Number(submission.extracted_amount).toLocaleString('en-IN')}` : 'Unreadable'}
                    </span>
                  </div>
                  <div className="flex justify-between py-1 border-b border-slate-100">
                    <span className="text-slate-500">UTR</span>
                    <span className="font-mono font-bold text-slate-900">{submission.extracted_utr || 'Unreadable'}</span>
                  </div>
                  <div className="flex justify-between py-1">
                    <span className="text-slate-500">Date</span>
                    <span className="font-medium text-slate-800">{submission.extracted_date || 'N/A'}</span>
                  </div>
                </>
              )}
              {submission.matched_bank_tx_id && (
                <div className="rounded-lg bg-emerald-50 border border-emerald-200 px-2.5 py-1.5 text-[11px] text-emerald-800">
                  Proposed bank match: <span className="font-bold">#{submission.matched_bank_tx_id}</span> (requires your explicit approval)
                </div>
              )}
            </div>

            {submission.review_notes && (
              <div className="rounded-xl bg-white p-3 border border-slate-200 text-xs text-slate-600">
                <span className="font-bold text-slate-800 block mb-0.5">Notes:</span>
                {submission.review_notes}
              </div>
            )}

            {isActionable && (
              <div className="rounded-xl bg-white p-4 border border-slate-200 space-y-3 text-xs">
                <h4 className="font-bold text-slate-900">Admin / Treasurer Decision</h4>

                {actionError && (
                  <div role="alert" className="flex items-start space-x-1.5 rounded-lg bg-rose-50 p-2.5 text-rose-700 border border-rose-200">
                    <AlertCircle className="h-4 w-4 shrink-0 mt-0.5" />
                    <span>{actionError}</span>
                  </div>
                )}

                <div>
                  <label htmlFor="modal-bank-tx" className="block font-semibold text-slate-700 mb-1">
                    Matching Unconsumed Bank Transaction
                  </label>
                  <select
                    id="modal-bank-tx"
                    value={selectedBankTxId}
                    onChange={(e) => setSelectedBankTxId(e.target.value ? Number(e.target.value) : '')}
                    className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-xs"
                  >
                    <option value="">Select bank transaction...</option>
                    {unconsumedBankTransactions.map((bt) => (
                      <option key={bt.id} value={bt.id}>
                        #{bt.id} • {bt.normalized_utr} • ₹{Number(bt.amount).toLocaleString('en-IN')} ({bt.transaction_date})
                      </option>
                    ))}
                  </select>
                </div>

                <div>
                  <label htmlFor="modal-notes" className="block font-semibold text-slate-700 mb-1">
                    Approval Notes (Optional)
                  </label>
                  <input
                    id="modal-notes"
                    type="text"
                    value={approvalNotes}
                    onChange={(e) => setApprovalNotes(e.target.value)}
                    placeholder="Verified against bank statement"
                    className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-xs"
                  />
                </div>

                <button
                  type="button"
                  disabled={submitting || selectedBankTxId === ''}
                  onClick={handleApprove}
                  className="w-full flex items-center justify-center space-x-1.5 rounded-xl bg-emerald-600 py-2 font-bold text-white hover:bg-emerald-700 disabled:opacity-50"
                >
                  <Check className="h-4 w-4" />
                  <span>Approve & Credit Ledger</span>
                </button>

                <div className="pt-2 border-t border-slate-100 space-y-2">
                  <label htmlFor="modal-reject-reason" className="block font-semibold text-slate-700">
                    Rejection Reason (Required to reject)
                  </label>
                  <input
                    id="modal-reject-reason"
                    type="text"
                    value={rejectReason}
                    onChange={(e) => setRejectReason(e.target.value)}
                    placeholder="Reason for rejecting claim..."
                    className="w-full rounded-lg border border-slate-300 px-2.5 py-1.5 text-xs"
                  />
                  <button
                    type="button"
                    disabled={submitting}
                    onClick={handleReject}
                    className="w-full rounded-xl bg-rose-600 py-2 font-bold text-white hover:bg-rose-700 disabled:opacity-50"
                  >
                    Reject Submission
                  </button>
                </div>
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
}
