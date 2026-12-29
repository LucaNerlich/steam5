import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import {
    COMMENT_MODERATOR_STEAM_ID,
    REACTION_EMOJI,
    REACTION_TYPES,
    archiveComment,
    commentMutationError,
    commentsUrl,
    fetchComments,
    MentionSearchRateLimitedError,
    searchMentionCandidates,
    steamStoreUrl,
    toggleReaction,
    type DayComment,
    type MentionCandidate,
} from './comments';

function mockResponse(ok: boolean, body: unknown, status = ok ? 200 : 500) {
    return {
        ok,
        status,
        json: async () => body,
    } as unknown as Response;
}

let fetchMock: ReturnType<typeof vi.fn>;

beforeEach(() => {
    fetchMock = vi.fn();
    vi.stubGlobal('fetch', fetchMock);
});

afterEach(() => {
    vi.unstubAllGlobals();
});

describe('REACTION_TYPES / REACTION_EMOJI', () => {
    it('covers every reaction type with an emoji', () => {
        expect(REACTION_TYPES).toEqual(['THUMBS_UP', 'LAUGH_CRYING', 'LAUGH_TEAR', 'HUG']);
        for (const type of REACTION_TYPES) {
            expect(REACTION_EMOJI[type]).toBeTruthy();
        }
        expect(REACTION_EMOJI.THUMBS_UP).toBe('👍');
        expect(REACTION_EMOJI.LAUGH_CRYING).toBe('😂');
        expect(REACTION_EMOJI.LAUGH_TEAR).toBe('😢');
        expect(REACTION_EMOJI.HUG).toBe('🤗');
    });
});

describe('commentsUrl', () => {
    it.each([
        ['builds the day-scoped proxy path', '2026-07-31', '/api/review-game/comments/2026-07-31'],
        ['encodes special characters in the date segment', '2026/07/31', '/api/review-game/comments/2026%2F07%2F31'],
    ])('%s', (_name, date, expected) => {
        expect(commentsUrl(date)).toBe(expected);
    });
});

describe('fetchComments', () => {
    it('GETs the proxy and returns parsed comments', async () => {
        const comments: DayComment[] = [{
            id: 1,
            body: 'hi',
            createdAt: '2026-07-31T12:00:00Z',
            author: {steamId: 'u1', personaName: 'Alice', avatar: null},
            reactions: [
                {reactionType: 'THUMBS_UP', count: 2, reactedByViewer: false, reactors: ['Alice', 'Bob']},
            ],
        }];
        fetchMock.mockResolvedValue(mockResponse(true, comments));

        const result = await fetchComments('2026-07-31');

        expect(result).toEqual(comments);
        expect(fetchMock).toHaveBeenCalledWith('/api/review-game/comments/2026-07-31');
    });

    it('throws when the proxy responds non-OK', async () => {
        fetchMock.mockResolvedValue(mockResponse(false, {error: 'boom'}));

        await expect(fetchComments('2026-07-31')).rejects.toThrow('Failed to fetch comments');
    });
});

describe('toggleReaction', () => {
    it('POSTs the reaction type to the reactions proxy', async () => {
        const reactions = [{reactionType: 'THUMBS_UP', count: 1, reactedByViewer: true, reactors: ['Alice']}];
        fetchMock.mockResolvedValue(mockResponse(true, reactions));

        const result = await toggleReaction(42, 'THUMBS_UP');

        expect(result).toEqual(reactions);
        expect(fetchMock).toHaveBeenCalledWith('/api/review-game/comments/reactions/42', {
            method: 'POST',
            headers: {'content-type': 'application/json', accept: 'application/json'},
            body: JSON.stringify({reactionType: 'THUMBS_UP'}),
            cache: 'no-store',
        });
    });

    it.each([
        ['the API error message', 429, {error: 'rate_limit_exceeded'}, 'rate_limit_exceeded'],
        ['unauthorized for 401 responses', 401, {error: 'unauthenticated'}, 'unauthorized'],
        ['a fallback message when the error body is empty', 500, {}, 'Failed to toggle reaction'],
        ['ApiError.message codes for non-OK responses', 400, {error: 'Bad Request', message: 'not_current_game_day'}, 'not_current_game_day'],
    ])('throws %s', async (_name, status, body, message) => {
        fetchMock.mockResolvedValue(mockResponse(false, body, status));

        await expect(toggleReaction(42, 'HUG')).rejects.toThrow(message);
    });
});

describe('archiveComment', () => {
    it('POSTs to the archive proxy', async () => {
        fetchMock.mockResolvedValue(mockResponse(true, {ok: true}, 200));

        await archiveComment(42);

        expect(fetchMock).toHaveBeenCalledWith('/api/review-game/comments/archive/42', {
            method: 'POST',
            headers: {accept: 'application/json'},
            cache: 'no-store',
        });
    });

    it('throws unauthorized for 401 responses', async () => {
        fetchMock.mockResolvedValue(mockResponse(false, {error: 'Unauthorized'}, 401));

        await expect(archiveComment(42)).rejects.toThrow('unauthorized');
    });
});

describe('commentMutationError', () => {
    it.each([
        ['normalizes unauthorized responses', 401, {error: 'unauthenticated'}, 'fallback', 'unauthorized'],
        ['normalizes unauthorized responses', 403, {error: 'Unauthorized'}, 'fallback', 'unauthorized'],
        ['prefers snake_case ApiError.message codes', 400, {error: 'Bad Request', message: 'not_current_game_day'}, 'fallback', 'not_current_game_day'],
        ['falls back when no machine code is present', 500, {}, 'Failed to archive comment', 'Failed to archive comment'],
    ])('%s', (_name, status, body, fallback, expected) => {
        expect(commentMutationError(status, body, fallback).message).toBe(expected);
    });
});

describe('COMMENT_MODERATOR_STEAM_ID', () => {
    it('matches the hardcoded moderator account', () => {
        expect(COMMENT_MODERATOR_STEAM_ID).toBe('76561198028075069');
    });
});

describe('steamStoreUrl', () => {
    it('builds the Steam store app URL', () => {
        expect(steamStoreUrl(620)).toBe('https://store.steampowered.com/app/620');
    });
});

describe('MentionCandidate', () => {
    it('supports steamId, personaName, and an optional avatar', () => {
        const withAvatar: MentionCandidate = {steamId: 'u1', personaName: 'Alice', avatar: 'https://x/a.jpg'};
        const withoutAvatar: MentionCandidate = {steamId: 'u2', personaName: 'Bob'};

        expect(withAvatar.steamId).toBe('u1');
        expect(withoutAvatar.avatar).toBeUndefined();
    });
});

describe('searchMentionCandidates', () => {
    it('GETs the users search proxy with cache no-store and returns parsed candidates', async () => {
        const candidates: MentionCandidate[] = [{steamId: 'u1', personaName: 'Alice', avatar: null}];
        fetchMock.mockResolvedValue(mockResponse(true, candidates));

        const result = await searchMentionCandidates('ali');

        expect(result).toEqual(candidates);
        expect(fetchMock).toHaveBeenCalledWith('/api/users/search?q=ali', {cache: 'no-store'});
    });

    it('encodes special characters in the query', async () => {
        fetchMock.mockResolvedValue(mockResponse(true, []));

        await searchMentionCandidates('a b&c');

        expect(fetchMock).toHaveBeenCalledWith('/api/users/search?q=a%20b%26c', {cache: 'no-store'});
    });

    it('returns an empty list rather than throwing when the proxy responds non-OK', async () => {
        fetchMock.mockResolvedValue(mockResponse(false, {error: 'boom'}));

        const result = await searchMentionCandidates('ali');

        expect(result).toEqual([]);
    });

    it('throws MentionSearchRateLimitedError on a 429 instead of returning an empty list', async () => {
        fetchMock.mockResolvedValue(mockResponse(false, {error: 'rate_limit_exceeded'}, 429));

        await expect(searchMentionCandidates('ali')).rejects.toThrow(MentionSearchRateLimitedError);
    });
});
