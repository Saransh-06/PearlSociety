import { describe, expect, it } from 'vitest';
import { formatInrAmount, formatOptionalText, parseFiniteAmount } from '../lib/format';

describe('format helpers', () => {
  it('parseFiniteAmount handles null, undefined, empty, literal null/undefined, NaN, and valid numbers', () => {
    expect(parseFiniteAmount(null)).toBeNull();
    expect(parseFiniteAmount(undefined)).toBeNull();
    expect(parseFiniteAmount('')).toBeNull();
    expect(parseFiniteAmount('   ')).toBeNull();
    expect(parseFiniteAmount('null')).toBeNull();
    expect(parseFiniteAmount('undefined')).toBeNull();
    expect(parseFiniteAmount('NaN')).toBeNull();
    expect(parseFiniteAmount(Number.NaN)).toBeNull();
    expect(parseFiniteAmount(Number.POSITIVE_INFINITY)).toBeNull();
    expect(parseFiniteAmount('abc')).toBeNull();
    expect(parseFiniteAmount('27.00')).toBe(27);
    expect(parseFiniteAmount(27)).toBe(27);
    expect(parseFiniteAmount('1500.50')).toBe(1500.5);
  });

  it('formatInrAmount never returns ₹NaN and uses fallback for missing/invalid values', () => {
    expect(formatInrAmount(null)).toBe('Not extracted');
    expect(formatInrAmount(undefined)).toBe('Not extracted');
    expect(formatInrAmount('')).toBe('Not extracted');
    expect(formatInrAmount('null')).toBe('Not extracted');
    expect(formatInrAmount('undefined')).toBe('Not extracted');
    expect(formatInrAmount(Number.NaN)).toBe('Not extracted');
    expect(formatInrAmount(null, '—')).toBe('—');
    expect(formatInrAmount('27.00')).toBe('₹27');
    expect(formatInrAmount(27)).toBe('₹27');
    expect(formatInrAmount(2500)).toBe('₹2,500');
  });

  it('formatOptionalText rejects blank and literal null/undefined/NaN strings', () => {
    expect(formatOptionalText(null)).toBe('Not extracted');
    expect(formatOptionalText(undefined)).toBe('Not extracted');
    expect(formatOptionalText('')).toBe('Not extracted');
    expect(formatOptionalText('   ')).toBe('Not extracted');
    expect(formatOptionalText('null')).toBe('Not extracted');
    expect(formatOptionalText('undefined')).toBe('Not extracted');
    expect(formatOptionalText('NaN')).toBe('Not extracted');
    expect(formatOptionalText('406215735118')).toBe('406215735118');
  });
});
