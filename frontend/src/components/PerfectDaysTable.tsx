"use client";

import "@/styles/components/leaderboard.css";
import Avatar from "@/components/Avatar";
import Link from "next/link";
import {PerfectDay} from "@/lib/perfectDays";
import {formatDate, archiveHref} from "@/lib/format";
import {
    LastUpdated,
    LeaderboardTableShell,
    useLeaderboardTable,
    type TableColumn,
} from "@/components/LeaderboardTable";

const ENDPOINT = "/api/stats/game/perfect-days";

const RECORD_COLUMNS: TableColumn[] = [
    {label: '#', title: 'Rank', num: true},
    {label: 'Player', title: 'Player'},
    {label: 'Date', title: 'Date of the perfect day'},
    {label: 'Games', title: 'Games played that day'},
    {label: 'Archive', title: 'Link to the archive page for this date'},
];

const PLAYER_COLUMNS: TableColumn[] = [
    {label: '#', title: 'Rank', num: true},
    {label: 'Player', title: 'Player'},
    {label: 'Perfect Days', title: 'Number of perfect days', num: true},
];

/**
 * Displays perfect-day records and player rankings.
 */
export default function PerfectDaysTable(props: {
    initialData?: PerfectDay[] | null;
    refreshMs?: number;
}) {
    const refreshInterval = props.refreshMs ?? 3600000;

    const {data, refreshedAt, fallback} = useLeaderboardTable<PerfectDay>(
        ENDPOINT,
        refreshInterval,
        props.initialData,
        {
            error: 'Failed to load perfect days. Please try again soon.',
            loading: 'Loading perfect days…',
            empty: 'No perfect days yet. Be the first!',
        },
    );

    const playerCounts = (() => {
        const counts = new Map<string, { steamId: string; name: string; avatar?: string | null; count: number }>();
        for (const entry of data) {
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

    if (fallback) return <p className="text-muted">{fallback}</p>;

    return (
        <div className="leaderboard">
            <LeaderboardTableShell
                ariaLabel="Perfect days — players who scored 25 points"
                columns={RECORD_COLUMNS}
            >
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
            </LeaderboardTableShell>
            <LastUpdated refreshedAt={refreshedAt}/>

            <h2 className="leaderboard__subtitle">Player Rankings</h2>
            <LeaderboardTableShell
                ariaLabel="Players ranked by number of perfect days"
                columns={PLAYER_COLUMNS}
            >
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
            </LeaderboardTableShell>
        </div>
    );
}
