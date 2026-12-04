'use client';

import React, { useEffect, useRef, useState } from 'react';
import { Copy, Check, Bell, LogOut, ShieldCheck, User, Sun, Moon, X } from 'lucide-react';
import { MembershipInfo, NotificationRecord } from '@/lib/api-client';
import { PearlMark3D } from '@/components/brand/PearlMark3D';
import { ThemeMode, applyTheme, resolveInitialTheme } from '@/lib/theme';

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
  const [theme, setTheme] = useState<ThemeMode>('light');
  const notifContainerRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    setTheme(resolveInitialTheme());
  }, []);

  useEffect(() => {
    if (!notifOpen) return;
    const handlePointerDown = (event: PointerEvent) => {
      if (notifContainerRef.current && !notifContainerRef.current.contains(event.target as Node)) {
        setNotifOpen(false);
      }
    };
    const handleKeyDown = (event: KeyboardEvent) => {
      if (event.key === 'Escape') {
        setNotifOpen(false);
      }
    };
    document.addEventListener('pointerdown', handlePointerDown);
    document.addEventListener('keydown', handleKeyDown);
    return () => {
      document.removeEventListener('pointerdown', handlePointerDown);
      document.removeEventListener('keydown', handleKeyDown);
    };
  }, [notifOpen]);

  const unreadCount = notifications.filter((n) => !n.is_read).length;

  const handleToggleTheme = () => {
    const next: ThemeMode = theme === 'dark' ? 'light' : 'dark';
    setTheme(next);
    applyTheme(next, true);
  };

  const handleCopyUpi = () => {
    if (!societyUpi) return;
    navigator.clipboard.writeText(societyUpi);
    setCopied(true);
    setTimeout(() => setCopied(false), 2000);
  };

  return (
    <header className="sticky top-0 z-30 border-b border-slate-200/80 bg-white/95 backdrop-blur-md dark:border-emerald-950/60 dark:bg-[#13231e]/95">
      <div className="flex h-16 items-center justify-between px-4 sm:px-6 lg:px-8">
        <div className="flex items-center space-x-3">
          <PearlMark3D className="h-9 w-9" />
          <div>
            <div className="flex items-center space-x-2">
              <span className="text-base sm:text-lg font-extrabold tracking-tight text-slate-900 dark:text-[#f3eee2]">
                PEARL <span className="text-emerald-800 dark:text-emerald-400">SOCIETY</span>
              </span>
              <span className="inline-flex items-center space-x-1 rounded-full bg-slate-100 px-2.5 py-0.5 text-[10px] font-bold uppercase tracking-wider text-slate-700 dark:bg-emerald-950/70 dark:text-emerald-200">
                {activeMembership.role === 'resident' ? <User className="h-3 w-3 text-sky-600 dark:text-sky-400" /> : <ShieldCheck className="h-3 w-3 text-indigo-600 dark:text-emerald-400" />}
                <span>{activeMembership.role}</span>
              </span>
            </div>
            <p className="text-[11px] text-slate-500 dark:text-emerald-200/70">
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
            <div className="hidden md:flex items-center space-x-2 rounded-full border border-slate-200 bg-slate-50 px-3 py-1 text-xs dark:border-emerald-900/60 dark:bg-[#0f1d19]">
              <span className="text-slate-500 font-medium">UPI:</span>
              <span className="font-mono font-bold text-sky-700 dark:text-emerald-300">{societyUpi}</span>
              <button
                type="button"
                onClick={handleCopyUpi}
                aria-label="Copy society UPI ID"
                className="text-slate-400 hover:text-slate-700 dark:hover:text-emerald-200"
              >
                {copied ? <Check className="h-3.5 w-3.5 text-emerald-600" /> : <Copy className="h-3.5 w-3.5" />}
              </button>
            </div>
          )}

          <button
            type="button"
            onClick={handleToggleTheme}
            aria-label={theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'}
            aria-pressed={theme === 'dark'}
            title={theme === 'dark' ? 'Switch to light mode' : 'Switch to dark mode'}
            className="rounded-xl border border-slate-200 p-2 text-slate-600 hover:bg-slate-50 dark:border-emerald-900/60 dark:text-emerald-200 dark:hover:bg-emerald-950/60"
          >
            {theme === 'dark' ? <Sun className="h-4 w-4 text-amber-300" /> : <Moon className="h-4 w-4" />}
          </button>

          {/* Notification bell */}
          <div className="relative" ref={notifContainerRef}>
            <button
              type="button"
              aria-label={`Notifications (${unreadCount} unread)`}
              aria-expanded={notifOpen}
              aria-haspopup="dialog"
              onClick={() => setNotifOpen((o) => !o)}
              className="relative rounded-xl border border-slate-200 p-2 text-slate-600 hover:bg-slate-50 dark:border-emerald-900/60 dark:text-emerald-200 dark:hover:bg-emerald-950/60"
            >
              <Bell className="h-4 w-4" />
              {unreadCount > 0 && (
                <span className="absolute -top-1 -right-1 flex h-4 min-w-4 items-center justify-center rounded-full bg-rose-600 px-1 text-[10px] font-bold text-white">
                  {unreadCount}
                </span>
              )}
            </button>

            {notifOpen && (
              <div
                role="dialog"
                aria-label="Notifications"
                className="absolute right-0 mt-2 w-80 rounded-2xl border border-slate-200 bg-white p-3 shadow-xl z-50 dark:border-emerald-900/70 dark:bg-[#13231e]"
              >
                <div className="flex items-center justify-between border-b border-slate-100 pb-2 mb-2 dark:border-emerald-950">
                  <span className="text-xs font-bold text-slate-900 dark:text-[#f3eee2]">Notifications</span>
                  <div className="flex items-center space-x-2">
                    {unreadCount > 0 && (
                      <button
                        type="button"
                        onClick={onMarkAllNotificationsRead}
                        className="text-[11px] font-semibold text-sky-600 hover:text-sky-800 dark:text-emerald-400"
                      >
                        Mark all read
                      </button>
                    )}
                    <button
                      type="button"
                      onClick={() => setNotifOpen(false)}
                      aria-label="Close notifications"
                      className="rounded-lg p-0.5 text-slate-400 hover:bg-slate-100 hover:text-slate-700 dark:hover:bg-emerald-950"
                    >
                      <X className="h-3.5 w-3.5" />
                    </button>
                  </div>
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
                          n.is_read
                            ? 'bg-slate-50 text-slate-500 dark:bg-[#0f1d19] dark:text-emerald-200/60'
                            : 'bg-sky-50/80 text-slate-900 border border-sky-100 dark:bg-emerald-950/60 dark:border-emerald-800/70 dark:text-[#f3eee2]'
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
            className="flex items-center space-x-1 rounded-xl border border-slate-200 px-3 py-1.5 text-xs font-semibold text-slate-700 hover:bg-slate-50 dark:border-emerald-900/60 dark:text-emerald-100 dark:hover:bg-emerald-950/60"
          >
            <LogOut className="h-3.5 w-3.5" />
            <span className="hidden sm:inline">Sign Out</span>
          </button>
        </div>
      </div>
    </header>
  );
}
