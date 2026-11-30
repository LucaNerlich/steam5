"use client";

import "@/styles/components/leaderboard.css";
import Avatar from "@/components/Avatar";
import Link from "next/link";
import useSWR from "swr";
import {PerfectDay} from "@/lib/perfectDays";
import {fetchRefreshedJson, formatRefreshedAt} from "@/lib/leaderboard";
import {formatDate, archiveHref} from "@/lib/format";

const ENDPOINT = "/api/stats/game/perfect-days";

type Fetched = Awaited<ReturnType<typeof fetcher>>;
const fetcher = (url: string) => fetchRefreshedJson<PerfectDay[]>(url);

/**
 * Displays perfect-day records and player rankings.
 *
 * @param props - Configuration for initial data, refresh metadata, and refresh timing.
 * @param props.initialData - Optional perfect-day records used while fetching updated data.
 * @param props.refreshMs - Optional interval, in milliseconds, for refreshing the records.
 */
export default function PerfectDaysTable(props: {
    initialData?: PerfectDay[] | null;
    refreshMs?: number;
}) {
    const refreshInterval = props.refreshMs ?? 3600000;

    const {data: perfectDaysResult, error, isLoading} = useSWR<Fetched>(ENDPOINT, fetcher, {
        refreshInterval,
        revalidateOnFocus: true,
        focusThrottleInterval: refreshInterval,
        // No refreshedAt in the fallback: formatRefreshedAt is timezone-dependent, and
        // formatting it during the prerender makes the server HTML disagree with the
        // visitor's zone (React then discards the subtree). It is set after mount instead.
        fallbackData: props.initialData ? {data: props.initialData, refreshedAt: null} : undefined,
    });

    const data = perfectDaysResult?.data;
    const refreshedAt = perfectDaysResult?.refreshedAt ?? null;
    const lastUpdatedText = formatRefreshedAt(refreshedAt);

    const playerCounts = (() => {
        const counts = new Map<string, { steamId: string; name: string; avatar?: string | null; count: number }>();
        for (const entry of data ?? []) {
            const key = entry.steamId;
            const existing = counts.get(key);
            if (existing) {
                existing.count++;
            } else {
                counts.set(key, {steamId: entry.steamId, name: entry.personaName, avatar: entry.avatar, count: 1});
            }
        }
        return [...counts.values()].sort((a, b) => b.count - a.count);
    })();

    if (error && !data) {
        return <p className="text-muted">Failed to load perfect days. Please try again soon.</p>;
    }
    if (isLoading && !props.initialData) {
        return <p className="text-muted">Loading perfect days…</p>;
    }
    if (!data) {
        return <p className="text-muted">Loading perfect days…</p>;
    }
    if (data.length === 0) {
        return <p className="text-muted">No perfect days yet. Be the first!</p>;
    }

    return (
        <div className="leaderboard">
            <div className="leaderboard__scroll">
                <table className="leaderboard__table" aria-label="Perfect days — players who scored 25 points">
                    <thead>
                    <tr>
                        <th scope="col" className="num" title="Rank">#</th>
                        <th scope="col" title="Player">Player</th>
                        <th scope="col" title="Date of the perfect day">Date</th>
                        <th scope="col" title="Games played that day">Games</th>
                        <th scope="col" title="Link to the archive page for this date">Archive</th>
                    </tr>
                    </thead>
                    <tbody>
                    {data.map((entry, i) => {
                    const archive = archiveHref(entry.gameDate);
                    return (
                        <tr key={`${entry.steamId}-${entry.gameDate}`}>
                            <td className="num">{i + 1}</td>
                            <td>
                                <div className="leaderboard__player">
                                    <Avatar src={entry.avatar} name={entry.personaName} size={29}/>
                                    <span className="leaderboard__profile-link" title={entry.personaName}>{entry.personaName}</span>
                                </div>
                            </td>
                            <td>{formatDate(entry.gameDate)}</td>
                            <td style={{maxWidth: 300, overflow: 'hidden', textOverflow: 'ellipsis', whiteSpace: 'nowrap'}} title={entry.appNames.join(', ')}>
                                {entry.appNames.join(', ')}
                            </td>
                            <td>
                                {archive && (
                                    <Link href={archive} prefetch={false}>
                                        View
                                    </Link>
                                )}
                            </td>
                        </tr>
                    );
                })}
                    </tbody>
                </table>
            </div>
            {lastUpdatedText && (
                <p className="text-muted leaderboard__last-updated">
                    Last updated: {lastUpdatedText}
                </p>
            )}

            <h2 className="leaderboard__subtitle">Player Rankings</h2>
            <div className="leaderboard__scroll">
                <table className="leaderboard__table" aria-label="Players ranked by number of perfect days">
                    <thead>
                    <tr>
                        <th scope="col" className="num" title="Rank">#</th>
                        <th scope="col" title="Player">Player</th>
                        <th scope="col" className="num" title="Number of perfect days">Perfect Days</th>
                    </tr>
                    </thead>
                    <tbody>
                    {playerCounts.map((player, i) => (
                        <tr key={player.steamId}>
                            <td className="num">{i + 1}</td>
                            <td>
                                <div className="leaderboard__player">
                                    <Avatar src={player.avatar} name={player.name} size={29}/>
                                    <span className="leaderboard__profile-link" title={player.name}>{player.name}</span>
                                </div>
                            </td>
                            <td className="num">{player.count}</td>
                        </tr>
                    ))}
                    </tbody>
                </table>
            </div>
        </div>
    );
}
