'use server';

import type {GuessResponse} from "@/types/review-game";
import {getAuth} from '@/lib/serverAuth';
import {allowedBackendOrigin} from '@/lib/requestOrigin';
import {BACKEND_ORIGIN, BACKEND_TIMEOUT_MS, bearerAuthHeaders} from '@/lib/backend';
import {loadTodayState} from '@/lib/reviewGameServer';

const MAX_BUCKET_GUESS_LENGTH = 50;

export type GuessActionState = {
    ok: boolean;
    // The pick this action was requested for, stamped on EVERY branch — failures
    // included. The round page reuses its component across rounds, so without the
    // stamp a previous round's error/auth notice would be attributed to the next one.
    appId?: number;
    error?: string;
    response?: GuessResponse;
    // The session cookie was present but the backend rejected it (401). The user
    // believes they are signed in, but they are not.
    unauthorized?: boolean;
    // Whether the guess was saved under an authenticated identity. False means it
    // was submitted anonymously (no cookie) and does not count toward the leaderboard.
    persisted?: boolean;
};

/** Loads today's allowed bucket labels from the backend; null when unavailable. */
async function loadTodayBuckets(backend: string): Promise<string[] | null> {
    const data = await loadTodayState({baseUrl: backend, timeoutMs: 3000});
    return data && Array.isArray(data.buckets) ? data.buckets : null;
}

export async function submitGuessAction(_prev: GuessActionState | undefined, formData: FormData): Promise<GuessActionState> {
    // Auth gate first: exported server actions are public POST endpoints, so the
    // session token is read before any other logic. Anonymous callers (no token)
    // are allowed and submit via the backend's anonymous guess endpoint.
    const token = await getAuth();

    const appIdRaw = formData.get('appId');
    const bucketGuess = formData.get('bucketGuess');

    // Accept only complete decimal strings — parseInt would silently truncate
    // prefixes like "10abc", "1.5", or "1e2" to 10/1 — and require a positive
    // safe integer so oversized values never reach the backend.
    const appId = typeof appIdRaw === 'string' && /^\d+$/.test(appIdRaw) ? Number(appIdRaw) : NaN;
    // Stamp the requested pick on every branch this action returns, so callers can
    // discard a previous round's failure once the player has moved on.
    const requestedAppId = Number.isSafeInteger(appId) && appId > 0 ? appId : undefined;
    if (!Number.isSafeInteger(appId) || appId <= 0 || typeof bucketGuess !== 'string'
        || bucketGuess.length === 0 || bucketGuess.length > MAX_BUCKET_GUESS_LENGTH) {
        return {ok: false, appId: requestedAppId, error: 'Invalid input'};
    }

    try {
        const authHeaders = token ? bearerAuthHeaders(token) : null;
        // The anonymous path still needs a trusted origin for /today and /guess; a
        // missing bearer header for a token request means the origin was rejected.
        if (!allowedBackendOrigin(BACKEND_ORIGIN) || (token && !authHeaders)) {
            console.error('Blocked guess bearer egress: untrusted backend origin', BACKEND_ORIGIN);
            return {ok: false, appId: requestedAppId, error: 'Could not reach the game service — please try again.'};
        }
        // Reject values that are not one of today's bucket labels so arbitrary strings
        // never reach the backend (which would persist them verbatim and grade them
        // leniently). Fail closed when today's buckets cannot be loaded.
        const allowedBuckets = await loadTodayBuckets(BACKEND_ORIGIN);
        if (!allowedBuckets) {
            return {ok: false, appId, error: 'Could not load today’s game — please try again'};
        }
        if (!allowedBuckets.includes(bucketGuess)) {
            return {ok: false, appId, error: 'Invalid input'};
        }
        const url = token ? `${BACKEND_ORIGIN}/api/review-game/guess-auth` : `${BACKEND_ORIGIN}/api/review-game/guess`;
        const res = await fetch(url, {
            method: 'POST',
            headers: {
                'content-type': 'application/json',
                'accept': 'application/json',
                ...(authHeaders ?? {}),
            },
            body: JSON.stringify({appId, bucketGuess}),
            signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS),
            // Avoid caching mutations
            cache: 'no-store',
        });
        if (!res.ok) {
            // A 401 on the authenticated endpoint means the cookie is present but
            // invalid/expired — the user thinks they are signed in but is not.
            if (token && res.status === 401) {
                return {ok: false, appId, unauthorized: true, error: 'unauthorized'};
            }
            return {ok: false, appId, error: `Upstream error ${res.status}`};
        }
        const json: GuessResponse = await res.json();
        // persisted is true only when an authenticated request succeeded; a guess
        // sent to the anonymous endpoint (no cookie) is not saved to the leaderboard.
        return {ok: true, appId, response: json, persisted: Boolean(token)};
    } catch (e) {
        console.error('submitGuessAction failed', e);
        // Do not surface fetch internals (hosts, ports, connection errors) to the client.
        return {ok: false, appId, error: 'Could not reach the game server — try again'};
    }
}

