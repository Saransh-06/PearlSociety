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
  Eye,
  EyeOff,
  Sun,
  Moon,
} from 'lucide-react';
import { PearlLoginCharacter, CharacterLookTarget } from './PearlLoginCharacter';
import { PearlMark3D } from '@/components/brand/PearlMark3D';
import { ThemeMode, applyTheme, resolveInitialTheme } from '@/lib/theme';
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
  residentForgotPassword,
  residentLogin,
  residentResetPassword,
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
  const [residentLoginMethod, setResidentLoginMethod] = useState<'otp' | 'password'>('otp');
  const [residentResetMode, setResidentResetMode] = useState<'none' | 'request' | 'confirm'>('none');
  const [theme, setTheme] = useState<ThemeMode>('light');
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
  const [passwordVisible, setPasswordVisible] = useState(false);
  const [passwordFocused, setPasswordFocused] = useState(false);
  const [signupPassword, setSignupPassword] = useState('');
  const [signupConfirmPassword, setSignupConfirmPassword] = useState('');
  const [signupConfirmVisible, setSignupConfirmVisible] = useState(false);
  const [lookTarget, setLookTarget] = useState<CharacterLookTarget>('idle');
  const [adminResetMode, setAdminResetMode] = useState<'none' | 'request' | 'confirm'>('none');
  const [resetOtp, setResetOtp] = useState('');
  const [resetNewPassword, setResetNewPassword] = useState('');
  const [resetConfirmPassword, setResetConfirmPassword] = useState('');

  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [info, setInfo] = useState<string | null>(null);
  const [cooldown, setCooldown] = useState(0);

  useEffect(() => {
    setTheme(resolveInitialTheme());
  }, []);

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
    setPasswordVisible(false);
    setPasswordFocused(false);
    setSignupPassword('');
    setSignupConfirmPassword('');
    setSignupConfirmVisible(false);
    setLookTarget('idle');
    setAdminResetMode('none');
    setResidentResetMode('none');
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
        if (signupPassword.length < 8 || signupPassword.length > 255) {
          setError('Password must be between 8 and 255 characters.');
          setLoading(false);
          return;
        }
        if (signupPassword !== signupConfirmPassword) {
          setError('Passwords do not match.');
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
          password: signupPassword,
        });
        setSignupPassword('');
        setSignupConfirmPassword('');
        setInfo(res.message);
        setCooldown(res.resend_cooldown_seconds || 60);
        setStep('otp');
      } else if (residentLoginMethod === 'password') {
        if (residentResetMode === 'request') {
          const res = await residentForgotPassword({ email: email.trim() });
          setInfo(res.message);
          setCooldown(res.resend_cooldown_seconds || 60);
          setResidentResetMode('confirm');
          setLoading(false);
          return;
        }
        if (residentResetMode === 'confirm') {
          if (resetNewPassword.length < 8) {
            setError('New password must be at least 8 characters.');
            setLoading(false);
            return;
          }
          if (resetNewPassword !== resetConfirmPassword) {
            setError('Passwords do not match.');
            setLoading(false);
            return;
          }
          const res = await residentResetPassword({
            email: email.trim(),
            otp: resetOtp.trim(),
            new_password: resetNewPassword,
          });
          setResetOtp('');
          setResetNewPassword('');
          setResetConfirmPassword('');
          setPassword('');
          setResidentResetMode('none');
          setInfo(res.message);
          setLoading(false);
          return;
        }
        const session = await residentLogin({ email: email.trim(), password });
        setPassword('');
        onAuthenticated(session, selectedSocietyId ? Number(selectedSocietyId) : undefined);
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

  return (
    <main className="auth-experience min-h-screen overflow-hidden px-4 py-5 sm:px-7 lg:px-10">
      <div className="auth-shell mx-auto grid min-h-[calc(100svh-2.5rem)] w-full max-w-[1360px] grid-cols-1 gap-7 lg:grid-cols-[minmax(0,1fr)_minmax(440px,.88fr)] lg:items-center lg:gap-12">
        {/* Welcome Hero matching PearlLoadingScreen */}
        <section className="auth-hero relative flex flex-col justify-center gap-5 lg:gap-6">
          <div className="auth-brand">
            <PearlMark3D className="auth-brand-icon pearl-logo-drop h-9 w-9" />
            <span className="auth-wordmark" aria-label="Pearl Society">PEARL <b>SOCIETY</b></span>
            <span className="auth-brand-pill">Secure and organised</span>
            <button
              type="button"
              onClick={() => {
                const next: ThemeMode = theme === 'dark' ? 'light' : 'dark';
                setTheme(next);
                applyTheme(next, true);
              }}
              aria-label={theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'}
              aria-pressed={theme === 'dark'}
              className="ml-auto rounded-xl border border-white/20 bg-white/10 p-2 text-[#f3eee2] hover:bg-white/20 transition"
            >
              {theme === 'dark' ? <Sun className="h-4 w-4 text-amber-300" /> : <Moon className="h-4 w-4" />}
            </button>
          </div>

          <div className="auth-copy relative z-10 max-w-xl space-y-3">
            <h1 className="auth-display-title">
              Society payments <span className="auth-title-accent">&amp; records</span>
            </h1>
            <p className="auth-subtitle">
              Sign in to view maintenance dues, upload payment proofs, and track verified society records.
            </p>
          </div>

          <PearlLoginCharacter
            portal={roleChoice}
            lookTarget={lookTarget}
            passwordFocused={passwordFocused}
            passwordVisible={passwordVisible}
            emailLength={email.length}
          />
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
            <div role="tablist" aria-label="Portal selection" className="grid grid-cols-2 gap-2 rounded-2xl bg-[#efe9da] p-1.5 text-xs font-bold">
              <button
                type="button"
                role="tab"
                aria-selected={roleChoice === 'resident'}
                onClick={() => resetFlow('resident', 'login')}
                className={`flex items-center justify-center space-x-1.5 rounded-xl py-2.5 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#2f5b4d] ${
                  roleChoice === 'resident'
                    ? 'bg-[#2f5b4d] text-[#fdfbf6] shadow-xs'
                    : 'text-[#1d3a33]/75 hover:text-[#1d3a33]'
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
                className={`flex items-center justify-center space-x-1.5 rounded-xl py-2.5 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#1d3a33] ${
                  roleChoice === 'admin'
                    ? 'bg-[#142a25] text-[#d9c9a0] shadow-xs'
                    : 'text-[#1d3a33]/75 hover:text-[#1d3a33]'
                }`}
              >
                <ShieldCheck className="h-4 w-4" />
                <span>Society Admin</span>
              </button>
            </div>

            {roleChoice === 'resident' && step === 'form' && (
              <div className="space-y-2">
                <div className="grid grid-cols-2 rounded-xl border border-slate-200 bg-slate-50 p-1 text-xs font-semibold">
                  <button
                    type="button"
                    onClick={() => resetFlow('resident', 'login')}
                    className={`rounded-lg py-1.5 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-sky-500 ${
                      residentMode === 'login' ? 'bg-white text-sky-700 shadow-xs' : 'text-slate-600 hover:text-slate-900'
                    }`}
                  >
                    Sign In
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
                {residentMode === 'login' && (
                  <div className="grid grid-cols-2 rounded-xl border border-slate-200 bg-slate-50/80 p-1 text-[11px] font-semibold">
                    <button
                      type="button"
                      onClick={() => {
                        setResidentLoginMethod('otp');
                        setResidentResetMode('none');
                        setPassword('');
                        setError(null);
                        setInfo(null);
                      }}
                      className={`rounded-lg py-1 transition ${
                        residentLoginMethod === 'otp' ? 'bg-white text-emerald-800 shadow-xs' : 'text-slate-600 hover:text-slate-900'
                      }`}
                    >
                      Email OTP
                    </button>
                    <button
                      type="button"
                      onClick={() => {
                        setResidentLoginMethod('password');
                        setResidentResetMode('none');
                        setError(null);
                        setInfo(null);
                      }}
                      className={`rounded-lg py-1 transition ${
                        residentLoginMethod === 'password' ? 'bg-white text-emerald-800 shadow-xs' : 'text-slate-600 hover:text-slate-900'
                      }`}
                    >
                      Password
                    </button>
                  </div>
                )}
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
                      onFocus={() => setLookTarget('email')}
                      onBlur={() => setLookTarget('idle')}
                      onChange={(e) => setEmail(e.target.value)}
                      placeholder="you@example.com"
                      className="w-full rounded-xl border border-[#d6cfc0] bg-white pl-9 pr-3 py-2 text-sm text-[#142a25] focus:border-[#2f5b4d] focus:outline-none focus-visible:ring-2 focus-visible:ring-[#2f5b4d]"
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
                        type={passwordVisible ? 'text' : 'password'}
                        required
                        value={password}
                        onFocus={() => {
                          setPasswordFocused(true);
                          setLookTarget('password');
                        }}
                        onBlur={() => {
                          setPasswordFocused(false);
                          setLookTarget('idle');
                        }}
                        onChange={(e) => setPassword(e.target.value)}
                        placeholder="Enter admin password"
                        className="w-full rounded-xl border border-[#d6cfc0] bg-white pl-9 pr-10 py-2 text-sm text-[#142a25] focus:border-[#1d3a33] focus:outline-none focus-visible:ring-2 focus-visible:ring-[#1d3a33]"
                      />
                      <button
                        type="button"
                        aria-label={passwordVisible ? 'Hide password' : 'Show password'}
                        aria-pressed={passwordVisible}
                        onMouseDown={(e) => e.preventDefault()}
                        onClick={() => setPasswordVisible((v) => !v)}
                        className="absolute right-2.5 top-2 rounded-md p-1 text-slate-500 hover:text-slate-800 focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-[#1d3a33]"
                      >
                        {passwordVisible ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                      </button>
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

                    <div>
                      <label htmlFor="res-signup-password" className="block text-xs font-semibold text-slate-700 mb-1">
                        Create Password (min 8 characters)
                      </label>
                      <div className="relative">
                        <Lock className="h-4 w-4 text-slate-400 absolute left-3 top-2.5" />
                        <input
                          id="res-signup-password"
                          type={passwordVisible ? 'text' : 'password'}
                          required
                          minLength={8}
                          maxLength={255}
                          autoComplete="new-password"
                          value={signupPassword}
                          onFocus={() => {
                            setPasswordFocused(true);
                            setLookTarget('password');
                          }}
                          onBlur={() => {
                            setPasswordFocused(false);
                            setLookTarget('idle');
                          }}
                          onChange={(e) => setSignupPassword(e.target.value)}
                          placeholder="At least 8 characters"
                          className="w-full rounded-xl border border-slate-300 pl-9 pr-10 py-2 text-sm focus:border-emerald-700 focus:outline-none"
                        />
                        <button
                          type="button"
                          onClick={() => setPasswordVisible((v) => !v)}
                          aria-label={passwordVisible ? 'Hide password' : 'Show password'}
                          className="absolute right-2.5 top-2 rounded-md p-1 text-slate-400 hover:text-slate-700"
                        >
                          {passwordVisible ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                        </button>
                      </div>
                    </div>

                    <div>
                      <label htmlFor="res-signup-confirm-password" className="block text-xs font-semibold text-slate-700 mb-1">
                        Confirm Password
                      </label>
                      <div className="relative">
                        <Lock className="h-4 w-4 text-slate-400 absolute left-3 top-2.5" />
                        <input
                          id="res-signup-confirm-password"
                          type={signupConfirmVisible ? 'text' : 'password'}
                          required
                          minLength={8}
                          maxLength={255}
                          autoComplete="new-password"
                          value={signupConfirmPassword}
                          onFocus={() => {
                            setPasswordFocused(true);
                            setLookTarget('password');
                          }}
                          onBlur={() => {
                            setPasswordFocused(false);
                            setLookTarget('idle');
                          }}
                          onChange={(e) => setSignupConfirmPassword(e.target.value)}
                          placeholder="Re-enter your password"
                          className="w-full rounded-xl border border-slate-300 pl-9 pr-10 py-2 text-sm focus:border-emerald-700 focus:outline-none"
                        />
                        <button
                          type="button"
                          onClick={() => setSignupConfirmVisible((v) => !v)}
                          aria-label={signupConfirmVisible ? 'Hide confirm password' : 'Show confirm password'}
                          className="absolute right-2.5 top-2 rounded-md p-1 text-slate-400 hover:text-slate-700"
                        >
                          {signupConfirmVisible ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                        </button>
                      </div>
                      <p className="mt-1 text-[11px] text-slate-500">
                        Use 8+ characters. Email OTP verification is still required to activate your account.
                      </p>
                    </div>
                  </>
                )}

                {roleChoice === 'resident' && residentMode === 'login' && residentLoginMethod === 'password' && residentResetMode === 'none' && (
                  <div>
                    <div className="flex items-center justify-between mb-1">
                      <label htmlFor="res-password" className="block text-xs font-semibold text-slate-700">
                        Password
                      </label>
                      <button
                        type="button"
                        onClick={() => {
                          setResidentResetMode('request');
                          setError(null);
                          setInfo(null);
                        }}
                        className="text-[11px] font-semibold text-emerald-700 hover:text-emerald-900"
                      >
                        Forgot / Reset Password?
                      </button>
                    </div>
                    <div className="relative">
                      <Lock className="h-4 w-4 text-slate-400 absolute left-3 top-2.5" />
                      <input
                        id="res-password"
                        type={passwordVisible ? 'text' : 'password'}
                        required
                        value={password}
                        onFocus={() => {
                          setPasswordFocused(true);
                          setLookTarget('password');
                        }}
                        onBlur={() => {
                          setPasswordFocused(false);
                          setLookTarget('idle');
                        }}
                        onChange={(e) => setPassword(e.target.value)}
                        placeholder="Enter your resident password"
                        className="w-full rounded-xl border border-slate-300 pl-9 pr-10 py-2 text-sm focus:border-emerald-700 focus:outline-none"
                      />
                      <button
                        type="button"
                        onClick={() => setPasswordVisible((v) => !v)}
                        aria-label={passwordVisible ? 'Hide password' : 'Show password'}
                        className="absolute right-2.5 top-2 rounded-md p-1 text-slate-400 hover:text-slate-700"
                      >
                        {passwordVisible ? <EyeOff className="h-4 w-4" /> : <Eye className="h-4 w-4" />}
                      </button>
                    </div>
                  </div>
                )}

                {roleChoice === 'resident' && residentMode === 'login' && residentLoginMethod === 'password' && residentResetMode === 'confirm' && (
                  <div className="space-y-3 rounded-xl border border-emerald-200 bg-emerald-50/40 p-3">
                    <div>
                      <label htmlFor="res-reset-otp" className="block text-xs font-semibold text-slate-700 mb-1">
                        6-Digit Reset OTP
                      </label>
                      <input
                        id="res-reset-otp"
                        type="text"
                        required
                        inputMode="numeric"
                        pattern="\d{6}"
                        maxLength={6}
                        value={resetOtp}
                        onChange={(e) => setResetOtp(e.target.value)}
                        placeholder="123456"
                        className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm font-mono tracking-widest"
                      />
                    </div>
                    <div>
                      <label htmlFor="res-reset-new-password" className="block text-xs font-semibold text-slate-700 mb-1">
                        New Password (min 8 chars)
                      </label>
                      <input
                        id="res-reset-new-password"
                        type="password"
                        required
                        minLength={8}
                        value={resetNewPassword}
                        onChange={(e) => setResetNewPassword(e.target.value)}
                        className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
                      />
                    </div>
                    <div>
                      <label htmlFor="res-reset-confirm-password" className="block text-xs font-semibold text-slate-700 mb-1">
                        Confirm New Password
                      </label>
                      <input
                        id="res-reset-confirm-password"
                        type="password"
                        required
                        minLength={8}
                        value={resetConfirmPassword}
                        onChange={(e) => setResetConfirmPassword(e.target.value)}
                        className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm"
                      />
                    </div>
                  </div>
                )}

                {roleChoice === 'resident' && residentMode === 'login' && residentLoginMethod === 'password' && residentResetMode !== 'none' && (
                  <button
                    type="button"
                    onClick={() => {
                      setResidentResetMode('none');
                      setResetOtp('');
                      setResetNewPassword('');
                      setResetConfirmPassword('');
                      setError(null);
                      setInfo(null);
                    }}
                    className="text-xs font-semibold text-slate-600 hover:text-slate-900"
                  >
                    ← Back to Resident Password Sign In
                  </button>
                )}

                <button
                  type="submit"
                  disabled={loading || ((roleChoice === 'admin' || residentMode === 'signup') && !selectedSocietyId)}
                  className={`w-full flex items-center justify-center space-x-2 rounded-xl py-2.5 text-sm font-bold text-[#fdfbf6] disabled:opacity-50 transition active:scale-[0.99] focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-offset-2 ${
                    roleChoice === 'admin'
                      ? 'bg-[#142a25] hover:bg-[#1d3a33] focus-visible:ring-[#142a25]'
                      : 'bg-[#2f5b4d] hover:bg-[#1d3a33] focus-visible:ring-[#2f5b4d]'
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
                      : residentLoginMethod === 'password'
                      ? residentResetMode === 'request'
                        ? 'Send Password Reset Code'
                        : residentResetMode === 'confirm'
                        ? 'Reset Password'
                        : 'Sign In with Password'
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
                      onFocus={() => setLookTarget('otp')}
                      onBlur={() => setLookTarget('idle')}
                      onChange={(e) => setOtp(e.target.value.replace(/\D/g, '').slice(0, 6))}
                      placeholder="123456"
                      className="w-full rounded-xl border border-[#d6cfc0] bg-white pl-9 pr-3 py-2 text-sm font-mono tracking-widest text-[#142a25] focus:border-[#2f5b4d] focus:outline-none focus-visible:ring-2 focus-visible:ring-[#2f5b4d]"
                    />
                  </div>
                </div>

                <button
                  type="submit"
                  disabled={loading || otp.length !== 6}
                  className={`w-full flex items-center justify-center space-x-2 rounded-xl py-2.5 text-sm font-bold text-[#fdfbf6] disabled:opacity-50 transition focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-offset-2 ${
                    roleChoice === 'admin'
                      ? 'bg-[#142a25] hover:bg-[#1d3a33] focus-visible:ring-[#142a25]'
                      : 'bg-[#2f5b4d] hover:bg-[#1d3a33] focus-visible:ring-[#2f5b4d]'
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
