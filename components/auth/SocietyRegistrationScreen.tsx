'use client';

import React, { useEffect, useState } from 'react';
import { Building2, ShieldCheck, AlertCircle, Plus, Trash2, KeyRound, RefreshCw } from 'lucide-react';
import {
  ApiError,
  AuthSessionResponse,
  registerSocietyWithInvitation,
  requestOtp,
  validateSocietyInvitation,
  verifyOtp,
} from '@/lib/api-client';

interface FlatDraft {
  unit_number: string;
  monthly_maintenance: string;
}

interface BuildingDraft {
  name: string;
  flats: FlatDraft[];
}

interface SocietyRegistrationScreenProps {
  inviteToken: string;
  onExit: () => void;
  onAuthenticated: (session: AuthSessionResponse, societyId: number) => void;
}

export function SocietyRegistrationScreen({
  inviteToken,
  onExit,
  onAuthenticated,
}: SocietyRegistrationScreenProps) {
  const [validating, setValidating] = useState(true);
  const [inviteError, setInviteError] = useState<string | null>(null);
  const [expiresAt, setExpiresAt] = useState<string | null>(null);

  const [societyName, setSocietyName] = useState('');
  const [societySlug, setSocietySlug] = useState('');
  const [regNumber, setRegNumber] = useState('');
  const [address, setAddress] = useState('');
  const [upiId, setUpiId] = useState('');

  const [buildings, setBuildings] = useState<BuildingDraft[]>([
    { name: 'Tower A', flats: [{ unit_number: 'A-101', monthly_maintenance: '3000' }] },
  ]);

  const [adminName, setAdminName] = useState('');
  const [adminEmail, setAdminEmail] = useState('');
  const [adminPassword, setAdminPassword] = useState('');
  const [confirmPassword, setConfirmPassword] = useState('');

  const [submitting, setSubmitting] = useState(false);
  const [submitError, setSubmitError] = useState<string | null>(null);

  // Post-registration email OTP verification
  const [registeredSocietyId, setRegisteredSocietyId] = useState<number | null>(null);
  const [otp, setOtp] = useState('');
  const [otpInfo, setOtpInfo] = useState<string | null>(null);
  const [verifyingOtp, setVerifyingOtp] = useState(false);

  useEffect(() => {
    let active = true;
    setValidating(true);
    setInviteError(null);
    validateSocietyInvitation(inviteToken)
      .then((res) => {
        if (!active) return;
        setExpiresAt(res.expires_at);
        if (res.society_name_hint && !societyName) {
          setSocietyName(res.society_name_hint);
          setSocietySlug(
            res.society_name_hint
              .toLowerCase()
              .replace(/[^a-z0-9]+/g, '-')
              .replace(/^-|-$/g, '')
          );
        }
      })
      .catch((err) => {
        if (!active) return;
        setInviteError(err instanceof ApiError ? err.message : 'Invitation link is invalid or has expired.');
      })
      .finally(() => {
        if (active) setValidating(false);
      });
    return () => {
      active = false;
    };
  }, [inviteToken]);

  const handleSocietyNameChange = (value: string) => {
    setSocietyName(value);
    setSocietySlug(
      value
        .toLowerCase()
        .replace(/[^a-z0-9]+/g, '-')
        .replace(/^-|-$/g, '')
    );
  };

  const addBuilding = () => {
    setBuildings((prev) => [...prev, { name: '', flats: [{ unit_number: '', monthly_maintenance: '0' }] }]);
  };

  const removeBuilding = (bIdx: number) => {
    setBuildings((prev) => (prev.length > 1 ? prev.filter((_, i) => i !== bIdx) : prev));
  };

  const addFlat = (bIdx: number) => {
    setBuildings((prev) =>
      prev.map((b, i) =>
        i === bIdx ? { ...b, flats: [...b.flats, { unit_number: '', monthly_maintenance: '0' }] } : b
      )
    );
  };

  const removeFlat = (bIdx: number, fIdx: number) => {
    setBuildings((prev) =>
      prev.map((b, i) =>
        i === bIdx && b.flats.length > 1 ? { ...b, flats: b.flats.filter((_, j) => j !== fIdx) } : b
      )
    );
  };

  const handleRegister = async (e: React.FormEvent) => {
    e.preventDefault();
    setSubmitError(null);
    if (adminPassword.length < 12) {
      setSubmitError('Admin password must be at least 12 characters.');
      return;
    }
    if (adminPassword !== confirmPassword) {
      setSubmitError('Passwords do not match.');
      return;
    }
    setSubmitting(true);
    try {
      const payload = {
        token: inviteToken,
        society_name: societyName.trim(),
        society_slug: societySlug.trim().toLowerCase(),
        registration_number: regNumber.trim() || undefined,
        address: address.trim() || undefined,
        upi_id: upiId.trim() || undefined,
        buildings: buildings.map((b) => ({
          name: b.name.trim(),
          flats: b.flats.map((f) => ({
            unit_number: f.unit_number.trim(),
            monthly_maintenance: Number(f.monthly_maintenance || 0),
          })),
        })),
        admin_name: adminName.trim(),
        admin_email: adminEmail.trim(),
        admin_password: adminPassword,
      };
      const res = await registerSocietyWithInvitation(payload);
      setAdminPassword('');
      setConfirmPassword('');
      setRegisteredSocietyId(res.society_id);
      setOtpInfo(
        res.verification_otp_sent
          ? `Society "${payload.society_name}" created. Enter the 6-digit verification code sent to ${payload.admin_email}.`
          : `Society "${payload.society_name}" created. Click "Resend Verification Code" once email delivery is ready.`
      );
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Society registration failed.');
    } finally {
      setSubmitting(false);
    }
  };

  const handleVerifyOtp = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!registeredSocietyId) return;
    setVerifyingOtp(true);
    setSubmitError(null);
    try {
      const session = await verifyOtp({
        email: adminEmail.trim(),
        otp: otp.trim(),
        purpose: 'signup_verification',
        society_id: registeredSocietyId,
      });
      onAuthenticated(session, registeredSocietyId);
    } catch (err) {
      setSubmitError(err instanceof ApiError ? err.message : 'Verification failed.');
    } finally {
      setVerifyingOtp(false);
    }
  };

  if (validating) {
    return (
      <main className="min-h-screen flex items-center justify-center bg-slate-50 p-4">
        <div className="flex items-center space-x-2 text-sm font-semibold text-slate-600">
          <RefreshCw className="h-4 w-4 animate-spin" />
          <span>Validating invitation...</span>
        </div>
      </main>
    );
  }

  if (inviteError) {
    return (
      <main className="min-h-screen flex items-center justify-center bg-slate-50 p-4">
        <div className="max-w-md w-full rounded-2xl border border-slate-200 bg-white p-6 shadow-sm space-y-4 text-center">
          <AlertCircle className="h-8 w-8 text-rose-600 mx-auto" />
          <h1 className="text-lg font-bold text-slate-900">Invitation Unavailable</h1>
          <p className="text-xs text-slate-600">{inviteError}</p>
          <button
            type="button"
            onClick={onExit}
            className="w-full rounded-xl bg-slate-900 py-2.5 text-xs font-bold text-white hover:bg-slate-800"
          >
            Back to Sign In
          </button>
        </div>
      </main>
    );
  }

  return (
    <main className="min-h-screen bg-slate-50 py-8 px-4">
      <div className="mx-auto max-w-2xl rounded-2xl border border-slate-200 bg-white p-6 shadow-sm space-y-6">
        <div className="flex items-center justify-between border-b border-slate-100 pb-4">
          <div className="flex items-center space-x-2.5">
            <Building2 className="h-6 w-6 text-indigo-600" />
            <div>
              <h1 className="text-lg font-extrabold text-slate-900">Register Housing Society</h1>
              <p className="text-xs text-slate-500">
                Invitation-only onboarding {expiresAt ? `• Expires ${expiresAt}` : ''}
              </p>
            </div>
          </div>
          <button type="button" onClick={onExit} className="text-xs font-semibold text-slate-500 hover:text-slate-800">
            Cancel
          </button>
        </div>

        {submitError && (
          <div role="alert" className="flex items-start space-x-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700">
            <AlertCircle className="h-4 w-4 shrink-0 mt-0.5" />
            <span>{submitError}</span>
          </div>
        )}

        {registeredSocietyId !== null ? (
          <form onSubmit={handleVerifyOtp} className="space-y-4">
            {otpInfo && (
              <div className="rounded-xl border border-emerald-200 bg-emerald-50 p-3 text-xs text-emerald-800">
                {otpInfo}
              </div>
            )}
            <div>
              <label htmlFor="reg-otp" className="block text-xs font-semibold text-slate-700 mb-1">
                6-Digit Email Verification Code
              </label>
              <div className="relative">
                <KeyRound className="h-4 w-4 text-slate-400 absolute left-3 top-2.5" />
                <input
                  id="reg-otp"
                  type="text"
                  required
                  inputMode="numeric"
                  pattern="\d{6}"
                  maxLength={6}
                  value={otp}
                  onChange={(e) => setOtp(e.target.value)}
                  placeholder="123456"
                  className="w-full rounded-xl border border-slate-300 pl-9 pr-3 py-2 text-sm font-mono tracking-widest"
                />
              </div>
            </div>
            <div className="flex items-center justify-between gap-3">
              <button
                type="button"
                onClick={() => requestOtp({ email: adminEmail.trim(), purpose: 'signup_verification' })}
                className="text-xs font-semibold text-indigo-600 hover:underline"
              >
                Resend Verification Code
              </button>
              <button
                type="submit"
                disabled={verifyingOtp}
                className="rounded-xl bg-indigo-600 px-5 py-2.5 text-xs font-bold text-white hover:bg-indigo-700 disabled:opacity-50"
              >
                {verifyingOtp ? 'Verifying...' : 'Verify Email & Open Admin Portal'}
              </button>
            </div>
          </form>
        ) : (
          <form onSubmit={handleRegister} className="space-y-5 text-xs">
            <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
              <div>
                <label className="block font-semibold text-slate-700 mb-1">Society Name</label>
                <input
                  type="text"
                  required
                  minLength={3}
                  value={societyName}
                  onChange={(e) => handleSocietyNameChange(e.target.value)}
                  placeholder="Pearl Heights CHS"
                  className="w-full rounded-xl border border-slate-300 px-3 py-2"
                />
              </div>
              <div>
                <label className="block font-semibold text-slate-700 mb-1">Society Slug</label>
                <input
                  type="text"
                  required
                  pattern="^[a-z0-9]+(?:-[a-z0-9]+)*$"
                  value={societySlug}
                  onChange={(e) => setSocietySlug(e.target.value)}
                  placeholder="pearl-heights-chs"
                  className="w-full rounded-xl border border-slate-300 px-3 py-2 font-mono"
                />
              </div>
              <div>
                <label className="block font-semibold text-slate-700 mb-1">Registration Number (Optional)</label>
                <input
                  type="text"
                  value={regNumber}
                  onChange={(e) => setRegNumber(e.target.value)}
                  className="w-full rounded-xl border border-slate-300 px-3 py-2"
                />
              </div>
              <div>
                <label className="block font-semibold text-slate-700 mb-1">Society UPI ID (Optional)</label>
                <input
                  type="text"
                  value={upiId}
                  onChange={(e) => setUpiId(e.target.value)}
                  placeholder="society@bank"
                  className="w-full rounded-xl border border-slate-300 px-3 py-2"
                />
              </div>
              <div className="sm:col-span-2">
                <label className="block font-semibold text-slate-700 mb-1">Address (Optional)</label>
                <input
                  type="text"
                  value={address}
                  onChange={(e) => setAddress(e.target.value)}
                  className="w-full rounded-xl border border-slate-300 px-3 py-2"
                />
              </div>
            </div>

            <div className="space-y-3 border-t border-slate-100 pt-4">
              <div className="flex items-center justify-between">
                <h2 className="text-sm font-bold text-slate-900">Buildings & Flats</h2>
                <button
                  type="button"
                  onClick={addBuilding}
                  className="inline-flex items-center space-x-1 rounded-lg border border-indigo-200 bg-indigo-50 px-2.5 py-1 font-semibold text-indigo-700"
                >
                  <Plus className="h-3.5 w-3.5" />
                  <span>Add Building</span>
                </button>
              </div>
              {buildings.map((b, bIdx) => (
                <div key={bIdx} className="rounded-xl border border-slate-200 bg-slate-50 p-3 space-y-2">
                  <div className="flex items-center gap-2">
                    <input
                      type="text"
                      required
                      value={b.name}
                      onChange={(e) =>
                        setBuildings((prev) => prev.map((item, i) => (i === bIdx ? { ...item, name: e.target.value } : item)))
                      }
                      placeholder="Building / Wing Name (e.g. Tower A)"
                      className="flex-1 rounded-lg border border-slate-300 bg-white px-2.5 py-1.5 font-semibold"
                    />
                    {buildings.length > 1 && (
                      <button type="button" onClick={() => removeBuilding(bIdx)} className="text-rose-600 p-1">
                        <Trash2 className="h-4 w-4" />
                      </button>
                    )}
                  </div>
                  <div className="space-y-1.5 pl-2">
                    {b.flats.map((f, fIdx) => (
                      <div key={fIdx} className="flex items-center gap-2">
                        <input
                          type="text"
                          required
                          value={f.unit_number}
                          onChange={(e) =>
                            setBuildings((prev) =>
                              prev.map((item, i) =>
                                i === bIdx
                                  ? {
                                      ...item,
                                      flats: item.flats.map((fl, j) =>
                                        j === fIdx ? { ...fl, unit_number: e.target.value } : fl
                                      ),
                                    }
                                  : item
                              )
                            )
                          }
                          placeholder="Flat (e.g. A-101)"
                          className="flex-1 rounded-lg border border-slate-300 bg-white px-2.5 py-1.5"
                        />
                        <input
                          type="number"
                          required
                          min="0"
                          step="0.01"
                          value={f.monthly_maintenance}
                          onChange={(e) =>
                            setBuildings((prev) =>
                              prev.map((item, i) =>
                                i === bIdx
                                  ? {
                                      ...item,
                                      flats: item.flats.map((fl, j) =>
                                        j === fIdx ? { ...fl, monthly_maintenance: e.target.value } : fl
                                      ),
                                    }
                                  : item
                              )
                            )
                          }
                          placeholder="Monthly ₹"
                          className="w-32 rounded-lg border border-slate-300 bg-white px-2.5 py-1.5"
                        />
                        {b.flats.length > 1 && (
                          <button type="button" onClick={() => removeFlat(bIdx, fIdx)} className="text-rose-500 p-1">
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        )}
                      </div>
                    ))}
                    <button
                      type="button"
                      onClick={() => addFlat(bIdx)}
                      className="text-[11px] font-semibold text-indigo-600 hover:underline"
                    >
                      + Add Flat to {b.name || 'Building'}
                    </button>
                  </div>
                </div>
              ))}
            </div>

            <div className="space-y-3 border-t border-slate-100 pt-4">
              <h2 className="text-sm font-bold text-slate-900 flex items-center space-x-1.5">
                <ShieldCheck className="h-4 w-4 text-indigo-600" />
                <span>First Society Admin Account</span>
              </h2>
              <div className="grid grid-cols-1 gap-3 sm:grid-cols-2">
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Admin Full Name</label>
                  <input
                    type="text"
                    required
                    minLength={2}
                    value={adminName}
                    onChange={(e) => setAdminName(e.target.value)}
                    className="w-full rounded-xl border border-slate-300 px-3 py-2"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Admin Email</label>
                  <input
                    type="email"
                    required
                    value={adminEmail}
                    onChange={(e) => setAdminEmail(e.target.value)}
                    className="w-full rounded-xl border border-slate-300 px-3 py-2"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Password (min 12 chars)</label>
                  <input
                    type="password"
                    required
                    minLength={12}
                    value={adminPassword}
                    onChange={(e) => setAdminPassword(e.target.value)}
                    className="w-full rounded-xl border border-slate-300 px-3 py-2"
                  />
                </div>
                <div>
                  <label className="block font-semibold text-slate-700 mb-1">Confirm Password</label>
                  <input
                    type="password"
                    required
                    minLength={12}
                    value={confirmPassword}
                    onChange={(e) => setConfirmPassword(e.target.value)}
                    className="w-full rounded-xl border border-slate-300 px-3 py-2"
                  />
                </div>
              </div>
            </div>

            <button
              type="submit"
              disabled={submitting}
              className="w-full rounded-xl bg-indigo-600 py-3 text-sm font-bold text-white hover:bg-indigo-700 disabled:opacity-50"
            >
              {submitting ? 'Creating Society...' : 'Complete Society Registration'}
            </button>
          </form>
        )}
      </div>
    </main>
  );
}
