export function parseFiniteAmount(value: unknown): number | null {
  if (value === null || value === undefined) return null;
  if (typeof value === 'string') {
    const trimmed = value.trim();
    if (!trimmed || trimmed.toLowerCase() === 'null' || trimmed.toLowerCase() === 'undefined') {
      return null;
    }
  }
  const num = Number(value);
  return Number.isFinite(num) ? num : null;
}

export function formatInrAmount(value: unknown, fallback = 'Not extracted'): string {
  const num = parseFiniteAmount(value);
  return num !== null ? `₹${num.toLocaleString('en-IN')}` : fallback;
}

export function formatOptionalText(value: unknown, fallback = 'Not extracted'): string {
  if (value === null || value === undefined) return fallback;
  const text = String(value).trim();
  const lower = text.toLowerCase();
  if (!text || lower === 'null' || lower === 'undefined' || lower === 'nan') {
    return fallback;
  }
  return text;
}
