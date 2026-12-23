import {BACKEND_ORIGIN, BACKEND_TIMEOUT_MS} from "@/lib/backend";
import type {ReviewGameState} from "@/types/review-game";

/**
 * Loads today's review-game state, cached for 60s under the shared `round-today` tag.
 * Returns null on any failure (non-2xx, timeout, parse) so callers can apply their own
 * error policy (page throws, layout renders an empty scope, action fails closed).
 */
export async function loadTodayState(options: {
    baseUrl?: string;
    timeoutMs?: number;
} = {}): Promise<ReviewGameState | null> {
    try {
        const res = await fetch(`${options.baseUrl ?? BACKEND_ORIGIN}/api/review-game/today`, {
            headers: {accept: "application/json"},
            next: {revalidate: 60, tags: ["round-today"]},
            signal: AbortSignal.timeout(options.timeoutMs ?? BACKEND_TIMEOUT_MS),
        });
        if (!res.ok) return null;
        return await res.json() as ReviewGameState;
    } catch {
        return null;
    }
}
