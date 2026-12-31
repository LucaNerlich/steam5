import {fetchBackendJson} from "@/lib/backend";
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
    const {data} = await fetchBackendJson<ReviewGameState>("/api/review-game/today", {
        baseUrl: options.baseUrl,
        timeoutMs: options.timeoutMs,
        revalidate: 60,
        tags: ["round-today"],
    });
    return data;
}
