// @vitest-environment happy-dom
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';

const fetchRewindList = vi.hoisted(() => vi.fn());
vi.mock('@/lib/yearRewind', () => ({fetchRewindList}));
vi.mock('@/lib/leaderboard', () => ({fetchLeaderboardData: vi.fn().mockResolvedValue([])}));
vi.mock('next/navigation', () => ({notFound: vi.fn()}));

import ProfilePage from './page';

const STEAM_ID = '76561198000000001';
const profile = {
    steamId: STEAM_ID,
    personaName: 'Alice',
    stats: {totalPoints: 0, rounds: 0, hits: 0, tooHigh: 0, tooLow: 0, avgPoints: 0, perfectDays: 0},
    streaks: {current: 0, longest: 0},
    days: [],
    awards: [],
    spotlights: [],
};

beforeEach(() => {
    fetchRewindList.mockReset();
    fetchRewindList.mockResolvedValue(null);
    vi.stubGlobal('fetch', vi.fn().mockResolvedValue({
        status: 200,
        ok: true,
        json: async () => profile,
    }));
});

afterEach(() => {
    vi.unstubAllGlobals();
});

describe('ProfilePage rewind CTA', () => {
    it('asks fetchRewindList for a 300s-revalidated list instead of opting out of ISR', async () => {
        await ProfilePage({params: Promise.resolve({steamId: STEAM_ID})} as never);

        expect(fetchRewindList).toHaveBeenCalledWith(STEAM_ID, {revalidate: 300});
    });
});
