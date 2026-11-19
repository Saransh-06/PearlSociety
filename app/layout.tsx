import type { Metadata } from 'next';
import './globals.css';

export const metadata: Metadata = {
  title: 'Pearl Society — Smart Society. Seamless Payments.',
  description:
    'AI-powered, screenshot-first housing society maintenance payment and automated reconciliation platform.',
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
    <html lang="en">
      <head>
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
