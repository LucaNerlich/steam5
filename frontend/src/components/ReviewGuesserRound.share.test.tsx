// @vitest-environment happy-dom
import {act} from 'react';
import {createRoot} from 'react-dom/client';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';

const captured = vi.hoisted(() => ({props: null as null | {shareResults?: Record<number, {appId: number}>}}));
vi.mock('../../app/review-guesser/[round]/actions', () => ({submitGuessAction: vi.fn()}));
vi.mock('@/components/AuthWarningModal', () => ({default: () => null}));
vi.mock('@/components/DayComments', () => ({default: () => null}));
vi.mock('@/components/round/GuessSubmissionCard', () => ({default: () => null}));
vi.mock('@/components/round/RoundResultSection', () => ({
    default: (props: {shareResults?: Record<number, {appId: number}>}) => {
        captured.props = props;
        return null;
    },
}));
vi.mock('@/components/round/useAuthWarningGate', () => ({
    default: () => ({
        showAuthWarning: false,
        isGating: false,
        handleAuthGuardedSubmit: vi.fn(),
        handleLogin: vi.fn(),
        handleSkip: vi.fn(),
        handleIgnore: vi.fn(),
    }),
}));
vi.mock('@/components/round/useStoredDay', () => ({
    default: () => ({
        totalRounds: 1,
        // Stale complete results from a previous pick set (old appId).
        results: {1: {appId: 999, selectedLabel: '1-13', actualBucket: '1-13', totalReviews: 5, correct: true}},
    }),
    notifyStoredDayChanged: vi.fn(),
}));
vi.mock('@/lib/hooks/useServerGuesses', () => ({
    // Server guesses are still loading for the freshly graded round.
    default: () => ({guesses: {}, loading: true}),
}));
vi.mock('@/lib/hooks/useRoundArrowNavigation', () => ({default: vi.fn()}));
vi.mock('@/contexts/AuthContext', () => ({
    useAuth: () => ({isSignedIn: true, refreshAuth: vi.fn(), steamId: '76561198000000001'}),
}));
vi.mock('@/lib/roundPlay', () => ({
    deriveRoundPlay: () => ({
        phase: 'graded',
        selection: '1-13',
        signedOut: false,
        response: {appId: 42, actualBucket: '1-13', totalReviews: 10, correct: true},
    }),
}));

import ReviewGuesserRound from './ReviewGuesserRound';

beforeEach(() => {
    (globalThis as {IS_REACT_ACT_ENVIRONMENT?: boolean}).IS_REACT_ACT_ENVIRONMENT = true;
    captured.props = null;
    window.scrollTo = vi.fn();
});

afterEach(() => {
    document.body.innerHTML = '';
});

describe('ReviewGuesserRound share results', () => {
    it('passes the pick-validated map, not undefined, while server guesses load', async () => {
        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        await act(async () => {
            root.render(
                <ReviewGuesserRound
                    appId={42}
                    buckets={['1-13', '14-100']}
                    roundIndex={1}
                    totalRounds={1}
                    pickName="Game"
                    gameDate="2026-10-16"
                    dayGames={[{appId: 42, name: 'Game'}]}
                />,
            );
        });

        const shareResults = captured.props?.shareResults;
        expect(shareResults).toBeDefined();
        expect(shareResults?.[1]?.appId).toBe(42);
        act(() => root.unmount());
    });
});
