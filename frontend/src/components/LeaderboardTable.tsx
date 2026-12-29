"use client";

import "@/styles/components/leaderboard.css";
import Avatar from "@/components/Avatar";
import useSWR from "swr";
import {useState, type CSSProperties, type ReactNode} from "react";
import {
    UserAchievement,
    getAchievementLabel,
    getAchievementTitle,
} from "@/lib/achievements";
import AchievementsTable from "@/components/AchievementsTable";
import SortableTH, {type SortDir} from "@/components/SortableTH";
import {fetchRefreshedJson, formatRefreshedAt} from "@/lib/leaderboard";
import type {LeaderEntry} from "@/lib/leaderboard";

type Refreshed<T> = {data: T[]; refreshedAt: string | null};

export type TableColumn<K extends string = string> = {
    label: string;
    title?: string;
    num?: boolean;
    style?: CSSProperties;
    sortKey?: K;
};

export function useLeaderboardTable<T>(
    endpoint: string,
    refreshInterval: number,
    initialData: T[] | null | undefined,
    messages: {error: string; loading: string; empty?: string},
) {
    const {data: result, error, isLoading} = useSWR<Refreshed<T>>(endpoint, (url: string) => fetchRefreshedJson<T[]>(url), {
        refreshInterval, revalidateOnFocus: true, focusThrottleInterval: refreshInterval,
        // No refreshedAt in the fallback: formatRefreshedAt is timezone-dependent, and
        // formatting it during the prerender makes the server HTML disagree with the
        // visitor's zone (React then discards the subtree). It is set after mount instead.
        fallbackData: initialData ? {data: initialData, refreshedAt: null} : undefined,
    });
    const resultData = result?.data;
    const data = resultData ?? ([] as T[]);
    const fallback = error && !resultData ? messages.error
        : !resultData || (isLoading && !initialData) ? messages.loading
        : data.length === 0 ? messages.empty : null;
    return {data, refreshedAt: result?.refreshedAt ?? null, fallback};
}

export function LeaderboardTableShell<K extends string = string>({ariaLabel, columns, sort, children}: {
    ariaLabel: string;
    columns: TableColumn<K>[];
    sort?: {sortKey: K | null; sortDir: SortDir; onSort: (key: K) => void};
    children: ReactNode;
}) {
    return (
        <div className="leaderboard__scroll">
            <table className="leaderboard__table" aria-label={ariaLabel}>
                <thead><tr>
                    {columns.map((col) => col.sortKey && sort ? (
                        <SortableTH key={col.label} label={col.label} keyName={col.sortKey}
                            activeKey={sort.sortKey} direction={sort.sortDir} onSort={sort.onSort}
                            title={col.title} alignNum={col.num}/>
                    ) : (
                        <th key={col.label} scope="col" className={col.num ? 'num' : undefined}
                            title={col.title} style={col.style}>{col.label}</th>
                    ))}
                </tr></thead>
                <tbody>{children}</tbody>
            </table>
        </div>
    );
}

export function LastUpdated({refreshedAt}: {refreshedAt: string | null}) {
    const text = formatRefreshedAt(refreshedAt);
    return text ? <p className="text-muted leaderboard__last-updated">Last updated: {text}</p> : null;
}

type SortKey = 'personaName' | 'totalPoints' | 'rounds' | 'streak' | 'hits' | 'flops' | 'tooHigh' | 'tooLow' | 'avgPoints';

const MODES = {
    today: {endpoint: '/api/leaderboard/today', aria: 'Today Leaderboard', timeframe: 'daily'},
    season: {endpoint: '/api/leaderboard/season', aria: 'Season Leaderboard', timeframe: 'season'},
    'weekly-floating': {endpoint: '/api/leaderboard/weekly?floating=true', aria: 'Weekly Leaderboard', timeframe: 'weekly'},
    all: {endpoint: '/api/leaderboard/all', aria: 'All-time Leaderboard', timeframe: 'all'},
} as const;

const COLUMNS: TableColumn<SortKey>[] = [
    {label: '#', num: true},
    {label: 'Player', sortKey: 'personaName'},
    {label: 'Points', sortKey: 'totalPoints', num: true},
    {label: 'Rounds', sortKey: 'rounds', num: true},
    {label: 'Streak', sortKey: 'streak', title: 'Uninterrupted daily-challenges', num: true},
    {label: 'Hits', sortKey: 'hits', title: 'Correct guess', num: true},
    {label: 'Flops', sortKey: 'flops', title: 'Zero-point rounds (3+ buckets off)', num: true},
    {label: 'Too High', sortKey: 'tooHigh', num: true},
    {label: 'Too Low', sortKey: 'tooLow', num: true},
    {label: 'Avg', sortKey: 'avgPoints', num: true},
];

/**
 * Displays a sortable leaderboard with player statistics, achievements, and average points.
 */
export default function LeaderboardTable(props: {
    mode: keyof typeof MODES;
    refreshMs?: number;
    initialData?: LeaderEntry[] | null;
    initialAchievements?: { data: UserAchievement[] } | null;
}) {
    const {endpoint, aria, timeframe} = MODES[props.mode];
    const refreshInterval = props.refreshMs ?? (props.mode === 'today' ? 60000 : 120000);
    const {data, refreshedAt, fallback} = useLeaderboardTable<LeaderEntry>(
        endpoint, refreshInterval, props.initialData,
        {error: 'Failed to load leaderboard. Please try again.', loading: 'Loading leaderboard…'},
    );

    const endpointAchievements = `/api/leaderboard/achievements?timeframe=${timeframe}`;
    const { data: achievementsData } = useSWR<{data: UserAchievement[]}>(endpointAchievements, async (url) => {
        const response = await fetch(url, {headers: {accept: 'application/json'}});
        if (!response.ok) throw new Error(`Failed to load ${url}: ${response.status}`);
        const data = await response.json();
        return { data };
    }, {
        refreshInterval,
        revalidateOnFocus: true,
        focusThrottleInterval: refreshInterval,
        dedupingInterval: refreshInterval,
        fallbackData: props.initialAchievements || undefined,
    });

    const [sortKey, setSortKey] = useState<SortKey | null>(null);
    const [sortDir, setSortDir] = useState<SortDir>('desc');

    if (fallback) return <p className="text-muted">{fallback}</p>;

    const achievementsList = achievementsData?.data || [];
    const achievementBySteamId = new Map<string, UserAchievement>();
    if (Array.isArray(achievementsList)) {
        for (const a of achievementsList) {
            if (a?.steamId && a?.userAchievement) achievementBySteamId.set(a.steamId, a);
        }
    }

    const requestSort = (key: SortKey) => {
        if (sortKey === key) {
            setSortDir((d) => (d === 'asc' ? 'desc' : 'asc'));
        } else {
            setSortKey(key);
            setSortDir(key === 'personaName' ? 'asc' : 'desc');
        }
    };

    const sorted = (() => {
        if (!sortKey) return data;
        const sortedCopy = [...data];
        sortedCopy.sort((a, b) => {
            const dir = sortDir === 'asc' ? 1 : -1;
            if (sortKey === 'personaName') {
                const an = (a.personaName || '').toLowerCase();
                const bn = (b.personaName || '').toLowerCase();
                return an.localeCompare(bn) * dir;
            }
            const av = (a[sortKey] ?? 0) as number;
            const bv = (b[sortKey] ?? 0) as number;
            if (av === bv) {
                // Tiebreak by name for deterministic ordering
                const an = (a.personaName || '').toLowerCase();
                const bn = (b.personaName || '').toLowerCase();
                return an.localeCompare(bn);
            }
            return av < bv ? -1 * dir : 1 * dir;
        });
        return sortedCopy;
    })();

    const avgTotalPoints = data.length === 0 ? 0
        : data.reduce((acc, e) => acc + (typeof e.totalPoints === 'number' ? e.totalPoints : 0), 0) / data.length;

    // Only the MV-backed leaderboards have a meaningful refresh cadence to report;
    // 'today' is always computed live.
    const showLastUpdated = props.mode !== 'today';

    return (
        <div className="leaderboard">
            <LeaderboardTableShell ariaLabel={aria} columns={COLUMNS} sort={{sortKey, sortDir, onSort: requestSort}}>
                {sorted.map((entry, i) => (
                    // steamId is the identity; profileUrl is nullable (players with no
                    // users row get null), so two entries could share a key.
                    <tr key={entry.steamId}>
                        <td className="num">{i + 1}</td>
                        <td>
                            <div className="leaderboard__player">
                                <Avatar src={entry.avatar} name={entry.personaName} size={29}/>
                                <a href={`/profile/${encodeURIComponent(entry.steamId)}`}
                                   className="leaderboard__profile-link"
                                   title={entry.personaName || 'no-name'}>
                                    <strong>{entry.personaName || 'no-name'}</strong>
                                </a>
                                {(() => {
                                    const achievement = achievementBySteamId.get(entry.steamId);
                                    const k = achievement?.userAchievement;
                                    const lbl = getAchievementLabel(k);
                                    return lbl ? (
                                        <span
                                            className="leaderboard__achievement"
                                            title={getAchievementTitle(k, achievement) ?? lbl ?? undefined}
                                            style={{
                                                marginLeft: 8,
                                                padding: '2px 6px',
                                                borderRadius: 'var(--border-radius)',
                                                backgroundColor: '#eef2ff',
                                                color: '#1e3a8a',
                                                fontSize: '0.75rem',
                                                fontWeight: 600,
                                            }}
                                        >
                                            {lbl}
                                        </span>
                                    ) : null;
                                })()}
                            </div>
                        </td>
                        <td className="num">{entry.totalPoints}</td>
                        <td className="num">{entry.rounds}</td>
                        <td className="num">{entry.streak}</td>
                        <td className="num">{entry.hits}</td>
                        <td className="num">{entry.flops}</td>
                        <td className="num">{entry.tooHigh}</td>
                        <td className="num">{entry.tooLow}</td>
                        <td className="num">{entry.avgPoints.toFixed(2)}</td>
                    </tr>
                ))}
            </LeaderboardTableShell>
            <div className="leaderboard__subline" aria-live="polite">
                Average points:&nbsp;<strong>{avgTotalPoints.toFixed(2)}</strong>
            </div>
            {showLastUpdated && <LastUpdated refreshedAt={refreshedAt}/>}

            <AchievementsTable achievements={achievementsList} leaderboardEntries={data}/>
        </div>
    );
}
