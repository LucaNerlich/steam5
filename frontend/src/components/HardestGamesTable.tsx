"use client";

import "@/styles/components/leaderboard.css";
import Link from "next/link";
import {formatDeception, formatMostMissed, HardestGame} from "@/lib/hardestGames";
import {archiveHref} from "@/lib/format";
import {
    LastUpdated,
    LeaderboardTableShell,
    useLeaderboardTable,
    type TableColumn,
} from "@/components/LeaderboardTable";

const ENDPOINT = "/api/stats/game/hardest";

const COLUMNS: TableColumn[] = [
    {label: '#', title: 'Rank by difficulty (1 = hardest)', num: true},
    {label: 'Game', title: 'Steam game name with links to the Steam store and the archive page for the latest pick date', style: {maxWidth: '220px'}},
    {label: 'Avg Score', title: 'Average points scored by all players on this game (0–5 scale)', num: true},
    {label: 'Players', title: 'Number of unique players who guessed this game', num: true},
    {label: 'Deception', title: 'Whether players consistently over-guessed (🔺) or under-guessed (🔻) the review count, and what percentage guessed in that wrong direction'},
    {label: 'Most Missed', title: 'The review-count bucket most frequently chosen when players guessed wrong (and how many times), plus the correct answer'},
];

export default function HardestGamesTable(props: {
    initialData?: HardestGame[] | null;
    refreshMs?: number;
}) {
    const refreshInterval = props.refreshMs ?? 3600000;

    const {data, refreshedAt, fallback} = useLeaderboardTable<HardestGame>(
        ENDPOINT,
        refreshInterval,
        props.initialData,
        {
            error: 'Failed to load hardest games. Please try again soon.',
            loading: 'Loading hardest games…',
            empty: 'No games available yet. Check back once more rounds have been played.',
        },
    );

    if (fallback) return <p className="text-muted">{fallback}</p>;

    return (
        <div className="leaderboard">
            <LeaderboardTableShell
                ariaLabel="Hardest games ranked by lowest average score"
                columns={COLUMNS}
            >
                {data.map((game, i) => {
                    const archive = archiveHref(game.latestPickDate);
                    return (
                        <tr key={game.appId}>
                            <td className="num">{i + 1}</td>
                            <td>
                                <span
                                    className="leaderboard__profile-link"
                                    style={{
                                        display: 'block',
                                        maxWidth: '220px',
                                        overflow: 'hidden',
                                        textOverflow: 'ellipsis',
                                        whiteSpace: 'nowrap'
                                    }}
                                    title={game.appName}
                                >
                                    {game.appName}
                                </span>
                                <span className="hardest__links">
                                    <a
                                        href={`https://store.steampowered.com/app/${game.appId}`}
                                        target="_blank"
                                        rel="noopener noreferrer"
                                    >
                                        Steam ↗
                                    </a>
                                    {" · "}
                                    {archive && (
                                        <Link href={archive} prefetch={false}>
                                            Archive
                                        </Link>
                                    )}
                                </span>
                            </td>
                            <td className="num">{game.avgScore.toFixed(1)} / 5</td>
                            <td className="num">{game.playerCount}</td>
                            <td>{formatDeception(game)}</td>
                            <td>{formatMostMissed(game)}</td>
                        </tr>
                    );
                })}
            </LeaderboardTableShell>
            <LastUpdated refreshedAt={refreshedAt}/>
        </div>
    );
}
