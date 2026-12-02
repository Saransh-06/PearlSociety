'use client';

import React, { useState, useEffect } from 'react';
import {
  Mail,
  KeyRound,
  UserCheck,
  AlertCircle,
  RefreshCw,
  ShieldCheck,
  User,
  Lock,
  Building2,
  FileCheck2,
  Landmark,
  Receipt,
  CircleCheck,
} from 'lucide-react';
import {
  ApiError,
  AuthSessionResponse,
  PublicBuildingOption,
  SocietySummary,
  adminForgotPassword,
  adminLogin,
  adminResetPassword,
  listPublicBuildings,
  listPublicSocieties,
  requestOtp,
  residentSignup,
  verifyOtp,
} from '@/lib/api-client';

interface AuthScreenProps {
  onAuthenticated: (session: AuthSessionResponse, selectedSocietyId?: number) => void;
  sessionExpiredMessage?: string | null;
}

export function AuthScreen({ onAuthenticated, sessionExpiredMessage }: AuthScreenProps) {
  const [roleChoice, setRoleChoice] = useState<'resident' | 'admin'>('resident');
  const [residentMode, setResidentMode] = useState<'login' | 'signup'>('login');
  const [step, setStep] = useState<'form' | 'otp'>('form');

  const [email, setEmail] = useState('');
  const [otp, setOtp] = useState('');

  const [fullName, setFullName] = useState('');
  const [phone, setPhone] = useState('');

  const [societies, setSocieties] = useState<SocietySummary[]>([]);
  const [selectedSocietyId, setSelectedSocietyId] = useState<number | ''>('');
  const [buildings, setBuildings] = useState<PublicBuildingOption[]>([]);
  const [selectedBuildingId, setSelectedBuildingId] = useState<number | ''>('');
  const [flatUnitNumber, setFlatUnitNumber] = useState('');
  const [loadingDirectory, setLoadingDirectory] = useState(false);

  const [password, setPassword] = useState('');
  const [adminResetMode, setAdminResetMode] = useState<'none' | 'request' | 'confirm'>('none');
  const [resetOtp, setResetOtp] = useState('');
  const [resetNewPassword, setResetNewPassword] = useState('');
  const [resetConfirmPassword, setResetConfirmPassword] = useState('');

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [info, setInfo] = useState<string | null>(null);
  const [cooldown, setCooldown] = useState(0);

  useEffect(() => {
    if (cooldown <= 0) return;
    const timer = setTimeout(() => setCooldown((c) => c - 1), 1000);
    return () => clearTimeout(timer);
  }, [cooldown]);

  useEffect(() => {
    (async () => {
      setLoadingDirectory(true);
      try {
        const list = await listPublicSocieties();
        setSocieties(list);
        if (list.length > 0) setSelectedSocietyId(list[0].id);
      } catch {
        setSocieties([]);
      } finally {
        setLoadingDirectory(false);
      }
    })();
  }, []);

  useEffect(() => {
    if (!selectedSocietyId) {
      setBuildings([]);
      setSelectedBuildingId('');
      return;
    }
    const sid = Number(selectedSocietyId);
    (async () => {
      try {
        const bldgs = await listPublicBuildings(sid);
        setBuildings(bldgs);
        setSelectedBuildingId(bldgs.length > 0 ? bldgs[0].id : '');
      } catch {
        setBuildings([]);
        setSelectedBuildingId('');
      }
    })();
  }, [selectedSocietyId]);

  const currentPurpose: 'login' | 'signup_verification' | 'admin_login' =
    roleChoice === 'admin'
      ? 'admin_login'
      : residentMode === 'signup'
      ? 'signup_verification'
      : 'login';

  const resetFlow = (nextRole: 'resident' | 'admin', nextResMode: 'login' | 'signup' = residentMode) => {
    setRoleChoice(nextRole);
    setResidentMode(nextResMode);
    setStep('form');
    setOtp('');
    setPassword('');
    setAdminResetMode('none');
    setResetOtp('');
    setResetNewPassword('');
    setResetConfirmPassword('');
    setError(null);
    setInfo(null);
  };

  const handleRequestSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setInfo(null);
    setLoading(true);
    try {
      if (roleChoice === 'admin') {
        if (!selectedSocietyId) {
          setError('Please select your society.');
          setLoading(false);
          return;
        }
        if (adminResetMode === 'request') {
          const res = await adminForgotPassword({
            society_id: Number(selectedSocietyId),
            email: email.trim(),
          });
          setInfo(res.message);
          setCooldown(res.resend_cooldown_seconds || 60);
          setAdminResetMode('confirm');
          setLoading(false);
          return;
        }
        if (adminResetMode === 'confirm') {
          if (resetNewPassword.length < 12) {
            setError('New password must be at least 12 characters.');
            setLoading(false);
            return;
          }
          if (resetNewPassword !== resetConfirmPassword) {
            setError('Passwords do not match.');
            setLoading(false);
            return;
          }
          const res = await adminResetPassword({
            society_id: Number(selectedSocietyId),
            email: email.trim(),
            otp: resetOtp.trim(),
            new_password: resetNewPassword,
          });
          setResetOtp('');
          setResetNewPassword('');
          setResetConfirmPassword('');
          setPassword('');
          setAdminResetMode('none');
          setInfo(res.message);
          setLoading(false);
          return;
        }
        const res = await adminLogin({
          society_id: Number(selectedSocietyId),
          email: email.trim(),
          password,
        });
        setPassword('');
        setInfo(res.message);
        setCooldown(res.resend_cooldown_seconds || 60);
        setStep('otp');
      } else if (residentMode === 'signup') {
        if (!selectedSocietyId || !flatUnitNumber.trim()) {
          setError('Please select your society and enter your flat number.');
          setLoading(false);
          return;
        }
        const res = await residentSignup({
          full_name: fullName.trim(),
          email: email.trim(),
          phone: phone.trim() || undefined,
          society_id: Number(selectedSocietyId),
          building_id: selectedBuildingId === '' ? undefined : Number(selectedBuildingId),
          flat_unit_number: flatUnitNumber.trim(),
        });
        setInfo(res.message);
        setCooldown(res.resend_cooldown_seconds || 60);
        setStep('otp');
      } else {
        const res = await requestOtp({ email: email.trim(), purpose: 'login' });
        setInfo(res.message);
        setCooldown(res.resend_cooldown_seconds || 60);
        setStep('otp');
      }
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Unable to reach authentication server');
    } finally {
      setLoading(false);
    }
  };

  const handleResend = async () => {
    if (cooldown > 0 || loading) return;
    setError(null);
    setLoading(true);
    try {
      const res = await requestOtp({ email: email.trim(), purpose: currentPurpose });
      setInfo(res.message);
      setCooldown(res.resend_cooldown_seconds || 60);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Unable to resend code');
    } finally {
      setLoading(false);
    }
  };

  const handleVerifySubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setLoading(true);
    try {
      const session = await verifyOtp({
        email: email.trim(),
        otp: otp.trim(),
        purpose: currentPurpose,
        society_id: roleChoice === 'admin' && selectedSocietyId ? Number(selectedSocietyId) : undefined,
      });
      onAuthenticated(session, selectedSocietyId ? Number(selectedSocietyId) : undefined);
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Verification failed');
    } finally {
      setLoading(false);
    }
  };

  const handleScenePointerMove = (event: React.PointerEvent<HTMLElement>) => {
    if (event.pointerType !== 'mouse' || window.matchMedia('(max-width: 640px), (pointer: coarse), (prefers-reduced-motion: reduce)').matches) return;
    const bounds = event.currentTarget.getBoundingClientRect();
    const x = (event.clientX - bounds.left) / bounds.width - 0.5;
    const y = (event.clientY - bounds.top) / bounds.height - 0.5;
    event.currentTarget.style.setProperty('--scene-rotate-y', `${(x * 3).toFixed(2)}deg`);
    event.currentTarget.style.setProperty('--scene-rotate-x', `${(-y * 2).toFixed(2)}deg`);
  };

  const resetScenePointer = (event: React.PointerEvent<HTMLElement>) => {
    event.currentTarget.style.setProperty('--scene-rotate-y', '0deg');
    event.currentTarget.style.setProperty('--scene-rotate-x', '0deg');
  };

  return (
    <main className="auth-experience min-h-screen overflow-hidden px-4 py-5 sm:px-7 lg:px-10">
      <div className="auth-shell mx-auto grid min-h-[calc(100svh-2.5rem)] w-full max-w-[1480px] grid-cols-1 gap-7 lg:grid-cols-[minmax(0,1.1fr)_minmax(460px,.9fr)] lg:items-center lg:gap-12">
        {/* Welcome Hero */}
        <section className="auth-hero relative flex min-h-[360px] flex-col justify-center gap-5 lg:min-h-[720px] lg:gap-7">
          <div className="auth-brand inline-block">
            <img src="/assets/pearl-society-icon.svg" alt="" aria-hidden="true" className="auth-brand-icon pearl-logo-drop" />
            <span className="auth-wordmark" aria-label="Pearl Society">PEARL <b>SOCIETY</b></span>
          </div>

          <div className="auth-copy relative z-10 max-w-2xl space-y-4">
            <h1 className="text-4xl font-extrabold tracking-[-0.055em] text-slate-950 sm:text-5xl xl:text-[4.25rem] xl:leading-[1.04]">
              Society payments <span className="auth-title-accent">&amp; records</span>
            </h1>
            <p className="max-w-xl text-sm leading-7 text-slate-600 sm:text-base">
              Sign in to view maintenance dues, payment status, and society financial records.
            </p>
          </div>

          <div className="auth-scene" onPointerMove={handleScenePointerMove} onPointerLeave={resetScenePointer} aria-label="Illustration of a society payment being matched, approved, and settled" role="img">
            <div className="scene-halo" />
            <div className="scene-orbit orbit-one" />
            <div className="scene-orbit orbit-two" />
            <div className="scene-building">
              <div className="building-roof" />
              <div className="building-topline"><span /> <span /> <span /></div>
              <div className="building-body">
                <div className="building-window-row"><i/><i/><i/><i/></div>
                <div className="building-window-row"><i/><i/><i/><i/></div>
                <div className="building-window-row"><i/><i/><i/><i/></div>
                <div className="building-window-row"><i/><i/><i/><i/></div>
              </div>
              <div className="building-base"><span>PEARL RESIDENCES</span><b /></div>
              <div className="scene-ground" />
            </div>
            <div className="scene-payment glass-card">
              <div className="scene-card-head"><span className="scene-icon payment-icon"><Receipt /></span><span className="scene-pill">PAYMENT PROOF</span></div>
              <strong>₹ 3,000.00</strong><small>UPI transfer ·•• 4821</small>
              <div className="scene-card-rule" /><div className="scene-utr"><span>UTR MATCH</span><b><CircleCheck /> Verified</b></div>
            </div>
            <div className="scene-bank glass-card">
              <div className="scene-card-head"><span className="scene-icon bank-icon"><Landmark /></span><span className="scene-dots">•••</span></div>
              <small>STATEMENT ENTRY</small><strong>₹ 3,000.00</strong><div className="bank-row"><span>Transfer received</span><b>Matched</b></div>
            </div>
            <div className="scene-settlement"><span className="settlement-check"><CircleCheck /></span><span><b>Ledger settled</b><small>Admin approved</small></span></div>
            <div className="scene-link link-payment"><span /><i /></div>
            <div className="scene-link link-bank"><span /><i /></div>
            <div className="scene-link link-ledger"><span /><i /></div>
          </div>

          <div className="auth-process" aria-label="Payment verification steps">
            <div><span>01</span><b>Resident submits</b></div><i/><div><span>02</span><b>Bank match</b></div><i/><div><span>03</span><b>Admin approves</b></div><i/><div><span>04</span><b>Ledger settles</b></div>
          </div>
        </section>

        {/* Authentication Panel */}
        <section aria-label="Sign in or sign up" className="auth-panel-wrap relative z-10">
          <div className="auth-panel w-full space-y-5">
            <div className="auth-panel-heading">
              <h2 className="text-2xl font-extrabold tracking-tight text-slate-950">
                {roleChoice === 'admin' ? 'Society Admin Portal' : 'Resident Portal'}
              </h2>
              <p className="mt-1 text-sm text-slate-500">
                {roleChoice === 'admin'
                  ? 'Sign in with your society-provisioned password and email OTP.'
                  : 'Sign in with email OTP or register your flat for society approval.'}
              </p>
            </div>

            {sessionExpiredMessage && (
              <div role="alert" className="flex items-start space-x-2 rounded-xl border border-amber-200 bg-amber-50 p-3 text-xs text-amber-800">
                <AlertCircle className="h-4 w-4 shrink-0 mt-0.5" />
                <span>{sessionExpiredMessage}</span>
              </div>
            )}

            {/* Portal Selector */}
            <div role="tablist" aria-label="Portal selection" className="grid grid-cols-2 gap-2 rounded-2xl bg-slate-100 p-1.5 text-xs font-bold">
              <button
                type="button"
                role="tab"
                aria-selected={roleChoice === 'resident'}
                onClick={() => resetFlow('resident', 'login')}
                className={`flex items-center justify-center space-x-1.5 rounded-xl py-2.5 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-sky-500 ${
                  roleChoice === 'resident' ? 'bg-white text-sky-700 shadow-xs' : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                <User className="h-4 w-4" />
                <span>Resident</span>
              </button>
              <button
                type="button"
                role="tab"
                aria-selected={roleChoice === 'admin'}
                onClick={() => resetFlow('admin')}
                className={`flex items-center justify-center space-x-1.5 rounded-xl py-2.5 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500 ${
                  roleChoice === 'admin' ? 'bg-white text-indigo-700 shadow-xs' : 'text-slate-600 hover:text-slate-900'
                }`}
              >
                <ShieldCheck className="h-4 w-4" />
                <span>Society Admin</span>
              </button>
            </div>

            {roleChoice === 'resident' && step === 'form' && (
              <div className="grid grid-cols-2 rounded-xl border border-slate-200 bg-slate-50 p-1 text-xs font-semibold">
                <button
                  type="button"
                  onClick={() => resetFlow('resident', 'login')}
                  className={`rounded-lg py-1.5 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-sky-500 ${
                    residentMode === 'login' ? 'bg-white text-sky-700 shadow-xs' : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Sign In (Email OTP)
                </button>
                <button
                  type="button"
                  onClick={() => resetFlow('resident', 'signup')}
                  className={`rounded-lg py-1.5 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-sky-500 ${
                    residentMode === 'signup' ? 'bg-white text-sky-700 shadow-xs' : 'text-slate-600 hover:text-slate-900'
                  }`}
                >
                  Resident Sign Up
                </button>
              </div>
            )}

            {error && (
              <div role="alert" aria-live="assertive" className="flex items-start space-x-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-800">
                <AlertCircle className="h-4 w-4 shrink-0 mt-0.5" />
                <span>{error}</span>
              </div>
            )}

            {info && (
              <div role="status" aria-live="polite" className="flex items-start space-x-2 rounded-xl border border-sky-200 bg-sky-50 p-3 text-xs text-sky-900">
                <ShieldCheck className="h-4 w-4 shrink-0 mt-0.5" />
                <span>{info}</span>
              </div>
            )}

            {step === 'form' ? (
              <form onSubmit={handleRequestSubmit} className="space-y-3.5">
                {roleChoice === 'admin' && (
                  <>
                    <div className="rounded-xl border border-indigo-100 bg-indigo-50/70 p-2.5 text-[11px] text-indigo-950">
                      Admin and treasurer accounts are provisioned by an authorized operator. Password + email OTP verification are required. New societies register only with an operator-issued invitation link.
                    </div>
                    <div>
                      <label htmlFor="admin-society" className="block text-xs font-semibold text-slate-700 mb-1">
                        Society
                      </label>
                      <div className="relative">
                        <Building2 className="h-4 w-4 text-slate-400 absolute left-3 top-2.5" />
                        <select
                          id="admin-society"
                          required
                          disabled={loadingDirectory || societies.length === 0}
                          value={selectedSocietyId}
                          onChange={(e) => setSelectedSocietyId(e.target.value ? Number(e.target.value) : '')}
                          className="w-full rounded-xl border border-slate-300 pl-9 pr-3 py-2 text-sm focus:border-indigo-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500"
                        >
                          {societies.length === 0 && <option value="">No active societies</option>}
                          {societies.map((s) => (
                            <option key={s.id} value={s.id}>{s.name}</option>
                          ))}
                        </select>
                      </div>
                    </div>
                  </>
                )}

                {roleChoice === 'resident' && residentMode === 'signup' && (
                  <div>
                    <label htmlFor="res-fullname" className="block text-xs font-semibold text-slate-700 mb-1">
                      Full Name
                    </label>
                    <input
                      id="res-fullname"
                      type="text"
                      required
                      minLength={2}
                      value={fullName}
                      onChange={(e) => setFullName(e.target.value)}
                      placeholder="Your full name"
                      className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-sky-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-sky-500"
                    />
                  </div>
                )}

                <div>
                  <label htmlFor="auth-email" className="block text-xs font-semibold text-slate-700 mb-1">
                    {roleChoice === 'admin' ? 'Provisioned Admin Email' : 'Email Address'}
                  </label>
                  <div className="relative">
                    <Mail className="h-4 w-4 text-slate-400 absolute left-3 top-2.5" />
                    <input
                      id="auth-email"
                      type="email"
                      required
                      value={email}
                      onChange={(e) => setEmail(e.target.value)}
                      placeholder="you@example.com"
                      className="w-full rounded-xl border border-slate-300 pl-9 pr-3 py-2 text-sm focus:border-sky-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-sky-500"
                    />
                  </div>
                </div>

                {roleChoice === 'admin' && adminResetMode === 'none' && (
                  <div>
                    <div className="flex items-center justify-between mb-1">
                      <label htmlFor="admin-password" className="block text-xs font-semibold text-slate-700">
                        Password
                      </label>
                      <button
                        type="button"
                        onClick={() => {
                          setAdminResetMode('request');
                          setPassword('');
                          setError(null);
                          setInfo(null);
                        }}
                        className="text-xs font-semibold text-indigo-600 hover:underline"
                      >
                        Forgot password?
                      </button>
                    </div>
                    <div className="relative">
                      <Lock className="h-4 w-4 text-slate-400 absolute left-3 top-2.5" />
                      <input
                        id="admin-password"
                        type="password"
                        required
                        value={password}
                        onChange={(e) => setPassword(e.target.value)}
                        placeholder="Enter admin password"
                        className="w-full rounded-xl border border-slate-300 pl-9 pr-3 py-2 text-sm focus:border-indigo-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-indigo-500"
                      />
                    </div>
                  </div>
                )}

                {roleChoice === 'admin' && adminResetMode === 'confirm' && (
                  <div className="space-y-3">
                    <div>
                      <label htmlFor="reset-otp" className="block text-xs font-semibold text-slate-700 mb-1">
                        6-Digit Reset Code
                      </label>
                      <input
                        id="reset-otp"
                        type="text"
                        required
                        inputMode="numeric"
                        pattern="\d{6}"
                        maxLength={6}
                        value={resetOtp}
                        onChange={(e) => setResetOtp(e.target.value)}
                        placeholder="123456"
                        className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm font-mono tracking-widest focus:border-indigo-500 focus:outline-none"
                      />
                    </div>
                    <div>
                      <label htmlFor="reset-new-password" className="block text-xs font-semibold text-slate-700 mb-1">
                        New Password (min 12 chars)
                      </label>
                      <input
                        id="reset-new-password"
                        type="password"
                        required
                        minLength={12}
                        value={resetNewPassword}
                        onChange={(e) => setResetNewPassword(e.target.value)}
                        className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-indigo-500 focus:outline-none"
                      />
                    </div>
                    <div>
                      <label htmlFor="reset-confirm-password" className="block text-xs font-semibold text-slate-700 mb-1">
                        Confirm New Password
                      </label>
                      <input
                        id="reset-confirm-password"
                        type="password"
                        required
                        minLength={12}
                        value={resetConfirmPassword}
                        onChange={(e) => setResetConfirmPassword(e.target.value)}
                        className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-indigo-500 focus:outline-none"
                      />
                    </div>
                  </div>
                )}

                {roleChoice === 'admin' && adminResetMode !== 'none' && (
                  <button
                    type="button"
                    onClick={() => {
                      setAdminResetMode('none');
                      setResetOtp('');
                      setResetNewPassword('');
                      setResetConfirmPassword('');
                      setError(null);
                      setInfo(null);
                    }}
                    className="text-xs font-semibold text-slate-600 hover:text-slate-900"
                  >
                    ← Back to Admin Sign In
                  </button>
                )}

                {roleChoice === 'resident' && residentMode === 'signup' && (
                  <>
                    <div>
                      <label htmlFor="res-phone" className="block text-xs font-semibold text-slate-700 mb-1">
                        Phone (Optional)
                      </label>
                      <input
                        id="res-phone"
                        type="tel"
                        value={phone}
                        onChange={(e) => setPhone(e.target.value)}
                        placeholder="+91 98200 00000"
                        className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-sky-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-sky-500"
                      />
                    </div>

                    <div>
                      <label htmlFor="res-society" className="block text-xs font-semibold text-slate-700 mb-1">
                        Society
                      </label>
                      <select
                        id="res-society"
                        required
                        disabled={loadingDirectory || societies.length === 0}
                        value={selectedSocietyId}
                        onChange={(e) => setSelectedSocietyId(e.target.value ? Number(e.target.value) : '')}
                        className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-sky-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-sky-500"
                      >
                        {societies.length === 0 && <option value="">No active societies</option>}
                        {societies.map((s) => (
                          <option key={s.id} value={s.id}>{s.name}</option>
                        ))}
                      </select>
                    </div>

                    {buildings.length > 0 && (
                      <div>
                        <label htmlFor="res-building" className="block text-xs font-semibold text-slate-700 mb-1">
                          Building / Wing
                        </label>
                        <select
                          id="res-building"
                          value={selectedBuildingId}
                          onChange={(e) => setSelectedBuildingId(e.target.value ? Number(e.target.value) : '')}
                          className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-sky-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-sky-500"
                        >
                          {buildings.map((b) => (
                            <option key={b.id} value={b.id}>{b.name}</option>
                          ))}
                        </select>
                      </div>
                    )}

                    <div>
                      <label htmlFor="res-flat" className="block text-xs font-semibold text-slate-700 mb-1">
                        Flat / Unit Number
                      </label>
                      <input
                        id="res-flat"
                        type="text"
                        required
                        maxLength={40}
                        value={flatUnitNumber}
                        onChange={(e) => setFlatUnitNumber(e.target.value)}
                        placeholder="e.g. A-101"
                        className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-sky-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-sky-500"
                      />
                      <p className="mt-1 text-[11px] text-slate-500">
                        Enter your exact flat number registered with the society.
                      </p>
                    </div>
                  </>
                )}

                <button
                  type="submit"
                  disabled={loading || ((roleChoice === 'admin' || residentMode === 'signup') && !selectedSocietyId)}
                  className={`w-full flex items-center justify-center space-x-2 rounded-xl py-2.5 text-sm font-bold text-white disabled:opacity-50 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-offset-2 ${
                    roleChoice === 'admin'
                      ? 'bg-indigo-600 hover:bg-indigo-700 focus-visible:ring-indigo-600'
                      : 'bg-sky-600 hover:bg-sky-700 focus-visible:ring-sky-600'
                  }`}
                >
                  {loading && <RefreshCw className="h-4 w-4 animate-spin" />}
                  <span>
                    {roleChoice === 'admin'
                      ? adminResetMode === 'request'
                        ? 'Send Password Reset Code'
                        : adminResetMode === 'confirm'
                        ? 'Reset Password'
                        : 'Verify Password & Send Admin OTP'
                      : residentMode === 'signup'
                      ? 'Submit & Send Verification OTP'
                      : 'Send Login OTP'}
                  </span>
                </button>
              </form>
            ) : (
              <form onSubmit={handleVerifySubmit} className="space-y-4">
                <div>
                  <label htmlFor="auth-otp" className="block text-xs font-semibold text-slate-700 mb-1">
                    6-Digit {roleChoice === 'admin' ? 'Admin ' : ''}OTP for <span className="font-mono">{email}</span>
                  </label>
                  <div className="relative">
                    <KeyRound className="h-4 w-4 text-slate-400 absolute left-3 top-2.5" />
                    <input
                      id="auth-otp"
                      type="text"
                      inputMode="numeric"
                      pattern="\d{6}"
                      maxLength={6}
                      required
                      value={otp}
                      onChange={(e) => setOtp(e.target.value.replace(/\D/g, '').slice(0, 6))}
                      placeholder="123456"
                      className="w-full rounded-xl border border-slate-300 pl-9 pr-3 py-2 text-sm font-mono tracking-widest focus:border-sky-500 focus:outline-none focus-visible:ring-2 focus-visible:ring-sky-500"
                    />
                  </div>
                </div>

                <button
                  type="submit"
                  disabled={loading || otp.length !== 6}
                  className={`w-full flex items-center justify-center space-x-2 rounded-xl py-2.5 text-sm font-bold text-white disabled:opacity-50 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-offset-2 ${
                    roleChoice === 'admin'
                      ? 'bg-indigo-600 hover:bg-indigo-700 focus-visible:ring-indigo-600'
                      : 'bg-sky-600 hover:bg-sky-700 focus-visible:ring-sky-600'
                  }`}
                >
                  {loading ? <RefreshCw className="h-4 w-4 animate-spin" /> : <UserCheck className="h-4 w-4" />}
                  <span>Verify OTP & Sign In</span>
                </button>

                <div className="flex items-center justify-between text-xs pt-1">
                  <button
                    type="button"
                    onClick={() => { setStep('form'); setOtp(''); setError(null); }}
                    className="text-slate-600 hover:text-slate-900 focus-visible:outline-none focus-visible:underline"
                  >
                    Back
                  </button>
                  <button
                    type="button"
                    disabled={cooldown > 0 || loading}
                    onClick={handleResend}
                    className="font-semibold text-sky-700 hover:text-sky-900 disabled:text-slate-400 focus-visible:outline-none focus-visible:underline"
                  >
                    {cooldown > 0 ? `Resend in ${cooldown}s` : 'Resend Code'}
                  </button>
                </div>
              </form>
            )}
          </div>
        </section>
      </div>
    </main>
  );
}
