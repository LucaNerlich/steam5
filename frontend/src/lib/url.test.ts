import {describe, expect, it} from 'vitest';
import {normalizeHttpsUrl} from './url';

describe('normalizeHttpsUrl', () => {
    it('keeps https, upgrades protocol-relative and http, rejects other schemes', () => {
        expect(normalizeHttpsUrl('https://cdn.example/a.jpg')).toBe('https://cdn.example/a.jpg');
        expect(normalizeHttpsUrl('//cdn.example/a.jpg')).toBe('https://cdn.example/a.jpg');
        expect(normalizeHttpsUrl('http://cdn.example/a.jpg')).toBe('https://cdn.example/a.jpg');
        expect(normalizeHttpsUrl('ftp://cdn.example/a')).toBe('');
        expect(normalizeHttpsUrl('file:///etc/passwd')).toBe('');
        expect(normalizeHttpsUrl('')).toBe('');
        expect(normalizeHttpsUrl(null)).toBe('');
    });
});
