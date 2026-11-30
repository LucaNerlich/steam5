// @vitest-environment happy-dom
import {afterEach, describe, expect, it, vi} from 'vitest';
import {act} from 'react';
import {createRoot} from 'react-dom/client';
import {renderToStaticMarkup} from 'react-dom/server';
import ShareControls from './ShareControls';
import type {RoundResult} from '@/lib/storage';

const storedRounds = {1: {appId: 1}, 2: {appId: 2}, 3: {appId: 3}, 4: {appId: 4}};
vi.mock('@/components/round/useStoredDay', () => ({
    default: () => ({totalRounds: 5, results: storedRounds}),
}));

const gameWeek = '2026-10-16';
const result: RoundResult = {
    appId: 10,
    pickName: 'Game',
    selectedLabel: 'Positive',
    actualBucket: 'Positive',
    totalReviews: 42,
    correct: true,
};

// Issue #371 acceptance: a render test asserts the share/result markup is
// unchanged. ShareControls must render the bare .share-inline block — the
// former inline branch, which was the branch that actually rendered (the sole
// caller passed `inline`) — without resurrecting the dead branch's
// .review-round__share wrapper, which added a desktop 8px offset and changed
// the mobile flex order.
describe('ShareControls share block markup', () => {
    it('renders div.share-inline with the share button and the Copied span', () => {
        const html = renderToStaticMarkup(
            <ShareControls
                buckets={['Positive', 'Mixed', 'Negative']}
                gameDate={gameWeek}
                totalRounds={1}
                latestRound={1}
                latest={result}
                results={{1: result}}
            />,
        );

        expect(html).toContain('<div class="share-inline">');
        expect(html).toContain('data-umami-event="share-results"');
        expect(html).toContain('Share Results');
        // The idle live region is empty so assistive tech does not announce a stale "Copied".
        expect(html).toMatch(/share-copied[^>]*><\/span>/);
    });

    it('renders the share button for a complete authoritative map', () => {
        const results = Object.fromEntries(
            [1, 2, 3, 4, 5].map(appId => [appId, {...result, appId}]),
        );
        const html = renderToStaticMarkup(
            <ShareControls
                buckets={['Positive', 'Mixed', 'Negative']}
                gameDate={gameWeek}
                totalRounds={5}
                latestRound={5}
                latest={{...result, appId: 5}}
                results={results}
                hasServerResults
            />,
        );

        expect(html).toContain('data-umami-event="share-results"');
    });

    it('stays hidden when the authoritative map is incomplete', () => {
        const results = Object.fromEntries(
            [1, 2, 3].map(appId => [appId, {...result, appId}]),
        );
        const html = renderToStaticMarkup(
            <ShareControls
                buckets={['Positive', 'Mixed', 'Negative']}
                gameDate={gameWeek}
                totalRounds={5}
                latestRound={5}
                latest={{...result, appId: 5}}
                results={results}
                hasServerResults
            />,
        );

        expect(html).not.toContain('data-umami-event="share-results"');
    });

    it('does not render the dead branch\'s .review-round__share wrapper', () => {
        const html = renderToStaticMarkup(
            <ShareControls
                buckets={['Positive', 'Mixed', 'Negative']}
                gameDate={gameWeek}
                totalRounds={1}
                latestRound={1}
                latest={result}
                results={{1: result}}
            />,
        );

        expect(html).not.toContain('review-round__share');
    });
});

describe('ShareControls copy feedback', () => {
    afterEach(() => {
        vi.unstubAllGlobals();
        delete (document as {execCommand?: unknown}).execCommand;
    });

    const renderAndClick = async () => {
        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        await act(async () => root.render(
            <ShareControls
                buckets={['Positive', 'Mixed', 'Negative']}
                gameDate={gameWeek}
                totalRounds={1}
                latestRound={1}
                latest={result}
                results={{1: result}}
            />,
        ));
        // SWR resolves the names fetch on a later tick; wait for the button to be enabled
        // rather than sleeping a fixed amount that a loaded worker can outrun.
        let button: HTMLButtonElement | undefined;
        for (let attempt = 0; attempt < 100 && !button; attempt++) {
            await act(async () => { await new Promise((resolve) => setTimeout(resolve, 20)); });
            const candidate = [...container.querySelectorAll('button')]
                .find((entry) => entry.textContent?.includes('Share Results')) as HTMLButtonElement | undefined;
            if (candidate && !candidate.disabled) button = candidate;
        }
        if (!button) throw new Error('share button did not become enabled');
        await act(async () => button!.click());
        const text = container.textContent ?? '';
        await act(async () => root.unmount());
        container.remove();
        return text;
    };

    it('reports Copy failed when the fallback refuses the copy', async () => {
        Object.defineProperty(navigator, 'clipboard', {value: undefined, configurable: true});
        (document as {execCommand?: unknown}).execCommand = vi.fn(() => false);

        expect(await renderAndClick()).toContain('Copy failed');
        expect(document.querySelectorAll('textarea').length).toBe(0);
    });

    it('reports Copied when the fallback succeeds', async () => {
        Object.defineProperty(navigator, 'clipboard', {value: undefined, configurable: true});
        (document as {execCommand?: unknown}).execCommand = vi.fn(() => true);

        expect(await renderAndClick()).toContain('Copied');
    });
});
