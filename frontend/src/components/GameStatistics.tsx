'use client';

import {Fragment} from 'react';
import {archiveHref, formatDate} from '@/lib/format';
import Link from 'next/link';
import useSWR from 'swr';
import '@/styles/components/game-statistics.css';
import {BACKEND_ORIGIN, fetchJson, fetchOptionalJson} from '@/lib/backend';

interface TopGameByReviews {
    appId: number;
    name: string;
    totalReviews: number;
    pickDate: string | null;
    roundIndex: number | null;
}

interface DailyAvgScore {
    date: string;
    avgScore: number;
    playerCount: number;
}

interface DailyAvgScoreStats {
    highest: DailyAvgScore | null;
    lowest: DailyAvgScore | null;
}

interface GameStatisticsData {
    topGamesByReviewCount: TopGameByReviews[];
    dailyAvgScores: DailyAvgScoreStats;
}

export default function GameStatistics() {
    // Stats are the section's own content: a failure must be visible, not render as "no data".
    const {data: stats, isLoading: statsLoading, error: statsError} = useSWR<GameStatisticsData>(
        '/api/stats/game', (url) => fetchJson<GameStatisticsData>(url), {revalidateOnFocus: false}
    );
    // The total-rounds line is decoration; its failure must not hide the section.
    const {data: picksData} = useSWR<{totalPicks: number} | null>(
        `${BACKEND_ORIGIN}/api/metrics/picks/summary`,
        (url) => fetchOptionalJson<{totalPicks: number}>(url),
        {revalidateOnFocus: false}
    );
    const totalRounds = picksData?.totalPicks ?? null;
    // Only the stats request gates the section: the total-rounds line is decoration and
    // renders when it arrives, so a hung picks call must not withhold the statistics.
    const loading = statsLoading;
    // The archive route 404s today's date, so never link a day that has not ended;
    // /stats/game derives these dates from picks and can return today's.

    if (statsError && !stats) {
        return (
            <section className="game-statistics">
                <h2>Game Statistics</h2>
                <p className="text-muted">Game statistics are unavailable right now.</p>
            </section>
        );
    }

    if (loading) {
        return (
            <section className="game-statistics">
                <h2>Game Statistics</h2>
                <p className="text-muted">Loading...</p>
            </section>
        );
    }

    if (!stats) {
        return null;
    }

    const dayStats = [
        {label: 'Day with Highest Average User Score', day: stats.dailyAvgScores.highest},
        {label: 'Day with Lowest Average User Score', day: stats.dailyAvgScores.lowest},
    ];

    return (
        <section className="game-statistics">
            <h2>Game Statistics</h2>
            <dl>
                {totalRounds !== null && (
                    <>
                        <dt>Total Rounds Played</dt>
                        <dd>{totalRounds.toLocaleString()}</dd>
                    </>
                )}
                <dt>Top 10 Games by Review Count</dt>
                <dd>
                    <ol>
                        {stats.topGamesByReviewCount.map((game) => {
                            const archiveUrl = archiveHref(game.pickDate);
                            const archiveLink = archiveUrl
                                ? `${archiveUrl}${game.roundIndex ? `#round-${game.roundIndex}` : ''}`
                                : null;
                            return (
                                <li key={game.appId}>
                                    <Link href={`https://store.steampowered.com/app/${game.appId}`} target="_blank" rel="noopener noreferrer">
                                        {game.name}
                                    </Link>
                                    {' '}
                                    <span className="text-muted">({game.totalReviews.toLocaleString()} reviews)</span>
                                    {archiveLink && (
                                        <>
                                            {' '}
                                            <Link href={archiveLink} className="archive-link">
                                                archive
                                            </Link>
                                        </>
                                    )}
                                </li>
                            );
                        })}
                    </ol>
                </dd>
                {dayStats.map(({label, day}) => {
                    if (!day) return null;
                    const href = archiveHref(day.date);
                    return (
                        <Fragment key={label}>
                            <dt>{label}</dt>
                            <dd>
                                {href ? (
                                    <Link href={href}>{formatDate(day.date)}</Link>
                                ) : formatDate(day.date)}
                                {' '}
                                <span className="text-muted">
                                    (avg: {day.avgScore.toFixed(2)} points, {day.playerCount} players)
                                </span>
                            </dd>
                        </Fragment>
                    );
                })}
            </dl>
        </section>
    );
}

