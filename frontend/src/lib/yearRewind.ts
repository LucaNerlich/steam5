import {formatDate} from "@/lib/format";
import {BACKEND_ORIGIN, BACKEND_TIMEOUT_MS} from "@/lib/backend";

export type YearRewindListResponse = {
    steamId: string;
    personaName?: string | null;
    productName: string;
    minRounds: number;
    years: Array<{
        year: number;
        start: string;
        endExclusive: string;
        rounds: number;
        eligible: boolean;
        path: string;
    }>;
};

export type YearRewindResponse = {
    steamId: string;
    personaName?: string | null;
    avatar?: string | null;
    avatarBlurdata?: string | null;
    productName: string;
    year: number;
    available: boolean;
    reason?: string | null;
    eligibility: {
        rounds: number;
        minRounds: number;
        eligible: boolean;
    };
    range?: {
        start: string;
        endExclusive: string;
        lastInclusive: string;
        firstPlayed?: string | null;
        lastPlayed?: string | null;
        partial: boolean;
    };
    stats?: {
        totalPoints: number;
        rounds: number;
        activeDays: number;
        hits: number;
        tooHigh: number;
        tooLow: number;
        avgPoints: number;
        perfectDays: number;
        perfectDayList?: Array<{ date: string; points: number }>;
        flopDays?: number;
        flopDayList?: Array<{ date: string; points: number }>;
        flopDayMaxPoints?: number;
        longestStreak: number;
    } | null;
    moments?: {
        bias: "TOO_HIGH" | "TOO_LOW" | "BALANCED" | string;
        hitRate: number;
        community?: {
            commentCount?: number;
            comments?: Array<{
                commentId: number;
                gameDate?: string | null;
                body: string;
                reactionCount?: number;
            }>;
            /** @deprecated Rematerialize; kept for stale snapshots until job rewrite. */
            reactionsReceived?: number;
            /** @deprecated Rematerialize; kept for stale snapshots until job rewrite. */
            topReactedComments?: Array<{
                commentId: number;
                gameDate?: string | null;
                body: string;
                reactionCount?: number;
            }>;
        } | null;
    } | null;
    awards?: Array<{
        seasonId: number;
        seasonNumber: number;
        seasonStart: string;
        seasonEnd: string;
        category: string;
        categoryLabel: string;
        placementLevel: number;
        metricValue: number;
    }>;
    spotlights?: Array<{
        gameDate: string;
        insightType: string;
        headline: string;
        detail: string;
        statLabel?: string | null;
        statValue?: number | null;
    }>;
    share?: {
        path: string;
        ogVariant: string;
    };
};

/**
 * Guarded optional loader for the profile's rewind-year list. Returns null on any
 * failure (HTTP error, timeout, parse error) so callers can render without it.
 * Defaults to a no-store fetch for the force-dynamic rewind page; the profile page
 * passes {revalidate: 300} so it does not opt the route out of ISR.
 */
export async function fetchRewindList(
    steamId: string,
    options: { revalidate?: number } = {},
): Promise<YearRewindListResponse | null> {
    try {
        const res = await fetch(`${BACKEND_ORIGIN}/api/profile/${encodeURIComponent(steamId)}/rewind`, {
            signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS),
            headers: {accept: "application/json"},
            ...(options.revalidate === undefined
                ? {cache: "no-store"}
                : {next: {revalidate: options.revalidate, tags: [`profile:${steamId}`]}}),
        });
        if (!res.ok) return null;
        return await res.json() as YearRewindListResponse;
    } catch {
        return null;
    }
}

export function biasCopy(bias: string): { title: string; detail: string } {
    switch (bias) {
        case "TOO_HIGH":
            return {
                title: "Eternal optimist",
                detail: "You guessed review counts high more often than low.",
            };
        case "TOO_LOW":
            return {
                title: "Cautious estimator",
                detail: "You guessed review counts low more often than high.",
            };
        default:
            return {
                title: "Balanced instincts",
                detail: "Your high and low misses were evenly matched.",
            };
    }
}

/** Count always follows the stored day list so header and table cannot disagree. */
export function dayListCount(days: Array<{ date: string; points: number }> | null | undefined): number {
    return Array.isArray(days) ? days.length : 0;
}

/**
 * Labeled window is Dec 1 (prev year) → Dec 1 (year label), i.e. start → endExclusive.
 * Do not use lastInclusive (Nov 30) — that contradicts the locked half-open copy.
 */
export function formatRewindWindow(range: { start: string; endExclusive: string }): string {
    return `${formatDate(range.start)} → ${formatDate(range.endExclusive)}`;
}

export type YearRewindComment = {
    commentId: number;
    gameDate?: string | null;
    body: string;
    reactionCount?: number;
};

/** Prefer full comment list; fall back to legacy reacted-only field until rematerialize. */
export function rewindComments(
    community: NonNullable<NonNullable<YearRewindResponse["moments"]>["community"]> | null | undefined,
): YearRewindComment[] {
    if (!community) return [];
    if (Array.isArray(community.comments) && community.comments.length > 0) {
        return community.comments;
    }
    if (Array.isArray(community.topReactedComments) && community.topReactedComments.length > 0) {
        return community.topReactedComments;
    }
    return Array.isArray(community.comments) ? community.comments : [];
}
