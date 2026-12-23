import {describe, expect, it} from 'vitest';
import {normalizeHttpsUrl} from './url';

describe('normalizeHttpsUrl', () => {
    it('keeps https, upgrades protocol-relative and http, rejects other schemes', () => {
        expect(normalizeHttpsUrl('https://cdn.example/a.jpg')).toBe('https://cdn.example/a.jpg');
        expect(normalizeHttpsUrl('//cdn.example/a.jpg')).toBe('https://cdn.example/a.jpg');
        expect(normalizeHttpsUrl('http://cdn.example/a.jpg')).toBe('https://cdn.example/a.jpg');
        expect(normalizeHttpsUrl('ftp://cdn.example/a')).toBe('');
        expect(normalizeHttpsUrl('file:///etc/passwd')).toBe('');
        expect(normalizeHttpsUrl('HTTPS://cdn.example/a.jpg')).toBe('');
        // Relative and scheme-less values pass through unchanged; callers still check https.
        expect(normalizeHttpsUrl('/app/123')).toBe('/app/123');
        expect(normalizeHttpsUrl('')).toBe('');
        expect(normalizeHttpsUrl(null)).toBe('');
    });
});
