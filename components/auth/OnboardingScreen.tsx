'use client';

import React, { useState, useEffect } from 'react';
import { Building2, Clock, CheckCircle2, XCircle, RefreshCw, LogOut, AlertCircle } from 'lucide-react';
import {
  ApiError,
  CurrentUser,
  SocietyFlatOption,
  SocietySummary,
  listSocieties,
  listSocietyFlats,
  requestJoinSociety,
} from '@/lib/api-client';

interface OnboardingScreenProps {
  user: CurrentUser;
  onRefreshProfile: () => Promise<void>;
  onLogout: () => Promise<void>;
}

export function OnboardingScreen({ user, onRefreshProfile, onLogout }: OnboardingScreenProps) {
  const [societies, setSocieties] = useState<SocietySummary[]>([]);
  const [selectedSocietyId, setSelectedSocietyId] = useState<number | ''>('');
  const [flats, setFlats] = useState<SocietyFlatOption[]>([]);
  const [flatUnitNumber, setFlatUnitNumber] = useState('');
  const [message, setMessage] = useState('');

  const [loadingSocieties, setLoadingSocieties] = useState(true);
  const [submitting, setSubmitting] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [success, setSuccess] = useState<string | null>(null);

  useEffect(() => {
    (async () => {
      setLoadingSocieties(true);
      try {
        const list = await listSocieties();
        setSocieties(list);
        if (list.length > 0) setSelectedSocietyId(list[0].id);
      } catch (err) {
        setError(err instanceof ApiError ? err.message : 'Failed to load societies');
      } finally {
        setLoadingSocieties(false);
      }
    })();
  }, []);

  useEffect(() => {
    if (!selectedSocietyId) {
      setFlats([]);
      return;
    }
    (async () => {
      try {
        const list = await listSocietyFlats(Number(selectedSocietyId));
        setFlats(list);
        if (list.length > 0) setFlatUnitNumber(list[0].unit_number);
        else setFlatUnitNumber('');
      } catch {
        setFlats([]);
      }
    })();
  }, [selectedSocietyId]);

  const handleJoinSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!selectedSocietyId || !flatUnitNumber.trim()) return;
    setSubmitting(true);
    setError(null);
    setSuccess(null);
    try {
      await requestJoinSociety(Number(selectedSocietyId), {
        flat_unit_number: flatUnitNumber.trim(),
        message: message.trim() || undefined,
      });
      setSuccess('Join request submitted. A society admin must approve your membership before you can access dues.');
      await onRefreshProfile();
    } catch (err) {
      setError(err instanceof ApiError ? err.message : 'Could not submit join request');
    } finally {
      setSubmitting(false);
    }
  };

  return (
    <div className="min-h-screen bg-slate-50 p-4 sm:p-8">
      <div className="mx-auto max-w-2xl space-y-6">
        <div className="flex items-center justify-between rounded-2xl border border-slate-200 bg-white p-5 shadow-xs">
          <div>
            <h1 className="text-lg font-extrabold text-slate-900">Welcome, {user.full_name}</h1>
            <p className="text-xs text-slate-500">{user.email} • Email verified</p>
          </div>
          <div className="flex items-center space-x-2">
            <button
              type="button"
              onClick={onRefreshProfile}
              className="flex items-center space-x-1 rounded-xl border border-slate-200 px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50"
            >
              <RefreshCw className="h-3.5 w-3.5" />
              <span>Refresh Status</span>
            </button>
            <button
              type="button"
              onClick={onLogout}
              className="flex items-center space-x-1 rounded-xl border border-slate-200 px-3 py-1.5 text-xs font-semibold text-rose-600 hover:bg-rose-50"
            >
              <LogOut className="h-3.5 w-3.5" />
              <span>Sign Out</span>
            </button>
          </div>
        </div>

        {/* Existing pending / rejected memberships */}
        {user.memberships.length > 0 && (
          <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-3">
            <h2 className="text-sm font-bold text-slate-900">Your Society Membership Requests</h2>
            <div className="space-y-2">
              {user.memberships.map((m) => (
                <div key={m.membership_id} className="flex items-center justify-between rounded-xl border border-slate-100 bg-slate-50 px-4 py-3 text-xs">
                  <div>
                    <p className="font-bold text-slate-900">{m.society_name}</p>
                    <p className="text-slate-500">Role: {m.role}</p>
                  </div>
                  <span className={`inline-flex items-center space-x-1 rounded-full px-2.5 py-1 font-bold uppercase text-[10px] ${
                    m.status === 'pending' ? 'bg-amber-100 text-amber-800'
                    : m.status === 'rejected' ? 'bg-rose-100 text-rose-800'
                    : 'bg-slate-200 text-slate-700'
                  }`}>
                    {m.status === 'pending' && <Clock className="h-3 w-3" />}
                    {m.status === 'rejected' && <XCircle className="h-3 w-3" />}
                    <span>{m.status}</span>
                  </span>
                </div>
              ))}
            </div>
          </div>
        )}

        {/* Request to join a society */}
        <div className="rounded-2xl border border-slate-200 bg-white p-6 shadow-xs space-y-4">
          <div className="flex items-center space-x-2">
            <Building2 className="h-5 w-5 text-sky-600" />
            <div>
              <h2 className="text-base font-bold text-slate-900">Request to Join a Housing Society</h2>
              <p className="text-xs text-slate-500">Select your society and flat unit. An admin will verify and approve your request.</p>
            </div>
          </div>

          {error && (
            <div role="alert" className="flex items-start space-x-2 rounded-xl border border-rose-200 bg-rose-50 p-3 text-xs text-rose-700">
              <AlertCircle className="h-4 w-4 shrink-0 mt-0.5" />
              <span>{error}</span>
            </div>
          )}

          {success && (
            <div role="status" className="flex items-start space-x-2 rounded-xl border border-emerald-200 bg-emerald-50 p-3 text-xs text-emerald-800">
              <CheckCircle2 className="h-4 w-4 shrink-0 mt-0.5" />
              <span>{success}</span>
            </div>
          )}

          {loadingSocieties ? (
            <p className="text-xs text-slate-500">Loading available societies...</p>
          ) : societies.length === 0 ? (
            <p className="text-xs text-slate-500">No active societies found. Contact your society administrator.</p>
          ) : (
            <form onSubmit={handleJoinSubmit} className="space-y-4">
              <div>
                <label htmlFor="join-society" className="block text-xs font-semibold text-slate-700 mb-1">
                  Society
                </label>
                <select
                  id="join-society"
                  value={selectedSocietyId}
                  onChange={(e) => setSelectedSocietyId(Number(e.target.value))}
                  className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-sky-500 focus:outline-none"
                >
                  {societies.map((s) => (
                    <option key={s.id} value={s.id}>{s.name}</option>
                  ))}
                </select>
              </div>

              <div>
                <label htmlFor="join-flat" className="block text-xs font-semibold text-slate-700 mb-1">
                  Flat / Unit Number
                </label>
                {flats.length > 0 ? (
                  <select
                    id="join-flat"
                    value={flatUnitNumber}
                    onChange={(e) => setFlatUnitNumber(e.target.value)}
                    className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-sky-500 focus:outline-none"
                  >
                    {flats.map((f) => (
                      <option key={f.id} value={f.unit_number}>
                        {f.building_name ? `${f.building_name} — ${f.unit_number}` : f.unit_number}
                      </option>
                    ))}
                  </select>
                ) : (
                  <input
                    id="join-flat"
                    type="text"
                    required
                    value={flatUnitNumber}
                    onChange={(e) => setFlatUnitNumber(e.target.value)}
                    placeholder="e.g. A-402"
                    className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-sky-500 focus:outline-none"
                  />
                )}
              </div>

              <div>
                <label htmlFor="join-msg" className="block text-xs font-semibold text-slate-700 mb-1">
                  Note for Admin (Optional)
                </label>
                <input
                  id="join-msg"
                  type="text"
                  value={message}
                  onChange={(e) => setMessage(e.target.value)}
                  placeholder="Owner / Tenant verification note"
                  className="w-full rounded-xl border border-slate-300 px-3 py-2 text-sm focus:border-sky-500 focus:outline-none"
                />
              </div>

              <button
                type="submit"
                disabled={submitting || !flatUnitNumber.trim()}
                className="w-full rounded-xl bg-sky-600 py-2.5 text-sm font-bold text-white hover:bg-sky-700 disabled:opacity-50 transition"
              >
                {submitting ? 'Submitting...' : 'Submit Join Request'}
              </button>
            </form>
          )}
        </div>
      </div>
    </div>
  );
}
