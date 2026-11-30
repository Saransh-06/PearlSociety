'use client';

import React, { useState } from 'react';
import { Copy, Check, Bell, LogOut, ShieldCheck, User } from 'lucide-react';
import { MembershipInfo, NotificationRecord } from '@/lib/api-client';

interface NavbarProps {
  userName: string;
  memberships: MembershipInfo[];
  activeMembership: MembershipInfo;
  onSelectMembership: (membershipId: number) => void;
  societyUpi?: string;
  notifications: NotificationRecord[];
  onMarkNotificationRead: (id: number) => void;
  onMarkAllNotificationsRead: () => void;
  onLogout: () => void;
}

export function Navbar({
  userName,
  memberships,
  activeMembership,
  onSelectMembership,
  societyUpi,
  notifications,
  onMarkNotificationRead,
  onMarkAllNotificationsRead,
  onLogout,
}: NavbarProps) {
  const [copied, setCopied] = useState(false);
  const [notifOpen, setNotifOpen] = useState(false);

  const unreadCount = notifications.filter((n) => !n.is_read).length;

  const handleCopyUpi = () => {
    if (!societyUpi) return;
    navigator.clipboard.writeText(societyUpi);
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  };

  return (
    <header className="sticky top-0 z-30 border-b border-slate-200/80 bg-white/95 backdrop-blur-md">
      <div className="flex h-16 items-center justify-between px-4 sm:px-6 lg:px-8">
        <div className="flex items-center space-x-3">
          <img
            src="/assets/pearl-society-icon.svg"
            alt="Pearl Society"
            className="h-9 w-9 shrink-0"
          />
          <div>
            <div className="flex items-center space-x-2">
                <span className="text-base sm:text-lg font-extrabold tracking-tight text-slate-900">
                PEARL <span className="text-emerald-800">SOCIETY</span>
              </span>
              <span className="inline-flex items-center space-x-1 rounded-full bg-slate-100 px-2.5 py-0.5 text-[10px] font-bold uppercase tracking-wider text-slate-700">
                {activeMembership.role === 'resident' ? <User className="h-3 w-3 text-sky-600" /> : <ShieldCheck className="h-3 w-3 text-indigo-600" />}
                <span>{activeMembership.role}</span>
              </span>
            </div>
            <p className="text-[11px] text-slate-500">
              {activeMembership.society_name} • {userName}
            </p>
          </div>
        </div>

        <div className="flex items-center space-x-2 sm:space-x-3">
          {memberships.length > 1 && (
            <select
              aria-label="Active society membership"
              value={activeMembership.membership_id}
              onChange={(e) => onSelectMembership(Number(e.target.value))}
              className="rounded-xl border border-slate-200 bg-slate-50 px-2.5 py-1.5 text-xs font-semibold text-slate-700"
            >
              {memberships.map((m) => (
                <option key={m.membership_id} value={m.membership_id}>
                  {m.society_name} ({m.role})
                </option>
              ))}
            </select>
          )}

          {societyUpi && (
            <div className="hidden md:flex items-center space-x-2 rounded-full border border-slate-200 bg-slate-50 px-3 py-1 text-xs">
              <span className="text-slate-500 font-medium">UPI:</span>
              <span className="font-mono font-bold text-sky-700">{societyUpi}</span>
              <button
                type="button"
                onClick={handleCopyUpi}
                aria-label="Copy society UPI ID"
                className="text-slate-400 hover:text-slate-700"
              >
                {copied ? <Check className="h-3.5 w-3.5 text-emerald-600" /> : <Copy className="h-3.5 w-3.5" />}
              </button>
            </div>
          )}

          {/* Notification bell */}
          <div className="relative">
            <button
              type="button"
              aria-label={`Notifications (${unreadCount} unread)`}
              onClick={() => setNotifOpen((o) => !o)}
              className="relative rounded-xl border border-slate-200 p-2 text-slate-600 hover:bg-slate-50"
            >
              <Bell className="h-4 w-4" />
              {unreadCount > 0 && (
                <span className="absolute -top-1 -right-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-rose-600 px-1 text-[10px] font-bold text-white">
                  {unreadCount}
                </span>
              )}
            </button>

            {notifOpen && (
              <div className="absolute right-0 mt-2 w-80 rounded-2xl border border-slate-200 bg-white p-3 shadow-xl z-50">
                <div className="flex items-center justify-between border-b border-slate-100 pb-2 mb-2">
                  <span className="text-xs font-bold text-slate-900">Notifications</span>
                  {unreadCount > 0 && (
                    <button
                      type="button"
                      onClick={onMarkAllNotificationsRead}
                      className="text-[11px] font-semibold text-sky-600 hover:text-sky-800"
                    >
                      Mark all read
                    </button>
                  )}
                </div>
                {notifications.length === 0 ? (
                  <p className="py-4 text-center text-xs text-slate-400">No notifications</p>
                ) : (
                  <div className="max-h-64 space-y-2 overflow-y-auto">
                    {notifications.map((n) => (
                      <button
                        key={n.id}
                        type="button"
                        onClick={() => !n.is_read && onMarkNotificationRead(n.id)}
                        className={`w-full text-left rounded-xl p-2.5 text-xs transition ${
                          n.is_read ? 'bg-slate-50 text-slate-500' : 'bg-sky-50/80 text-slate-900 border border-sky-100'
                        }`}
                      >
                        <p className="font-bold">{n.title}</p>
                        <p className="mt-0.5 text-[11px]">{n.body}</p>
                      </button>
                    ))}
                  </div>
                )}
              </div>
            )}
          </div>

          <button
            type="button"
            onClick={onLogout}
            aria-label="Sign out"
            className="flex items-center space-x-1 rounded-xl border border-slate-200 px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50"
          >
            <LogOut className="h-3.5 w-3.5" />
            <span className="hidden sm:inline">Sign Out</span>
          </button>
        </div>
      </div>
    </header>
  );
}
