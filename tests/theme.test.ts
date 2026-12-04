import { describe, expect, it, vi } from 'vitest';
import { THEME_STORAGE_KEY, applyTheme, getStoredTheme, resolveInitialTheme } from '../lib/theme';

describe('theme helpers', () => {
  it('reads stored theme and falls back to system preference', () => {
    const store = new Map<string, string>();
    const classToggle = vi.fn();
    const dataset: Record<string, string> = {};

    vi.stubGlobal('window', {
      localStorage: {
        getItem: (k: string) => store.get(k) ?? null,
        setItem: (k: string, v: string) => {
          store.set(k, v);
        },
      },
      matchMedia: (query: string) => ({
        matches: query.includes('dark'),
      }),
    });
    vi.stubGlobal('document', {
      documentElement: {
        classList: { toggle: classToggle },
        dataset,
      },
    });

    expect(getStoredTheme()).toBeNull();
    expect(resolveInitialTheme()).toBe('dark');

    applyTheme('light', true);
    expect(store.get(THEME_STORAGE_KEY)).toBe('light');
    expect(classToggle).toHaveBeenCalledWith('dark', false);
    expect(dataset.theme).toBe('light');
    expect(resolveInitialTheme()).toBe('light');

    applyTheme('dark', true);
    expect(store.get(THEME_STORAGE_KEY)).toBe('dark');
    expect(classToggle).toHaveBeenCalledWith('dark', true);
    expect(dataset.theme).toBe('dark');

    vi.unstubAllGlobals();
  });
});
