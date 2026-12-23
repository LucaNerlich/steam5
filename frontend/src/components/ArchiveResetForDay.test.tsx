// @vitest-environment happy-dom
import {act} from 'react';
import {createRoot} from 'react-dom/client';
import {afterEach, describe, expect, it, vi} from 'vitest';
import {renderToStaticMarkup} from 'react-dom/server';
import {saveRound} from '@/lib/storage';
import ArchiveResetForDay from './ArchiveResetForDay';

afterEach(() => {
    vi.unstubAllGlobals();
    window.localStorage.clear();
    document.body.innerHTML = '';
});

describe('ArchiveResetForDay', () => {
    it('does not read localStorage during the server render', () => {
        // The server cannot see localStorage; touching it while rendering is what made the
        // server emit no reset controls while the client hydration render added them.
        const key = vi.fn(() => 'review-guesser:2026-10-10');
        const getItem = vi.fn(() => JSON.stringify({results: {1: {appId: 1}}}));
        vi.stubGlobal('localStorage', {length: 1, key, getItem});

        const html = renderToStaticMarkup(<ArchiveResetForDay date="2026-10-10"/>);

        expect(html).not.toContain('Reset this day');
        expect(html).not.toContain('Reset all');
        expect(key).not.toHaveBeenCalled();
        expect(getItem).not.toHaveBeenCalled();
    });

    it('updates the reset-all control when the stored-day store changes', async () => {
        saveRound('2026-01-01', 1, 5, {
            appId: 1, selectedLabel: '1-13', actualBucket: '1-13', totalReviews: 10, correct: true,
        });
        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        await act(async () => root.render(<ArchiveResetForDay date="2026-10-10"/>));
        expect(container.textContent).toContain('Reset all');

        const resetAll = Array.from(container.querySelectorAll('button'))
            .find(button => button.textContent?.includes('Reset all'))!;
        await act(async () => {
            resetAll.click();
        });

        expect(container.textContent).not.toContain('Reset all');
        act(() => root.unmount());
    });
});
