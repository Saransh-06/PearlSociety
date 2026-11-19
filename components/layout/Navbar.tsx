'use client';

import React, { useState } from 'react';
import { Building2, User, ShieldCheck, Copy, Check, Bell } from 'lucide-react';

interface NavbarProps {
  currentRole: 'resident' | 'admin';
  onRoleChange: (role: 'resident' | 'admin') => void;
  societyName?: string;
  societyUpi?: string;
  userName?: string;
  userFlat?: string;
}

export function Navbar({
  currentRole,
  onRoleChange,
  societyName = 'Pearl Society',
  societyUpi = 'pearlsociety@hdfcbank',
  userName = 'Rahul Sharma',
  userFlat = 'A-402',
}: NavbarProps) {
  const [copied, setCopied] = useState(false);

  const handleCopyUpi = () => {
    navigator.clipboard.writeText(societyUpi);
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  };

  return (
    <header className="sticky top-0 z-30 border-b border-slate-200/80 bg-white/95 backdrop-blur-md">
      <div className="flex h-16 items-center justify-between px-4 sm:px-6 lg:px-8">
        {/* Brand & Society Tagline */}
        <div className="flex items-center space-x-3.5">
          <div className="flex h-10 w-10 items-center justify-center rounded-xl bg-gradient-to-tr from-sky-600 to-indigo-600 text-white shadow-md shadow-sky-500/20">
            <Building2 className="h-5 w-5" />
          </div>
          <div>
            <div className="flex items-center space-x-2">
              <span className="text-lg font-extrabold tracking-tight text-slate-900">
                PEARL SOCIETY
              </span>
              <span className="hidden sm:inline-flex rounded-full bg-sky-100 px-2 py-0.5 text-[10px] font-bold uppercase tracking-wider text-sky-800">
                REWIRED Hackathon
              </span>
            </div>
            <p className="text-[11px] font-medium text-slate-500">
              Smart Society. Seamless Payments.
            </p>
          </div>
        </div>

        {/* Center / Right controls */}
        <div className="flex items-center space-x-3 sm:space-x-4">
          {/* UPI Copy Chip */}
          <div className="hidden md:flex items-center space-x-2 rounded-full border border-slate-200 bg-slate-50 px-3 py-1 text-xs">
            <span className="text-slate-500 font-medium">Society UPI:</span>
            <span className="font-mono font-bold text-sky-700">{societyUpi}</span>
            <button
              onClick={handleCopyUpi}
              title="Copy UPI ID"
              className="text-slate-400 hover:text-slate-700 transition"
            >
              {copied ? (
                <Check className="h-3.5 w-3.5 text-emerald-600" />
              ) : (
                <Copy className="h-3.5 w-3.5" />
              )}
            </button>
          </div>

          {/* Role Mode Switcher */}
          <div className="flex items-center rounded-xl bg-slate-100 p-1">
            <button
              onClick={() => onRoleChange('resident')}
              className={`flex items-center space-x-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                currentRole === 'resident'
                  ? 'bg-white text-sky-700 shadow-sm'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              <User className="h-3.5 w-3.5" />
              <span className="hidden xs:inline">Resident</span>
              <span className="text-[10px] font-mono text-slate-400">({userFlat})</span>
            </button>

            <button
              onClick={() => onRoleChange('admin')}
              className={`flex items-center space-x-1.5 rounded-lg px-3 py-1.5 text-xs font-semibold transition ${
                currentRole === 'admin'
                  ? 'bg-white text-indigo-700 shadow-sm'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              <ShieldCheck className="h-3.5 w-3.5" />
              <span className="hidden xs:inline">Treasurer / Admin</span>
            </button>
          </div>

          {/* Notification bell */}
          <button
            title="Notifications"
            className="relative rounded-xl border border-slate-200 p-2 text-slate-500 hover:bg-slate-50 hover:text-slate-800 transition"
          >
            <Bell className="h-4 w-4" />
            <span className="absolute top-1.5 right-1.5 h-2 w-2 rounded-full bg-emerald-500 ring-2 ring-white" />
          </button>
        </div>
      </div>
    </header>
  );
}
