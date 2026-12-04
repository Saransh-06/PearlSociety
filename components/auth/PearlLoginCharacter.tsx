'use client';

import React, { useEffect, useState } from 'react';
import { Building2, CircleCheck, Eye, EyeOff, Lock, Receipt, ShieldCheck } from 'lucide-react';

export type CharacterLookTarget = 'idle' | 'email' | 'password' | 'otp';

interface PearlLoginCharacterProps {
  portal: 'resident' | 'admin';
  lookTarget: CharacterLookTarget;
  passwordFocused: boolean;
  passwordVisible: boolean;
  emailLength: number;
}

export function PearlLoginCharacter({
  portal,
  lookTarget,
  passwordFocused,
  passwordVisible,
  emailLength,
}: PearlLoginCharacterProps) {
  const [pointerTilt, setPointerTilt] = useState({ rx: 0, ry: 0 });
  const [blinking, setBlinking] = useState(false);

  useEffect(() => {
    if (typeof window === 'undefined') return;
    if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) return;

    const interval = window.setInterval(() => {
      setBlinking(true);
      window.setTimeout(() => setBlinking(false), 180);
    }, 4600);

    return () => window.clearInterval(interval);
  }, []);

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (
      e.pointerType !== 'mouse' ||
      window.matchMedia('(max-width: 768px), (pointer: coarse), (prefers-reduced-motion: reduce)').matches
    ) {
      return;
    }
    const rect = e.currentTarget.getBoundingClientRect();
    const nx = (e.clientX - rect.left) / rect.width - 0.5;
    const ny = (e.clientY - rect.top) / rect.height - 0.5;
    setPointerTilt({
      rx: Number((-ny * 5).toFixed(2)),
      ry: Number((nx * 6).toFixed(2)),
    });
  };

  const resetPointer = () => setPointerTilt({ rx: 0, ry: 0 });

  const isPrivacyCovered = passwordFocused && !passwordVisible;
  const isPasswordPeeking = passwordFocused && passwordVisible;

  // Subtle natural gaze shift toward the form when typing email or OTP
  const emailShiftDeg = lookTarget === 'email' ? Math.min(4, 1.5 + emailLength * 0.08) : 0;
  const effectiveRy = isPrivacyCovered
    ? -7
    : isPasswordPeeking
    ? 3
    : lookTarget === 'email'
    ? emailShiftDeg
    : lookTarget === 'otp'
    ? 3.5
    : pointerTilt.ry;
  const effectiveRx = isPrivacyCovered ? 3 : lookTarget === 'email' ? -1.5 : pointerTilt.rx;

  const statusLabel = isPrivacyCovered
    ? 'Privacy mode — looking away'
    : isPasswordPeeking
    ? 'Password visible — verify carefully'
    : lookTarget === 'email'
    ? 'Checking your email details'
    : lookTarget === 'otp'
    ? 'Ready for 6-digit OTP'
    : portal === 'admin'
    ? 'Admin 2FA protected'
    : 'Secure resident portal';

  return (
    <div
      className="auth-character-stage"
      onPointerMove={handlePointerMove}
      onPointerLeave={resetPointer}
      aria-hidden="true"
    >
      <div className="auth-character-ring" />
      <div className="auth-character-glow" />

      <div
        className={`auth-character-card ${isPrivacyCovered ? 'is-privacy' : ''} ${
          isPasswordPeeking ? 'is-peeking' : ''
        } ${blinking ? 'is-blinking' : ''}`}
        style={{
          transform: `perspective(900px) rotateX(${effectiveRx}deg) rotateY(${effectiveRy}deg)`,
        }}
      >
        <img
          src="/pearl-character.png"
          alt=""
          draggable={false}
          className="auth-character-img"
        />

        {/* Subtle animated privacy visor when password field is focused & hidden */}
        <div className={`auth-privacy-veil ${isPrivacyCovered ? 'visible' : ''}`}>
          <span className="auth-privacy-badge">
            <EyeOff className="h-3.5 w-3.5" />
            <span>Password hidden</span>
          </span>
        </div>

        <div className={`auth-peek-badge ${isPasswordPeeking ? 'visible' : ''}`}>
          <Eye className="h-3.5 w-3.5" />
          <span>Password shown</span>
        </div>
      </div>

      {/* Floating glass feature tiles matching loading screen */}
      <div className="auth-float-tile tile-top-left">
        <ShieldCheck className="h-4 w-4" />
      </div>
      <div className="auth-float-tile tile-top-right">
        <Receipt className="h-4 w-4" />
      </div>
      <div className="auth-float-tile tile-bottom-left">
        <Building2 className="h-4 w-4" />
      </div>
      <div className="auth-float-tile tile-bottom-right">
        {portal === 'admin' ? <Lock className="h-4 w-4" /> : <CircleCheck className="h-4 w-4" />}
      </div>

      <div className="auth-character-status">
        <span className={`auth-status-dot ${blinking ? 'blink' : ''}`} />
        <span>{statusLabel}</span>
      </div>
    </div>
  );
}
