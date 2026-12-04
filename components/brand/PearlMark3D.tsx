import React from 'react';

interface PearlMark3DProps {
  className?: string;
}

/**
 * Lightweight CSS/SVG 3D-styled Pearl Society mark with layered bevel,
 * soft specular sheen, and accessible contrast in both light and dark modes.
 */
export function PearlMark3D({ className = 'h-10 w-10' }: PearlMark3DProps) {
  return (
    <div className={`ps-mark-3d relative inline-flex shrink-0 items-center justify-center ${className}`}>
      <svg viewBox="0 0 48 48" className="h-full w-full drop-shadow-md" fill="none" aria-hidden="true">
        <defs>
          <linearGradient id="psMarkBody" x1="6" y1="4" x2="42" y2="44" gradientUnits="userSpaceOnUse">
            <stop offset="0%" stopColor="#3f7864" />
            <stop offset="55%" stopColor="#264b3e" />
            <stop offset="100%" stopColor="#162e27" />
          </linearGradient>
          <linearGradient id="psMarkRim" x1="4" y1="2" x2="44" y2="46" gradientUnits="userSpaceOnUse">
            <stop offset="0%" stopColor="#fdfbf6" stopOpacity="0.45" />
            <stop offset="100%" stopColor="#8fa58a" stopOpacity="0.12" />
          </linearGradient>
          <linearGradient id="psBadge3D" x1="24" y1="24" x2="36" y2="38" gradientUnits="userSpaceOnUse">
            <stop offset="0%" stopColor="#fdfbf6" />
            <stop offset="100%" stopColor="#e4dcc8" />
          </linearGradient>
        </defs>
        <rect x="2" y="3" width="44" height="44" rx="14" fill="#0d1d18" fillOpacity="0.35" />
        <rect x="1" y="1" width="45" height="45" rx="14" fill="url(#psMarkBody)" stroke="url(#psMarkRim)" strokeWidth="1.2" />
        <path
          d="M12 22.5 23.5 12l11.5 10.5M15 20.5v13.5h17V20.5"
          stroke="#f3eee2"
          strokeWidth="2.3"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
        <circle cx="30" cy="31" r="7.5" fill="url(#psBadge3D)" />
        <path
          d="m26.8 31 2.2 2.2 4-4.2"
          stroke="#1d3a33"
          strokeWidth="2.1"
          strokeLinecap="round"
          strokeLinejoin="round"
        />
      </svg>
    </div>
  );
}
