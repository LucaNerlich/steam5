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
        signatureApp?: {
            appId: number;
            name: string;
            rounds: number;
            avgPoints: number;
        } | null;
        community?: {
            reactionsReceived: number;
            topReactedComments: Array<{
                commentId: number;
                gameDate?: string | null;
                body: string;
                reactionCount: number;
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
