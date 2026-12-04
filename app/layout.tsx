import type { Metadata } from 'next';
import './globals.css';

export const metadata: Metadata = {
  title: 'Pearl Society',
  description:
    'Society maintenance payments, statement matching, approvals, and resident ledgers.',
  icons: {
    icon: '/assets/pearl-society-icon.svg',
    shortcut: '/assets/pearl-society-icon.svg',
    apple: '/assets/pearl-society-icon.svg',
  },
};

export default function RootLayout({
  children,
}: {
  children: React.ReactNode;
}) {
  return (
    <html lang="en" suppressHydrationWarning>
      <head>
        <script
          dangerouslySetInnerHTML={{
            __html: `(function(){try{var k='ps-theme';var s=localStorage.getItem(k);var d=s==='dark'||(s!=='light'&&window.matchMedia&&window.matchMedia('(prefers-color-scheme: dark)').matches);if(d){document.documentElement.classList.add('dark');document.documentElement.dataset.theme='dark';}else{document.documentElement.classList.remove('dark');document.documentElement.dataset.theme='light';}}catch(e){}})();`,
          }}
        />
        <link rel="preconnect" href="https://fonts.googleapis.com" />
        <link rel="preconnect" href="https://fonts.gstatic.com" crossOrigin="anonymous" />
        <link
          href="https://fonts.googleapis.com/css2?family=Plus+Jakarta+Sans:wght@400;500;600;700;800&display=swap"
          rel="stylesheet"
        />
      </head>
      <body className="min-h-screen bg-slate-50 font-['Plus_Jakarta_Sans',sans-serif] antialiased">
        {children}
      </body>
    </html>
  );
}
