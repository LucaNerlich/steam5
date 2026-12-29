import Image from "next/image";
import Link from "next/link";
import {notFound} from "next/navigation";
import type {Metadata} from "next";
import "@/styles/components/profile.css";
import "@/styles/components/yearRewind.css";
import PerformanceSection from "@/components/PerformanceSection";
import {formatDate, ordinal, placementTier} from "@/lib/format";
import {flattenDayRounds} from "@/lib/rounds";
import {fetchBackendJson} from "@/lib/backend";
import {formatAwardMetric} from "@/lib/seasons";
import {fetchLeaderboardData} from "@/lib/leaderboard";
import {INSIGHT_EMOJI} from "@/lib/insights";
import {pageMetadata} from "@/lib/seo";
import {Routes} from "../../routes";
import {fetchRewindList, type ProfileAward, type ProfileResponse} from "@/lib/yearRewind";

export default async function ProfilePage({params}: { params: { steamId: string } }) {
    const {steamId} = await params;
    const {data, status} = await fetchBackendJson<ProfileResponse>(
        `/api/profile/${encodeURIComponent(steamId)}`,
        {revalidate: 300, tags: [`profile:${steamId}`]},
    );
    if (status === 404) return notFound();
    if (!data) throw new Error(`Failed to load profile: ${status}`);

    const name = data.personaName || data.steamId;
    const allDays = (data.days || []);
    const todayStr = new Date().toISOString().slice(0, 10);
    const days = allDays.filter(d => d.date !== todayStr);

    const awards = data.awards ?? [];
    const awardSeasons = groupAwardsBySeason(awards);
    const spotlights = data.spotlights ?? [];

    const rewindList = await fetchRewindList(steamId, {revalidate: 300});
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
                                    currentStreak={data.streaks.current} longestStreak={data.streaks.longest} />

                <section aria-labelledby="days-title">
                    <h2 id="days-title">Review Guesser — Rounds by day</h2>
                    {days.length === 0 ? (
                        <p className="muted">No rounds yet.</p>
                    ) : (
                        days.map(day => (
                            <article key={day.date} className="profile__day">
                                <h3 className="profile__day-title">{day.date}</h3>
                                <div className="profile__table-wrap">
                                    <table className="profile__table" aria-label={`Rounds for ${day.date}`}>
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
                                                <td className="profile__game" data-label="Game">
                                                    <a href={`https://store.steampowered.com/app/${r.appId}`}
                                                       target="_blank" rel="noopener noreferrer">
                                                        {r.appName || r.appId}
                                                    </a>
                                                </td>
                                                <td data-label="Selected"
                                                    className={r.selectedBucket === r.actualBucket ? 'is-correct' : undefined}>{r.selectedBucket}</td>
                                                <td data-label="Actual"
                                                    className={r.selectedBucket === r.actualBucket ? 'is-correct' : undefined}>{r.actualBucket}</td>
                                                <td className="num" data-label="Points">{r.points}</td>
                                            </tr>
                                        ))}
                                        </tbody>
                                    </table>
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
    awards: ProfileAward[];
};

function groupAwardsBySeason(awards: ProfileAward[]): AwardSeason[] {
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
    const {data} = await fetchBackendJson<ProfileResponse>(
        `/api/profile/${encodeURIComponent(steamId)}`,
        {revalidate: 300},
    );
    if (data?.personaName?.trim()) name = data.personaName;
    const title = `${name} — Profile`;
    const description = `Achievements, daily performance, and season awards for ${name} in Steam5 Review Guesser.`;
    const path = `/profile/${encodeURIComponent(steamId)}`;
    const ogImage = `/og?variant=profile&steamId=${encodeURIComponent(steamId)}`;
    return pageMetadata({
        title,
        description,
        path,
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
        images: [ogImage],
    });
}


