'use client';

import { useEffect, useState } from 'react';
import { Building2, CircleCheck, Receipt, ShieldCheck } from 'lucide-react';

const STEPS = [
  'Connecting residents',
  'Securing your payments',
  'Preparing your dashboard',
];

function Logo() {
  return (
    <div className="ps-logo">
      <img
        src="/assets/pearl-society-icon.svg"
        alt=""
        aria-hidden="true"
        className="ps-logo-mark"
      />
      <span className="ps-wordmark">
        PEARL <b>SOCIETY</b>
      </span>
    </div>
  );
}

function Ring({ className = '' }: { className?: string }) {
  return (
    <div className={`ps-spinner ${className}`} role="status" aria-label="Loading Pearl Society">
      <svg viewBox="0 0 48 48" className="ps-spin ps-spinner-svg" aria-hidden="true">
        <circle
          cx="24"
          cy="24"
          r="22"
          fill="none"
          stroke="#fff"
          strokeOpacity=".14"
          strokeWidth="1.5"
        />
        <circle
          cx="24"
          cy="24"
          r="22"
          fill="none"
          stroke="#d9c9a0"
          strokeWidth="1.5"
          strokeLinecap="round"
          strokeDasharray="30 108"
        />
      </svg>
      <img
        src="/assets/pearl-society-icon.svg"
        alt=""
        aria-hidden="true"
        className="ps-pulse ps-spinner-mark"
      />
    </div>
  );
}

function Status() {
  const [step, setStep] = useState(0);

  useEffect(() => {
    const timer = window.setInterval(() => {
      setStep((current) => (current + 1) % STEPS.length);
    }, 3600);

    return () => window.clearInterval(timer);
  }, []);

  return (
    <p key={step} className="ps-status" aria-live="polite">
      {STEPS[step]}
    </p>
  );
}

const FEATURE_ICONS = {
  shield: ShieldCheck,
  payment: Receipt,
  building: Building2,
  check: CircleCheck,
} as const;

type FeatureIconKey = keyof typeof FEATURE_ICONS;

function FeatureTile({
  icon,
  className,
  delay,
}: {
  icon: FeatureIconKey;
  className: string;
  delay: string;
}) {
  const Icon = FEATURE_ICONS[icon];
  return (
    <div
      aria-hidden="true"
      className={`ps-tile ${className}`}
      style={{ animationDelay: `${delay}, ${delay}` }}
    >
      <Icon className="ps-tile-icon" strokeWidth={1.6} />
    </div>
  );
}

function Hero() {
  const characterImage = '/pearl-character.png';

  return (
    <div className="ps-hero">
      {[0, 1.6, 3.2].map((delay) => (
        <span
          key={delay}
          aria-hidden="true"
          className="ps-orbit-ring"
          style={{ animationDelay: `${delay}s` }}
        />
      ))}

      <div aria-hidden="true" className="ps-hero-glow" />

      <img
        src={characterImage}
        alt=""
        aria-hidden="true"
        className="ps-character"
        draggable={false}
      />

      <FeatureTile icon="shield" className="ps-tile-shield" delay=".6s" />
      <FeatureTile icon="payment" className="ps-tile-payment" delay=".8s" />
      <FeatureTile icon="building" className="ps-tile-building" delay="1s" />
      <FeatureTile icon="check" className="ps-tile-check" delay="1.2s" />
    </div>
  );
}

export function PearlLoadingScreen() {
  return (
    <section className="ps-loading" aria-label="Pearl Society is loading">
      <header className="ps-header">
        <Logo />
        <span className="ps-tagline">Secure and organised</span>
      </header>

      <main className="ps-main">
        <Hero />

        <div className="ps-content">
          <div className="ps-copy">
            <h1>A more organised society</h1>
            <p>Getting your society ready…</p>
          </div>

          <div className="ps-status-pill">
            <Ring />
            <div className="ps-status-text">
              <Status />
            </div>
          </div>
        </div>
      </main>
    </section>
  );
}
