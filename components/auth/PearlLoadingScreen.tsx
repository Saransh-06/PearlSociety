import { Building2, CircleCheck, Receipt, ShieldCheck } from 'lucide-react';

const flowMarks = [
  { className: 'loading-mark-home', Icon: Building2 },
  { className: 'loading-mark-proof', Icon: Receipt },
  { className: 'loading-mark-check', Icon: CircleCheck },
  { className: 'loading-mark-shield', Icon: ShieldCheck },
];

export function PearlLoadingScreen() {
  return (
    <main className="pearl-loading" role="status" aria-live="polite" aria-label="Loading Pearl Society">
      <div className="loading-orbit" aria-hidden="true">
        {flowMarks.map(({ className, Icon }) => (
          <span className={`loading-mark ${className}`} key={className}>
            <Icon />
          </span>
        ))}
        <span className="loading-orbit-pearl" />
      </div>
      <img className="loading-logo" src="/assets/pearl-society-icon.svg" alt="" />
      <div className="loading-wordmark" aria-hidden="true">PEARL <b>SOCIETY</b></div>
      <p className="loading-caption">Preparing your secure space</p>
      <div className="loading-progress" aria-hidden="true"><span /></div>
    </main>
  );
}
