'use server';

import {getAuth} from '@/lib/serverAuth';
import {BACKEND_ORIGIN, BACKEND_TIMEOUT_MS, bearerAuthHeaders} from '@/lib/backend';

const MAX_BODY_LENGTH = 1000;

const COMMENT_ERROR_MESSAGES: Record<string, string> = {
    day_not_complete: 'Finish all rounds for this day before commenting.',
    not_current_game_day: 'Comments are only open for today’s game.',
    rate_limit_exceeded: 'Too many comments — try again in a minute.',
    body_too_long: `Comments must be ${MAX_BODY_LENGTH} characters or fewer.`,
};

export type CommentActionState = {
    ok: boolean;
    error?: string;
    unauthorized?: boolean;
    /** True when the POST may have succeeded but the client never saw a response. */
    outcomeUnknown?: boolean;
    commentId?: number;
};

/**
 * Extracts a machine error code from either controller Map bodies (`error`)
 * or {@code ApiError} bodies (`message` holds the code; `error` is the HTTP reason phrase).
 */
function upstreamErrorCode(body: {error?: string; message?: string} | null | undefined): string | undefined {
    const isCode = (value: string | undefined): value is string =>
        typeof value === 'string' && /^[a-z][a-z0-9_]*$/.test(value);

    if (isCode(body?.error)) return body.error;
    if (isCode(body?.message)) return body.message;
    return undefined;
}

/**
 * Submits a day comment using the server-side session.
 *
 */
export async function postCommentAction(
    _prev: CommentActionState | undefined,
    formData: FormData,
): Promise<CommentActionState> {
    // Auth gate first: exported server actions are public POST endpoints, so the
    // session is established before any other logic. Input validation still runs
    // before the unauthorized return so malformed input reports the same errors
    // it always did.
    const token = await getAuth();

    const gameDateRaw = formData.get('gameDate');
    const bodyRaw = formData.get('body');

    const gameDate = typeof gameDateRaw === 'string' ? gameDateRaw.trim() : '';
    const body = typeof bodyRaw === 'string' ? bodyRaw.trim() : '';

    if (!gameDate || !/^\d{4}-\d{2}-\d{2}$/.test(gameDate)) {
        return {ok: false, error: 'Invalid date'};
    }
    if (!body) {
        return {ok: false, error: 'Comment cannot be empty'};
    }
    if (body.length > MAX_BODY_LENGTH) {
        return {ok: false, error: `Comments must be ${MAX_BODY_LENGTH} characters or fewer.`};
    }

    if (!token) {
        return {ok: false, unauthorized: true, error: 'Sign in with Steam to post a comment.'};
    }

    try {
        const authHeaders = bearerAuthHeaders(token);
        if (!authHeaders) {
            console.error('Blocked comment bearer egress: untrusted backend origin', BACKEND_ORIGIN);
            return {ok: false, error: 'Could not reach the comment service — please try again.'};
        }
        const res = await fetch(
            `${BACKEND_ORIGIN}/api/review-game/comments/${encodeURIComponent(gameDate)}`,
            {
                method: 'POST',
                headers: {
                    'content-type': 'application/json',
                    accept: 'application/json',
                    ...authHeaders,
                },
                body: JSON.stringify({body}),
                cache: 'no-store',
                signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS),
            },
        );

        if (res.status === 401) {
            return {ok: false, unauthorized: true, error: 'Sign in with Steam to post a comment.'};
        }
        if (res.status === 502 || res.status === 503 || res.status === 504) {
            // Gateway-level failure after the backend may have committed the comment:
            // treat it like a network failure so the UI does not invite a duplicate post.
            return {
                ok: false,
                outcomeUnknown: true,
                error: 'We could not confirm whether your comment was posted. Check the list before posting again.',
            };
        }
        if (!res.ok) {
            const err = await res.json().catch(() => ({})) as {error?: string; message?: string};
            const code = upstreamErrorCode(err);
            return {
                ok: false,
                error: (code && COMMENT_ERROR_MESSAGES[code]) || code || `Upstream error ${res.status}`,
            };
        }

        const json = await res.json() as {id?: number};
        return {ok: true, commentId: typeof json.id === 'number' ? json.id : undefined};
    } catch (e) {
        console.error('postCommentAction failed', e);
        // Ambiguous failure: the comment may already exist. Do not prompt a retry.
        return {
            ok: false,
            outcomeUnknown: true,
            error: 'We could not confirm whether your comment was posted. Check the list before posting again.',
        };
    }
}
