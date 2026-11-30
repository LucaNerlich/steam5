import {beforeEach, describe, expect, it, vi} from 'vitest';

// The mock factory throws, so every import attempt rejects; the retry is observable
// because each attempt logs, whereas a cached rejection would log once.
vi.mock('dashjs', () => {
    throw new Error('chunk load failed');
});

describe('loadDashModule', () => {
    beforeEach(() => vi.resetModules());

    it('does not cache a failed import, so a retry tries again', async () => {
        const errors: unknown[] = [];
        const spy = vi.spyOn(console, 'error').mockImplementation((...args: unknown[]) => {
            errors.push(args);
        });
        const {loadDashModule} = await import('./GameInfoVideos');

        await expect(loadDashModule()).resolves.toBeNull();
        await expect(loadDashModule()).resolves.toBeNull();

        expect(errors.filter((args) => String((args as unknown[])[0]).includes('dash.js'))).toHaveLength(2);
        spy.mockRestore();
    });
});
