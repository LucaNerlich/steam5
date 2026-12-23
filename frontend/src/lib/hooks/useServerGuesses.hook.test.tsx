// @vitest-environment happy-dom
import {act} from 'react';
import {createRoot} from 'react-dom/client';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {SWRConfig} from 'swr';

const auth = vi.hoisted(() => ({steamId: 'A' as string | null}));
vi.mock('@/contexts/AuthContext', () => ({useAuth: () => ({steamId: auth.steamId})}));

import useServerGuesses from './useServerGuesses';

let snapshot: {guesses: Record<number, {appId: number}>; loading: boolean};
function Probe() {
    snapshot = useServerGuesses();
    return null;
}

let resolveA: ((value: unknown) => void) | undefined;
let resolveB: ((value: unknown) => void) | undefined;
const fetchMock = vi.fn((url: string) => new Promise((resolve) => {
    if (url.includes('steamId=A')) {
        resolveA = resolve;
    } else {
        resolveB = resolve;
    }
}));
const cacheProvider = () => new Map();

function jsonResponse(body: unknown) {
    return {ok: true, json: async () => body};
}

beforeEach(() => {
    (globalThis as {IS_REACT_ACT_ENVIRONMENT?: boolean}).IS_REACT_ACT_ENVIRONMENT = true;
    auth.steamId = 'A';
    resolveA = undefined;
    resolveB = undefined;
    fetchMock.mockClear();
    vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
    vi.unstubAllGlobals();
});

describe('useServerGuesses identity changes', () => {
    it('does not keep the previous account guesses while the new steamId key loads', async () => {
        const root = createRoot(document.createElement('div'));
        await act(async () => {
            root.render(
                <SWRConfig value={{provider: cacheProvider}}>
                    <Probe/>
                </SWRConfig>,
            );
        });
        expect(resolveA).toBeDefined();

        await act(async () => {
            resolveA!(jsonResponse([
                {roundIndex: 1, appId: 42, selectedBucket: '1-13', actualBucket: '1-13', totalReviews: 10},
            ]));
            await Promise.resolve();
        });
        expect(snapshot.guesses[1]?.appId).toBe(42);
        expect(snapshot.loading).toBe(false);

        auth.steamId = 'B';
        await act(async () => {
            root.render(
                <SWRConfig value={{provider: cacheProvider}}>
                    <Probe/>
                </SWRConfig>,
            );
        });

        // B's request is still pending: A's persisted guesses must be gone, not kept as previous data.
        expect(snapshot.guesses).toEqual({});
        expect(snapshot.loading).toBe(true);
        act(() => root.unmount());
    });
});
