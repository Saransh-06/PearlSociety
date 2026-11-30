'use client';

import React, { useState, useRef } from 'react';
import {
  UploadCloud,
  Sparkles,
  RefreshCw,
  AlertTriangle,
  X,
  FileText,
  ShieldAlert,
} from 'lucide-react';
import {
  ApiError,
  ResidentFlatSummary,
  UploadSubmissionResponse,
  uploadPaymentProof,
} from '@/lib/api-client';

interface ScreenshotUploaderProps {
  societyId: number;
  flats: ResidentFlatSummary[];
  onUploadComplete: (result: UploadSubmissionResponse) => void;
  societyUpi?: string;
}

const ALLOWED_TYPES = ['image/png', 'image/jpeg', 'image/webp', 'application/pdf'];
const MAX_SIZE_BYTES = 5 * 1024 * 1024;

export function ScreenshotUploader({
  societyId,
  flats,
  onUploadComplete,
  societyUpi,
}: ScreenshotUploaderProps) {
  const [dragActive, setDragActive] = useState(false);
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [selectedFlatId, setSelectedFlatId] = useState<number | undefined>(
    flats.find((f) => f.is_primary)?.flat_id ?? flats[0]?.flat_id
  );
  const [hintText, setHintText] = useState('');
  const [idempotencyKey, setIdempotencyKey] = useState<string | null>(null);
  const [isProcessing, setIsProcessing] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const validateAndSelectFile = (file: File): string | null => {
    setErrorMessage(null);
    if (!ALLOWED_TYPES.includes(file.type)) {
      setErrorMessage(`Unsupported format (${file.type || 'unknown'}). Allowed: PNG, JPEG, WEBP, PDF.`);
      return null;
    }
    if (file.size === 0) {
      setErrorMessage('Selected file is empty.');
      return null;
    }
    if (file.size > MAX_SIZE_BYTES) {
      setErrorMessage(`File size ${(file.size / 1024 / 1024).toFixed(2)} MB exceeds the 5 MB limit.`);
      return null;
    }
    if (previewUrl) URL.revokeObjectURL(previewUrl);
    setSelectedFile(file);
    setPreviewUrl(file.type.startsWith('image/') ? URL.createObjectURL(file) : null);
    const key = typeof crypto !== 'undefined' && crypto.randomUUID
      ? crypto.randomUUID()
      : `${Date.now()}-${Math.random().toString(36).slice(2)}`;
    setIdempotencyKey(key);
    return key;
  };

  const processUpload = async (file: File, idemKey: string) => {
    setIsProcessing(true);
    setErrorMessage(null);
    try {
      const result = await uploadPaymentProof(societyId, file, {
        flatId: selectedFlatId,
        hintText: hintText.trim() || undefined,
        idempotencyKey: idemKey,
      });
      onUploadComplete(result);
    } catch (err) {
      if (err instanceof ApiError) {
        setErrorMessage(err.message);
      } else {
        setErrorMessage('Network error while uploading payment proof. You can safely retry.');
      }
    } finally {
      setIsProcessing(false);
    }
  };

  const handleFileChosen = (file: File) => {
    const key = validateAndSelectFile(file);
    if (key) {
      processUpload(file, key);
    }
  };

  const handleDrop = (e: React.DragEvent) => {
    e.preventDefault();
    e.stopPropagation();
    setDragActive(false);
    if (e.dataTransfer.files?.[0]) {
      handleFileChosen(e.dataTransfer.files[0]);
    }
  };

  const clearSelection = () => {
    if (previewUrl) URL.revokeObjectURL(previewUrl);
    setSelectedFile(null);
    setPreviewUrl(null);
    setIdempotencyKey(null);
    setErrorMessage(null);
    if (fileInputRef.current) fileInputRef.current.value = '';
  };

  return (
    <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm space-y-4">
      <div className="flex items-center justify-between pb-3 border-b border-slate-100">
        <div>
          <h2 className="text-base font-bold text-slate-900">
            Upload Payment Proof
          </h2>
          <p className="text-xs text-slate-500">
            PNG, JPEG, WEBP, or PDF receipt (max 5 MB){societyUpi ? ` • Pay to ${societyUpi}` : ''}
          </p>
        </div>
        <span className="inline-flex items-center rounded-full bg-sky-50 px-2.5 py-1 text-xs font-semibold text-sky-700">
          <Sparkles className="mr-1.5 h-3.5 w-3.5" /> AI Extraction
        </span>
      </div>

      <div className="flex items-start space-x-2 rounded-xl border border-amber-200 bg-amber-50/70 p-3 text-xs text-amber-900">
        <ShieldAlert className="h-4 w-4 shrink-0 mt-0.5 text-amber-600" />
        <span>
          A screenshot or PDF is a <strong>payment claim</strong> only. A UTR match queues your submission for review—only an admin or treasurer approval backed by a matching bank statement record credits your ledger.
        </span>
      </div>

      {flats.length > 1 && (
        <div>
          <label htmlFor="upload-flat" className="block text-xs font-semibold text-slate-700 mb-1">
            Flat / Unit
          </label>
          <select
            id="upload-flat"
            value={selectedFlatId ?? ''}
            onChange={(e) => setSelectedFlatId(Number(e.target.value))}
            disabled={isProcessing}
            className="w-full rounded-xl border border-slate-300 px-3 py-2 text-xs font-semibold focus:border-sky-500 focus:outline-none"
          >
            {flats.map((f) => (
              <option key={f.flat_id} value={f.flat_id}>
                {f.unit_number} (Due: ₹{Number(f.outstanding_balance || 0).toLocaleString('en-IN')})
              </option>
            ))}
          </select>
        </div>
      )}

      <div>
        <label htmlFor="upload-hint" className="block text-xs font-semibold text-slate-700 mb-1">
          Optional Note / Reference Hint
        </label>
        <input
          id="upload-hint"
          type="text"
          value={hintText}
          onChange={(e) => setHintText(e.target.value)}
          disabled={isProcessing}
          placeholder="Optional note for reviewer (e.g., paid for Nov maintenance)"
          className="w-full rounded-xl border border-slate-300 px-3 py-2 text-xs focus:border-sky-500 focus:outline-none"
        />
      </div>

      <div
        role="button"
        tabIndex={0}
        aria-label="Upload payment proof file"
        onKeyDown={(e) => {
          if ((e.key === 'Enter' || e.key === ' ') && !isProcessing) {
            fileInputRef.current?.click();
          }
        }}
        onDragOver={(e) => { e.preventDefault(); setDragActive(true); }}
        onDragLeave={(e) => { e.preventDefault(); setDragActive(false); }}
        onDrop={handleDrop}
        onClick={() => !isProcessing && fileInputRef.current?.click()}
        className={`relative flex flex-col items-center justify-center rounded-2xl border-2 border-dashed p-7 text-center transition cursor-pointer ${
          dragActive
            ? 'border-sky-500 bg-sky-50/70'
            : isProcessing
            ? 'border-indigo-300 bg-indigo-50/40'
            : 'border-slate-300 hover:border-sky-500 hover:bg-slate-50/80'
        }`}
      >
        <input
          ref={fileInputRef}
          type="file"
          accept="image/png,image/jpeg,image/webp,application/pdf"
          className="hidden"
          onChange={(e) => e.target.files?.[0] && handleFileChosen(e.target.files[0])}
          disabled={isProcessing}
        />

        {isProcessing ? (
          <div className="flex flex-col items-center space-y-2 py-3">
            <RefreshCw className="h-9 w-9 animate-spin text-sky-600" />
            <p className="font-bold text-slate-900 text-sm">Uploading & Extracting Payment Details...</p>
            <p className="text-xs text-slate-500">Checking file integrity, extracting UTR & matching against bank feed</p>
          </div>
        ) : selectedFile ? (
          <div className="flex flex-col items-center space-y-2">
            {previewUrl ? (
              <div className="relative h-24 w-24 overflow-hidden rounded-xl border border-slate-200">
                <img src={previewUrl} alt="Proof preview" className="h-full w-full object-cover" />
              </div>
            ) : (
              <FileText className="h-10 w-10 text-sky-600" />
            )}
            <div className="flex items-center space-x-2 text-xs">
              <span className="font-semibold text-slate-800">{selectedFile.name}</span>
              <button
                type="button"
                aria-label="Clear selected file"
                onClick={(e) => { e.stopPropagation(); clearSelection(); }}
                className="rounded-full bg-slate-200 p-1 text-slate-700 hover:bg-slate-300"
              >
                <X className="h-3 w-3" />
              </button>
            </div>
            <p className="text-[11px] text-slate-400">Click or drop another file to upload</p>
          </div>
        ) : (
          <div className="flex flex-col items-center space-y-2">
            <div className="rounded-2xl bg-sky-50 p-3 text-sky-600">
              <UploadCloud className="h-7 w-7" />
            </div>
            <p className="text-sm font-bold text-slate-800">Click to browse or drop payment proof</p>
            <p className="text-xs text-slate-500">PNG, JPEG, WEBP, or PDF up to 5 MB</p>
          </div>
        )}
      </div>

      {errorMessage && (
        <div role="alert" className="flex items-center justify-between rounded-xl bg-rose-50 p-3 text-xs text-rose-700 border border-rose-200">
          <div className="flex items-center space-x-2">
            <AlertTriangle className="h-4 w-4 shrink-0" />
            <span>{errorMessage}</span>
          </div>
          {selectedFile && idempotencyKey && !isProcessing && (
            <button
              type="button"
              onClick={() => processUpload(selectedFile, idempotencyKey)}
              className="ml-3 shrink-0 rounded-lg bg-rose-600 px-2.5 py-1 font-bold text-white hover:bg-rose-700"
            >
              Retry
            </button>
          )}
        </div>
      )}
    </div>
  );
}
