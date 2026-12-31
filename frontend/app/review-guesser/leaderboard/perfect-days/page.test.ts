import {describe, expect, it, vi} from 'vitest';
import {renderToStaticMarkup} from 'react-dom/server';

vi.mock('@/lib/perfectDays', () => ({
    fetchPerfectDays: vi.fn(async () => ({data: []})),
}));

describe('perfect-days page', () => {
    it('does not format the refresh time into the server HTML', async () => {
        const {default: LeaderboardPage} = await import('@/components/LeaderboardPage');
        const {Routes} = await import('../../../routes');

        const html = renderToStaticMarkup(await LeaderboardPage({
            href: Routes.leaderboardPerfectDays,
            revalidate: 3600,
        }));

        expect(html).not.toContain('Last updated');
    });
});
