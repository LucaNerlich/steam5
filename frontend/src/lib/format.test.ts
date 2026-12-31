import {describe, expect, it, vi} from 'vitest';
import {archiveHref, formatDate, formatPrice, formatRelativeTime, ordinal, placementTier} from './format';

describe('ordinal', () => {
    it.each([
        [1, '1st'], [2, '2nd'], [3, '3rd'], [4, '4th'], [21, '21st'], [22, '22nd'], [23, '23rd'],
        [11, '11th'], [12, '12th'], [13, '13th'], [111, '111th'], [112, '112th'], [113, '113th'],
    ])('formats %i as %s (including the 11/12/13 teens exception)', (value, expected) => {
        expect(ordinal(value)).toBe(expected);
    });
});

describe('placementTier', () => {
    it('maps the podium to medal tiers and the rest to neutral', () => {
        expect(placementTier(1)).toBe('gold');
        expect(placementTier(2)).toBe('silver');
        expect(placementTier(3)).toBe('bronze');
        expect(placementTier(4)).toBe('neutral');
        expect(placementTier(0)).toBe('neutral');
    });
});

describe('formatDate', () => {
    it('formats an ISO date string (TZ pinned to UTC in config)', () => {
        expect(formatDate('2024-01-15', 'en-US')).toBe('Jan 15, 2024');
        // Default is pinned for SSR/hydration parity, independent of the host locale.
        expect(formatDate('2024-01-15')).toBe('Jan 15, 2024');
    });

    it('passes en-US explicitly for the default locale', () => {
        const spy = vi.spyOn(Date.prototype, 'toLocaleDateString');
        try {
            formatDate('2024-01-15');
            expect(spy).toHaveBeenCalledWith('en-US', expect.anything());
        } finally {
            spy.mockRestore();
        }
    });

    it('keeps date-only strings on their calendar day in a negative-offset timezone', () => {
        // Regression guard for the off-by-one in western timezones: a date-only
        // string parsed as UTC midnight must render as the same calendar day,
        // regardless of the process timezone (e.g. America/Los_Angeles = UTC-8).
        const previousTz = process.env.TZ;
        process.env.TZ = 'America/Los_Angeles';
        try {
            expect(formatDate('2024-01-15', 'en-US')).toBe('Jan 15, 2024');
        } finally {
            if (previousTz === undefined) delete process.env.TZ;
            else process.env.TZ = previousTz;
        }
    });

    it('accepts a Date instance', () => {
        expect(formatDate(new Date('2024-12-31T00:00:00Z'), 'en-US')).toBe('Dec 31, 2024');
    });

    it('returns an empty string for an unparseable date', () => {
        expect(formatDate('not-a-date', 'en-US')).toBe('');
        expect(formatDate('2024-02-31', 'en-US')).toBe('');
    });
});

describe('formatRelativeTime', () => {
    const now = new Date('2026-07-31T12:00:00Z');

    it.each([
        ['2026-07-31T11:59:30Z', 'just now'],
        // 45–59s must still read "just now", not "0m".
        ['2026-07-31T11:59:15Z', 'just now'],
        ['2026-07-31T11:50:00Z', '10m'],
        ['2026-07-31T09:00:00Z', '3h'],
        ['2026-07-29T12:00:00Z', '2d'],
    ])('formats %s as %s', (iso, expected) => {
        expect(formatRelativeTime(iso, now)).toBe(expected);
    });

    it('returns a short date beyond a week and an empty string for invalid dates', () => {
        expect(formatRelativeTime('2026-07-20T12:00:00Z', now, 'en-US')).toBe('Jul 20, 2026');
        expect(formatRelativeTime('not-a-date', now)).toBe('');
    });
});

describe('formatPrice', () => {
    it.each([
        [1999, 'USD', '$19.99'],
        [undefined, 'USD', '$0.00'],
        [500, 'NOT_A_CURRENCY', '5.00 NOT_A_CURRENCY'],
    ])('formats %s %s as %s', (cents, currency, expected) => {
        expect(formatPrice(cents as number, currency, 'en-US')).toBe(expected);
    });
});

describe('archiveHref', () => {
    it.each([
        ['the day the archive route rejects', '2026-11-30', '2026-11-30', null],
        ['a future day', '2026-12-01', '2026-11-30', null],
        ['a finished day', '2026-11-29', '2026-11-30', '/review-guesser/archive/2026-11-29'],
        ['a missing date', null, '2026-11-30', null],
    ])('links %s', (_name, date, today, expected) => {
        expect(archiveHref(date, today)).toBe(expected);
    });
});
