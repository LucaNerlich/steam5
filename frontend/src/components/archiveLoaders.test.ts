import {afterEach, describe, expect, it, vi} from 'vitest';
import * as archiveDay from '../../app/review-guesser/archive/[date]/page';
import * as archiveIndex from '../../app/review-guesser/archive/page';
import * as seasonDetail from '../../app/review-guesser/seasons/[seasonNumber]/page';
import * as seasonsIndex from '../../app/review-guesser/seasons/page';

afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
});

describe('archive/season loaders distinguish missing from unavailable', () => {
    it('returns null for a missing archive day and throws for a 5xx', {timeout: 20000}, async () => {
        vi.stubGlobal('fetch', vi.fn(async () => new Response('gone', {status: 404})));
        await expect(archiveDay.loadArchived('2026-01-01')).resolves.toBeNull();

        vi.stubGlobal('fetch', vi.fn(async () => new Response('boom', {status: 503})));
        await expect(archiveDay.loadArchived('2026-01-01')).rejects.toThrow('503');

        vi.stubGlobal('fetch', vi.fn(async () => { throw new Error('network'); }));
        await expect(archiveDay.loadArchived('2026-01-01')).rejects.toThrow('network');
    });

    it('treats a malformed archive date (backend 400) as not found', async () => {
        vi.stubGlobal('fetch', vi.fn(async () => new Response('bad', {status: 400})));
        await expect(archiveDay.loadArchived('2025-10-1')).resolves.toBeNull();
    });

    it('keeps the archive route revalidating hourly so a cached notFound heals', {timeout: 20000}, async () => {
        // notFound() depends on today's UTC date; a year-long revalidate kept serving the
        // day-specific 404 after the day ended.
        const page = archiveDay;
        expect(page.revalidate).toBeLessThanOrEqual(3600);
    });

    it('revalidates the answers payload hourly so a bad 200 heals', {timeout: 20000}, async () => {
        const fetchMock = vi.fn(async () => new Response('[]', {status: 200}));
        vi.stubGlobal('fetch', fetchMock);

        await archiveDay.loadAnswers('2026-01-01');

        const init = (fetchMock.mock.calls[0] as unknown as [unknown, { next?: { revalidate?: number } }] | undefined)?.[1];
        expect(init?.next?.revalidate ?? Infinity).toBeLessThanOrEqual(3600);
    });

    it('answers {} only for an absent day and throws on a real failure', {timeout: 20000}, async () => {
        // The throw is the whole fix: a swallowed 5xx used to be baked into the page cache.
        vi.stubGlobal('fetch', vi.fn(async () => new Response('gone', {status: 404})));
        await expect(archiveDay.loadAnswers('2026-01-01')).resolves.toEqual({});

        vi.stubGlobal('fetch', vi.fn(async () => new Response('boom', {status: 503})));
        await expect(archiveDay.loadAnswers('2026-01-01')).rejects.toThrow('503');

        vi.stubGlobal('fetch', vi.fn(async () => new Response('"nope"', {status: 200})));
        await expect(archiveDay.loadAnswers('2026-01-01')).rejects.toThrow('Unexpected answers payload');

        // The removed code also swallowed a rejected fetch; a timeout must not be baked in.
        vi.stubGlobal('fetch', vi.fn(async () => { throw new Error('network'); }));
        await expect(archiveDay.loadAnswers('2026-01-01')).rejects.toThrow('network');
    });

    it('throws when the archive month endpoint fails', async () => {
        vi.stubGlobal('fetch', vi.fn(async () => new Response('boom', {status: 500})));
        await expect(archiveIndex.loadMonthArchiveDays('2026-01', 60)).rejects.toThrow('500');
    });

    it('returns null for a missing season and throws for a 5xx', async () => {
        vi.stubGlobal('fetch', vi.fn(async () => new Response('gone', {status: 404})));
        await expect(seasonDetail.fetchSeasonDetail('1')).resolves.toBeNull();
        vi.stubGlobal('fetch', vi.fn(async () => new Response('boom', {status: 503})));
        await expect(seasonDetail.fetchSeasonDetail('1')).rejects.toThrow('503');
    });

    it('distinguishes a failed seasons list from an empty one', async () => {

        vi.stubGlobal('fetch', vi.fn(async () => new Response('boom', {status: 503})));
        await expect(seasonsIndex.loadSeasons()).resolves.toBeNull();

        vi.stubGlobal('fetch', vi.fn(async () => Response.json([])));
        await expect(seasonsIndex.loadSeasons()).resolves.toEqual([]);
    });
});
