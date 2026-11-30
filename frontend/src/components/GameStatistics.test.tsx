import {beforeEach, describe, expect, it, vi} from 'vitest';
import {renderToStaticMarkup} from 'react-dom/server';
import React from 'react';
import useSWR from 'swr';
import GameStatistics from './GameStatistics';

vi.mock('swr', () => ({default: vi.fn()}));

describe('GameStatistics error surface', () => {
    beforeEach(() => vi.mocked(useSWR).mockReset());

    it('shows the failure instead of rendering nothing when the stats request fails', () => {
        // The fix's whole point: an outage must be visible, not an empty "no data" section.
        vi.mocked(useSWR)
            .mockReturnValueOnce({data: undefined, error: new Error('502'), isLoading: false} as never)
            .mockReturnValueOnce({data: null, isLoading: false} as never);

        const html = renderToStaticMarkup(<GameStatistics/>);

        expect(html).toContain('Game statistics are unavailable right now.');
    });
});
