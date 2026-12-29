import {afterEach, describe, expect, it, vi} from 'vitest';
import {NextRequest, NextResponse} from 'next/server';
import {GET} from './route';

const req = (timeframe: string) =>
    new NextRequest(`https://steam5.org/api/leaderboard/achievements?timeframe=${timeframe}`);

afterEach(() => {
    vi.unstubAllGlobals();
    vi.restoreAllMocks();
});

describe('GET achievements timeframe', () => {
    it.each([
        ['passes monthly through with the backend 1h TTL', 'monthly', 'monthly', 3600],
        ['maps the backend today alias to daily', 'today', 'daily', 300],
        ['lowercases a case variant', 'DAILY', 'daily', undefined],
        ['normalizes an unknown timeframe to all-time instead of minting a 24h key', 'not-a-timeframe', 'all', 86400],
    ])('%s', async (_name, input, timeframe, revalidate) => {
        const fetchMock = vi.fn(async () => NextResponse.json([]));
        vi.stubGlobal('fetch', fetchMock);

        const res = await GET(req(input));

        expect(res.status).toBe(200);
        const [url, init] = fetchMock.mock.calls[0] as unknown as [string, RequestInit];
        expect(url).toContain(`timeframe=${timeframe}`);
        if (revalidate !== undefined) {
            expect((init.next as {revalidate: number}).revalidate).toBe(revalidate);
        }
    });
});
