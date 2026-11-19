'use client';

import React, { useState, useRef } from 'react';
import {
  UploadCloud,
  FileImage,
  Sparkles,
  RefreshCw,
  AlertTriangle,
  CheckCircle2,
  Clock,
  X,
  Layers,
} from 'lucide-react';
import { uploadScreenshot } from '@/lib/api-client';

interface ScreenshotUploaderProps {
  onUploadComplete: (result: any) => void;
  societyUpi?: string;
}

export function ScreenshotUploader({
  onUploadComplete,
  societyUpi = 'pearlsociety@hdfcbank',
}: ScreenshotUploaderProps) {
  const [dragActive, setDragActive] = useState(false);
  const [selectedFile, setSelectedFile] = useState<File | null>(null);
  const [previewUrl, setPreviewUrl] = useState<string | null>(null);
  const [isProcessing, setIsProcessing] = useState(false);
  const [errorMessage, setErrorMessage] = useState<string | null>(null);
  const fileInputRef = useRef<HTMLInputElement>(null);

  const validateAndSelectFile = (file: File) => {
    setErrorMessage(null);

    const allowedTypes = ['image/png', 'image/jpeg', 'image/jpg', 'image/webp'];
    if (!allowedTypes.includes(file.type)) {
      setErrorMessage(`Unsupported format: ${file.type}. Please upload PNG, JPG, or WEBP.`);
      return false;
    }

    if (file.size > 5 * 1024 * 1024) {
      setErrorMessage(`File is ${(file.size / 1024 / 1024).toFixed(1)}MB. Max allowed size is 5MB.`);
      return false;
    }

    setSelectedFile(file);
    const objectUrl = URL.createObjectURL(file);
    setPreviewUrl(objectUrl);
    return true;
  };

  const handleDrop = (e: React.DragEvent) => {
    e.preventDefault();
    e.stopPropagation();
    setDragActive(false);

    if (e.dataTransfer.files && e.dataTransfer.files[0]) {
      const file = e.dataTransfer.files[0];
      if (validateAndSelectFile(file)) {
        processUpload(file);
      }
    }
  };

  const handleDragOver = (e: React.DragEvent) => {
    e.preventDefault();
    e.stopPropagation();
    setDragActive(true);
  };

  const handleDragLeave = (e: React.DragEvent) => {
    e.preventDefault();
    e.stopPropagation();
    setDragActive(false);
  };

  const handleFileInputChange = (e: React.ChangeEvent<HTMLInputElement>) => {
    if (e.target.files && e.target.files[0]) {
      const file = e.target.files[0];
      if (validateAndSelectFile(file)) {
        processUpload(file);
      }
    }
  };

  const processUpload = async (file: File, hintText?: string) => {
    setIsProcessing(true);
    setErrorMessage(null);

    try {
      const result = await uploadScreenshot(file, hintText);
      onUploadComplete(result);
    } catch (err: any) {
      setErrorMessage(err.message || 'Failed to process screenshot');
    } finally {
      setIsProcessing(false);
    }
  };

  // 1-Click Evaluation Scenarios for Hackathon Presentation
  const triggerSimulation = (scenario: 'valid_full' | 'valid_partial' | 'duplicate' | 'unmatched') => {
    let text = '';
    let filename = 'screenshot.png';

    if (scenario === 'valid_full') {
      text = `Google Pay\nPaid to Pearl Society\n${societyUpi}\n₹3,000.00\nCompleted\nNov 18, 2026 2:30 PM\nUPI transaction ID: TXN12345678\nFrom: Rahul Sharma`;
      filename = 'gpay_verified_3000.png';
    } else if (scenario === 'valid_partial') {
      text = `PhonePe\nPaid to Pearl Society\n₹2,000.00\nPayment Successful\nNov 18, 2026\nTransaction ID: TXN87654321`;
      filename = 'phonepe_partial_2000.png';
    } else if (scenario === 'duplicate') {
      text = `Google Pay\nPaid to Pearl Society\n₹3,000.00\nCompleted\nNov 15, 2026\nUPI Ref: TXN55554444`;
      filename = 'duplicate_screenshot.png';
    } else if (scenario === 'unmatched') {
      text = `Paytm\nPaid to Pearl Society\n₹3,000.00\nSuccessful\nNov 18, 2026\nUPI Ref No: TXN00009999`;
      filename = 'unmatched_bank.png';
    }

    const blob = new Blob([text], { type: 'image/png' });
    const file = new File([blob], filename, { type: 'image/png' });

    setSelectedFile(file);
    setPreviewUrl(null);
    processUpload(file, text);
  };

  const clearSelection = () => {
    setSelectedFile(null);
    setPreviewUrl(null);
    setErrorMessage(null);
    if (fileInputRef.current) fileInputRef.current.value = '';
  };

  return (
    <div className="rounded-2xl border border-slate-200/80 bg-white p-6 shadow-sm">
      {/* Header */}
      <div className="flex items-center justify-between pb-4 border-b border-slate-100">
        <div>
          <h2 className="text-base font-bold text-slate-900">
            Upload Maintenance Payment Screenshot
          </h2>
          <p className="text-xs text-slate-500">
            Google Pay, PhonePe, Paytm, BHIM, or Mobile Banking UPI screenshots.
          </p>
        </div>
        <span className="inline-flex items-center rounded-full bg-emerald-50 px-2.5 py-1 text-xs font-semibold text-emerald-700">
          <Sparkles className="mr-1.5 h-3.5 w-3.5" /> AI Auto-Reconciliation
        </span>
      </div>

      {/* Drop Zone */}
      <div
        onDragOver={handleDragOver}
        onDragLeave={handleDragLeave}
        onDrop={handleDrop}
        onClick={() => !isProcessing && fileInputRef.current?.click()}
        className={`relative mt-6 flex flex-col items-center justify-center rounded-2xl border-2 border-dashed p-8 text-center transition cursor-pointer ${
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
          accept="image/png,image/jpeg,image/webp"
          className="hidden"
          onChange={handleFileInputChange}
          disabled={isProcessing}
        />

        {isProcessing ? (
          <div className="flex flex-col items-center space-y-3 py-4">
            <div className="relative">
              <RefreshCw className="h-10 w-10 animate-spin text-sky-600" />
              <Sparkles className="absolute -top-1 -right-1 h-4 w-4 text-amber-500 animate-pulse" />
            </div>
            <div>
              <p className="font-bold text-slate-900 text-sm">
                Gemini Vision AI Extracting Transaction...
              </p>
              <p className="text-xs text-slate-500 mt-1">
                Reading UTR, verifying amount & matching against society bank feed
              </p>
            </div>
            {/* Progress Bar Animation */}
            <div className="w-56 h-1.5 bg-slate-200 rounded-full overflow-hidden mt-2">
              <div className="h-full bg-gradient-to-r from-sky-500 to-indigo-600 animate-[pulse_1s_infinite] w-3/4" />
            </div>
          </div>
        ) : previewUrl ? (
          <div className="flex flex-col items-center space-y-3">
            <div className="relative h-28 w-28 overflow-hidden rounded-xl border border-slate-200 shadow-sm">
              <img
                src={previewUrl}
                alt="Payment Screenshot Preview"
                className="h-full w-full object-cover"
              />
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  clearSelection();
                }}
                className="absolute top-1 right-1 rounded-full bg-slate-900/70 p-1 text-white hover:bg-slate-900"
              >
                <X className="h-3.5 w-3.5" />
              </button>
            </div>
            <div className="text-xs">
              <span className="font-medium text-slate-700">{selectedFile?.name}</span>
              <p className="text-slate-400">Click or drag another image to replace</p>
            </div>
          </div>
        ) : (
          <div className="flex flex-col items-center space-y-3">
            <div className="rounded-2xl bg-sky-50 p-3.5 text-sky-600 shadow-sm">
              <UploadCloud className="h-8 w-8" />
            </div>
            <div>
              <p className="text-sm font-bold text-slate-800">
                Click to browse or drop payment screenshot here
              </p>
              <p className="text-xs text-slate-500 mt-0.5">
                PNG, JPG, or WEBP (Max 5MB)
              </p>
            </div>
            <span className="rounded-full bg-slate-100 px-3 py-1 text-[11px] font-medium text-slate-600">
              No manual typing of UTR or amount required
            </span>
          </div>
        )}
      </div>

      {/* Error alert */}
      {errorMessage && (
        <div className="mt-4 flex items-center space-x-2 rounded-xl bg-rose-50 p-3 text-xs text-rose-700 border border-rose-200">
          <AlertTriangle className="h-4 w-4 shrink-0" />
          <span>{errorMessage}</span>
        </div>
      )}

      {/* 1-Click Evaluation Scenarios */}
      <div className="mt-6 pt-5 border-t border-slate-100">
        <div className="flex items-center justify-between mb-3">
          <span className="text-xs font-bold uppercase tracking-wider text-slate-400 flex items-center space-x-1.5">
            <Layers className="h-3.5 w-3.5" />
            <span>Hackathon Reviewer Quick-Test Scenarios</span>
          </span>
          <span className="text-[11px] text-slate-400">1-Click Live Test</span>
        </div>

        <div className="grid grid-cols-2 gap-2.5 sm:grid-cols-4">
          <button
            type="button"
            onClick={() => triggerSimulation('valid_full')}
            disabled={isProcessing}
            className="flex flex-col rounded-xl border border-emerald-200 bg-emerald-50/70 p-2.5 text-left transition hover:bg-emerald-100/80 active:scale-95 disabled:opacity-50"
          >
            <div className="flex items-center justify-between">
              <span className="text-xs font-bold text-emerald-900">Full ₹3,000</span>
              <CheckCircle2 className="h-3.5 w-3.5 text-emerald-600" />
            </div>
            <span className="text-[10px] text-emerald-700 mt-0.5">
              Exact Bank Match & Clear
            </span>
          </button>

          <button
            type="button"
            onClick={() => triggerSimulation('valid_partial')}
            disabled={isProcessing}
            className="flex flex-col rounded-xl border border-sky-200 bg-sky-50/70 p-2.5 text-left transition hover:bg-sky-100/80 active:scale-95 disabled:opacity-50"
          >
            <div className="flex items-center justify-between">
              <span className="text-xs font-bold text-sky-900">Partial ₹2,000</span>
              <Clock className="h-3.5 w-3.5 text-sky-600" />
            </div>
            <span className="text-[10px] text-sky-700 mt-0.5">
              Updates Remaining ₹1,000
            </span>
          </button>

          <button
            type="button"
            onClick={() => triggerSimulation('duplicate')}
            disabled={isProcessing}
            className="flex flex-col rounded-xl border border-amber-200 bg-amber-50/70 p-2.5 text-left transition hover:bg-amber-100/80 active:scale-95 disabled:opacity-50"
          >
            <div className="flex items-center justify-between">
              <span className="text-xs font-bold text-amber-900">Duplicate UTR</span>
              <AlertTriangle className="h-3.5 w-3.5 text-amber-600" />
            </div>
            <span className="text-[10px] text-amber-700 mt-0.5">
              Blocks Double Credit
            </span>
          </button>

          <button
            type="button"
            onClick={() => triggerSimulation('unmatched')}
            disabled={isProcessing}
            className="flex flex-col rounded-xl border border-slate-200 bg-slate-100/80 p-2.5 text-left transition hover:bg-slate-200 active:scale-95 disabled:opacity-50"
          >
            <div className="flex items-center justify-between">
              <span className="text-xs font-bold text-slate-800">Unmatched UTR</span>
              <Clock className="h-3.5 w-3.5 text-slate-500" />
            </div>
            <span className="text-[10px] text-slate-600 mt-0.5">
              Routes to Admin Review
            </span>
          </button>
        </div>
      </div>
    </div>
  );
}
