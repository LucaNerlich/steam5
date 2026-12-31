import {Routes} from "../../app/routes";
import type {AchievementTimeframe} from "@/lib/leaderboard";

/**
 * One list for the six leaderboard views. The toggle, the page header and any future
 * link source read this instead of repeating the hrefs — adding a view used to cost
 * three edits, and a missing header entry failed silently to the All-time copy.
 */
type LeaderboardRouteBase = {
    href: string;
    label: string;
    subline: string;
    description: string;
    keywords: string[];
    socialDescription?: string;
    crumbLabel?: string;
};

export type LeaderboardRoute = LeaderboardRouteBase & (
    | {
        kind: "leaderboard";
        endpoint: string;
        timeframe: AchievementTimeframe;
        mode: "today" | "weekly-floating" | "season" | "all";
        refreshMs: number;
    }
    | {kind: "perfect-days" | "hardest"}
);

export const LEADERBOARD_ROUTES: LeaderboardRoute[] = [
    {
        kind: "leaderboard",
        href: Routes.leaderboardToday,
        label: "Today",
        subline: "Today's total points by player",
        description: "Today's rankings and high scores for Steam Review Guesser. Daily challenge standings to compete on.",
        keywords: [
            "Steam",
            "leaderboard",
            "today",
            "daily challenge",
            "review guessing game",
            "rankings",
            "high scores",
            "weekly challenge",
            "monthly challenge",
            "compete",
        ],
        endpoint: "today",
        timeframe: "daily",
        mode: "today",
        refreshMs: 60000,
    },
    {
        kind: "leaderboard",
        href: Routes.leaderboardWeekly,
        label: "Weekly",
        subline: "Last seven days",
        description: "Last seven days rankings and high scores for Steam Review Guesser. Weekly challenge standings.",
        keywords: [
            "Steam",
            "leaderboard",
            "weekly",
            "review guessing game",
            "high scores",
            "rankings",
            "daily challenge",
            "weekly challenge",
            "monthly challenge",
            "compete",
        ],
        endpoint: "weekly?floating=true",
        timeframe: "weekly",
        mode: "weekly-floating",
        refreshMs: 120000,
    },
    {
        kind: "leaderboard",
        href: Routes.leaderboardSeason,
        label: "Season",
        subline: "Current season standings",
        description: "Current season rankings and high scores for Steam Review Guesser.",
        keywords: [
            "Steam",
            "leaderboard",
            "season",
            "review guessing game",
            "high scores",
            "rankings",
            "daily challenge",
            "weekly challenge",
            "compete",
        ],
        endpoint: "season",
        timeframe: "season",
        mode: "season",
        refreshMs: 120000,
    },
    {
        kind: "leaderboard",
        href: Routes.leaderboard,
        label: "All-time",
        subline: "Overall points summed across all days",
        description: "All-time rankings and high scores for Steam Review Guesser. Compete for the top spot.",
        keywords: [
            "Steam",
            "leaderboard",
            "review guessing game",
            "high scores",
            "rankings",
            "all-time",
            "daily challenge",
            "weekly challenge",
            "monthly challenge",
            "compete",
        ],
        endpoint: "all",
        timeframe: "all",
        mode: "all",
        refreshMs: 120000,
    },
    {
        kind: "perfect-days",
        href: Routes.leaderboardPerfectDays,
        label: "Perfect Days",
        subline: "Players who scored 25 out of 25 points in a single day",
        description: "Players who scored 25 out of 25 points in a single day, with dates, games, and links to the archive.",
        socialDescription: "Players who scored 25 out of 25 points in a single day.",
        keywords: [
            "perfect day",
            "25 points",
            "Steam",
            "review guessing",
            "leaderboard",
            "flawless",
        ],
    },
    {
        kind: "hardest",
        href: Routes.leaderboardHardest,
        label: "Hardest Games",
        subline: "Steam games players struggle with the most — ranked by lowest average score",
        description: "The Steam games players struggle with the most, ranked by lowest average score, with deception metrics and most-missed review buckets.",
        socialDescription: "The Steam games players struggle with the most, with deception metrics.",
        keywords: [
            "hardest games",
            "Steam games",
            "deception",
            "review guessing",
            "statistics",
            "difficulty",
            "leaderboard",
        ],
        crumbLabel: "Hardest",
    },
];

export function getLeaderboardRoute(href: string): LeaderboardRoute {
    const route = LEADERBOARD_ROUTES.find((candidate) => candidate.href === href);
    if (!route) throw new Error(`Unknown leaderboard route: ${href}`);
    return route;
}
