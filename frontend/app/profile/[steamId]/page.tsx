import Image from "next/image";
import Link from "next/link";
import {notFound} from "next/navigation";
import type {Metadata} from "next";
import "@/styles/components/profile.css";
import "@/styles/components/yearRewind.css";
import PerformanceSection from "@/components/PerformanceSection";
import {formatDate, ordinal, placementTier} from "@/lib/format";
import {flattenDayRounds} from "@/lib/rounds";
import {BACKEND_ORIGIN as backend, BACKEND_TIMEOUT_MS } from "@/lib/backend";
import {formatAwardMetric} from "@/lib/seasons";
import {fetchLeaderboardData} from "@/lib/leaderboard";
import {INSIGHT_EMOJI, type InsightType} from "@/lib/insights";
import {Routes} from "../../routes";
import type {YearRewindListResponse} from "@/lib/yearRewind";

type ProfileResponse = {
    steamId: string;
    personaName?: string | null;
    avatar?: string | null;
    avatarBlurdata?: string | null;
    profileUrl?: string | null;
    stats: {
        totalPoints: number;
        rounds: number;
        hits: number;
        tooHigh: number;
        tooLow: number;
        avgPoints: number;
        perfectDays: number;
    };
    streaks?: {
        current: number;
        longest: number;
    };
    days: Array<{
        date: string;
        rounds: Array<{
            roundIndex: number;
            appId: number;
            appName?: string;
            selectedBucket: string;
            actualBucket: string;
            points: number;
        }>;
    }>;
    awards: Array<{
        seasonId: number;
        seasonNumber: number;
        seasonStart: string;
        seasonEnd: string;
        category: string;
        categoryLabel: string;
        placementLevel: number;
        metricValue: number;
        tiebreakRoll?: number | null;
    }>;
    spotlights: Array<{
        gameDate: string;
        insightType: InsightType;
        headline: string;
        detail: string;
        statLabel?: string | null;
        statValue?: number | null;
    }>;
};

export default async function ProfilePage({params}: { params: { steamId: string } }) {
    const {steamId} = await params;
    const res = await fetch(`${backend}/api/profile/${encodeURIComponent(steamId)}`, { signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS), next: { revalidate: 300, tags: [
                `profile:${steamId}`
            ] } });
    if (res.status === 404) return notFound();
    if (!res.ok) throw new Error(`Failed to load profile: ${res.status}`);
    const data = await res.json() as ProfileResponse;

    const name = data.personaName || data.steamId;
    const allDays = (data.days || []);
    const todayStr = new Date().toISOString().slice(0, 10);
    const days = allDays.filter(d => d.date !== todayStr);

    const awards = data.awards ?? [];
    const awardSeasons = groupAwardsBySeason(awards);
    const spotlights = data.spotlights ?? [];

    const rewindList = await (async (): Promise<YearRewindListResponse | null> => {
        try {
            const res = await fetch(`${backend}/api/profile/${encodeURIComponent(steamId)}/rewind`, {
                signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS),
                next: {revalidate: 3600, tags: [`profile:${steamId}`, `rewind:${steamId}`]},
            });
            if (!res.ok) return null;
            return await res.json() as YearRewindListResponse;
        } catch {
            return null;
        }
    })();
    const eligibleRewinds = (rewindList?.years ?? []).filter(y => y.eligible);
    const featuredRewind = eligibleRewinds[0] ?? null;

    // One server-side aggregate instead of shipping the whole all-time board to the browser.
    const globalHitRate = await (async (): Promise<number | null> => {
        const leaders = await fetchLeaderboardData('all', 600);
        if (!Array.isArray(leaders) || leaders.length === 0) return null;
        let hits = 0;
        let rounds = 0;
        for (const l of leaders) {
            hits += l.hits || 0;
            rounds += l.rounds || 0;
        }
        return rounds > 0 ? (hits / rounds) * 100 : null;
    })();

    return (
        <section className="container">
            <section className="profile" aria-labelledby="profile-title">
                <section className="profile__info">
                    {data.avatar && (
                        <div className="profile__avatar-wrap">
                            <Image className="profile__avatar"
                                   src={data.avatar}
                                   alt=""
                                   placeholder={data.avatarBlurdata ? 'blur' : 'empty'}
                                   blurDataURL={data.avatarBlurdata || undefined}
                                   width={56}
                                   height={56}/>
                        </div>
                    )}
                    <div>
                        <h1 id="profile-title" className="profile__title">{name}</h1>
                        <div className="profile__meta">
                            {data.profileUrl && (
                                <a href={data.profileUrl} target="_blank" rel="noopener noreferrer"
                                   className="profile__external">Open Steam profile</a>
                            )}
                        </div>
                    </div>
                </section>

                {featuredRewind && (
                    <aside className="profile__rewind-cta" aria-label="Your Year in Steam5">
                        <p>
                            <strong>Your Year in Steam5</strong>
                            {" — "}view the {featuredRewind.year} summary
                            {eligibleRewinds.length > 1 ? ` (and ${eligibleRewinds.length - 1} more)` : ""}.
                        </p>
                        <Link className="btn-cta" href={Routes.profileRewind(steamId, featuredRewind.year)}>
                            Open {featuredRewind.year}
                        </Link>
                    </aside>
                )}

                <section aria-labelledby="stats-title">
                    <h2 id="stats-title" className="sr-only">Overall stats</h2>
                    <dl className="stats-grid">
                        <div><dt>Points</dt><dd>{data.stats.totalPoints}</dd></div>
                        <div><dt>Rounds</dt><dd>{data.stats.rounds}</dd></div>
                        <div><dt>Hits</dt><dd>{data.stats.hits}</dd></div>
                        <div><dt>Too High</dt><dd>{data.stats.tooHigh}</dd></div>
                        <div><dt>Too Low</dt><dd>{data.stats.tooLow}</dd></div>
                        <div><dt>Avg</dt><dd>{data.stats.avgPoints.toFixed(2)}</dd></div>
                        <div><dt>Perfect Days</dt><dd>{data.stats.perfectDays}</dd></div>
                    </dl>
                </section>

                <section aria-labelledby="awards-title">
                    <h2 id="awards-title">Season awards</h2>
                    {awardSeasons.length === 0 ? (
                        <p className="muted">No season awards yet.</p>
                    ) : (
                        <div className="profile__awards">
                            {awardSeasons.map(season => (
                                <article key={season.seasonId ?? season.seasonNumber} className="profile__award-card">
                                    <div className="profile__award-card-header">
                                        <h3>Season #{season.seasonNumber}</h3>
                                        <p className="profile__award-card-dates">
                                            {formatDate(season.seasonStart)} – {formatDate(season.seasonEnd)}
                                        </p>
                                    </div>
                                    <ul className="profile__award-list">
                                        {season.awards.map(award => (
                                            <li
                                                className="profile__award-row"
                                                key={`${season.seasonNumber}-${award.category}-${award.placementLevel}`}>
                                                <span className={`profile__award-badge profile__award-badge--${placementTier(award.placementLevel)}`}>
                                                    {ordinal(award.placementLevel)}
                                                </span>
                                                <div className="profile__award-content">
                                                    <p className="profile__award-category">{award.categoryLabel}</p>
                                                    <p className="profile__award-metric">
                                                        {formatAwardMetric(award)}
                                                    </p>
                                                </div>
                                            </li>
                                        ))}
                                    </ul>
                                </article>
                            ))}
                        </div>
                    )}
                </section>

                <section aria-labelledby="spotlights-title">
                    <h2 id="spotlights-title">Spotlight history</h2>
                    {spotlights.length === 0 ? (
                        <p className="muted">No spotlight appearances yet.</p>
                    ) : (
                        <ul className="profile__spotlight-list">
                            {spotlights.map(s => (
                                <li className="profile__spotlight-row" key={s.gameDate}>
                                    <span className="profile__spotlight-badge" aria-hidden="true">
                                        {INSIGHT_EMOJI[s.insightType] ?? "⭐"}
                                    </span>
                                    <div className="profile__spotlight-content">
                                        <p className="profile__spotlight-headline">
                                            {s.headline} <span className="profile__spotlight-date">{formatDate(s.gameDate)}</span>
                                        </p>
                                        <p className="profile__spotlight-detail">{s.detail}</p>
                                    </div>
                                </li>
                            ))}
                        </ul>
                    )}
                </section>

                <PerformanceSection rounds={flattenDayRounds(allDays)} globalHitRate={globalHitRate} todayUtc={todayStr}
                                    currentStreak={data.streaks?.current} longestStreak={data.streaks?.longest} />

                <section aria-labelledby="days-title">
                    <h2 id="days-title">Review Guesser — Rounds by day</h2>
                    {days.length === 0 ? (
                        <p className="muted">No rounds yet.</p>
                    ) : (
                        days.map(day => (
                            <article key={day.date} className="profile__day">
                                <h3 className="profile__day-title">{day.date}</h3>
                                <div className="profile__table-wrap">
                                    <table className="profile__table">
                                        <thead>
                                        <tr>
                                            <th scope="col">Game</th>
                                            <th scope="col">Selected</th>
                                            <th scope="col">Actual</th>
                                            <th scope="col" className="num">Points</th>
                                        </tr>
                                        </thead>
                                        <tbody>
                                        {day.rounds.map(r => (
                                            <tr key={r.roundIndex}>
                                                <td className="profile__game">
                                                    <a href={`https://store.steampowered.com/app/${r.appId}`}
                                                       target="_blank" rel="noopener noreferrer">
                                                        {r.appName || r.appId}
                                                    </a>
                                                </td>
                                                <td
                                                    className={r.selectedBucket === r.actualBucket ? 'is-correct' : undefined}>{r.selectedBucket}</td>
                                                <td
                                                    className={r.selectedBucket === r.actualBucket ? 'is-correct' : undefined}>{r.actualBucket}</td>
                                                <td className="num">{r.points}</td>
                                            </tr>
                                        ))}
                                        </tbody>
                                    </table>
                                </div>
                                <div className="profile__mobile-list" aria-label={`Rounds for ${day.date}`}>
                                    {day.rounds.map(r => (
                                        <div className="profile__mobile-card" key={r.roundIndex}>
                                            <div className="profile__mobile-row">
                                                <span className="label">Game</span>
                                                <span className="value profile__game">
                                                    <a href={`https://store.steampowered.com/app/${r.appId}`} target="_blank" rel="noopener noreferrer">
                                                        {r.appName || r.appId}
                                                    </a>
                                                </span>
                                            </div>
                                            <div
                                                className={"profile__mobile-row" + (r.selectedBucket === r.actualBucket ? ' is-correct' : '')}>
                                                <span className="label">Selected</span>
                                                <span className="value">{r.selectedBucket}</span>
                                            </div>
                                            <div
                                                className={"profile__mobile-row" + (r.selectedBucket === r.actualBucket ? ' is-correct' : '')}>
                                                <span className="label">Actual</span>
                                                <span className="value">{r.actualBucket}</span>
                                            </div>
                                            <div className="profile__mobile-row">
                                                <span className="label">Points</span>
                                                <span className="value strong">{r.points}</span>
                                            </div>
                                        </div>
                                    ))}
                                </div>
                            </article>
                        ))
                    )}
                </section>
            </section>
        </section>
    );
}

type AwardSeason = {
    seasonId?: number;
    seasonNumber: number;
    seasonStart: string;
    seasonEnd: string;
    awards: ProfileResponse["awards"];
};

function groupAwardsBySeason(awards: ProfileResponse["awards"]): AwardSeason[] {
    if (!awards || awards.length === 0) return [];
    const grouped = new Map<number, AwardSeason>();
    awards.forEach(award => {
        const existing = grouped.get(award.seasonNumber);
        if (existing) {
            existing.awards.push(award);
        } else {
            grouped.set(award.seasonNumber, {
                seasonId: award.seasonId,
                seasonNumber: award.seasonNumber,
                seasonStart: award.seasonStart,
                seasonEnd: award.seasonEnd,
                awards: [award]
            });
        }
    });
    return Array.from(grouped.values()).sort((a, b) => b.seasonNumber - a.seasonNumber);
}

export const revalidate = 300;

export async function generateMetadata({params}: { params: { steamId: string } }): Promise<Metadata> {
    const {steamId} = await params;
    let name: string = steamId;
    try {
        const res = await fetch(`${backend}/api/profile/${encodeURIComponent(steamId)}`, { signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS), next: { revalidate: 300 } });
        if (res.ok) {
            const data = await res.json() as ProfileResponse;
            name = data.personaName && data.personaName.trim() ? data.personaName : steamId;
        }
    } catch {
        // ignore
    }
    const title = `${name} — Profile`;
    const description = `Achievements, daily performance, and season awards for ${name} in Steam5 Review Guesser.`;
    const path = `/profile/${encodeURIComponent(steamId)}`;
    const ogImage = `/og?variant=profile&steamId=${encodeURIComponent(steamId)}`;
    return {
        title,
        description,
        keywords: [
            'Steam',
            'profile',
            'player stats',
            'review guessing game',
            'statistics',
            'achievements',
            'history',
            'performance',
            name
        ],
        alternates: { canonical: path },
        openGraph: {
            title,
            description,
            url: path,
            images: [ogImage],
        },
        twitter: {
            card: 'summary_large_image',
            title,
            description,
            images: [ogImage],
        },
    };
}


