import type {Metadata} from "next";
import type {ReactNode} from "react";
import Image from "next/image";
import Link from "next/link";
import {notFound} from "next/navigation";
import {formatDate} from "@/lib/format";
import {groupAwardsByCategory} from "@/lib/seasons";
import SeasonAwardPlacement from "@/components/SeasonAwardPlacement";
import JsonLd from "@/components/JsonLd";
import type {SeasonDetailResponse, DailyHighlight, RoundHighlight} from "@/types/seasons";
import {buildBreadcrumbJsonLd, pageMetadata} from "@/lib/seo";
import "@/styles/components/season-detail.css";
import "@/styles/components/seasons.css";
import {Routes} from "../../../routes";
import {fetchBackendJson} from "@/lib/backend";

type PageParams = {
    params: {
        seasonNumber: string;
    };
};

type PageProps = PageParams;

const numberFormatter = new Intl.NumberFormat();
const decimalFormatter = new Intl.NumberFormat(undefined, {maximumFractionDigits: 2});
const percentFormatter = new Intl.NumberFormat(undefined, {style: "percent", maximumFractionDigits: 1});

export async function fetchSeasonDetail(seasonNumber: string): Promise<SeasonDetailResponse | null> {
    const {data, status} = await fetchBackendJson<SeasonDetailResponse>(
        `/api/seasons/${encodeURIComponent(seasonNumber)}`,
        {revalidate: 600, tags: [`season-detail-${seasonNumber}`], throwOnFailure: true},
    );
    // null is reserved for a missing season; an outage must render the error boundary.
    if (status === 404) return null;
    if (!data) throw new Error(`Failed to load season ${seasonNumber} (${status})`);
    return data;
}

type MetadataParams = {
    params: PageParams["params"];
};

export async function generateMetadata({params}: MetadataParams): Promise<Metadata> {
    const {seasonNumber} = await params;
    const data = await fetchSeasonDetail(seasonNumber);
    const seasonLabel = data?.season?.seasonNumber ?? seasonNumber;
    const title = `Season #${seasonLabel} recap — Steam Review Guesser`;
    const description = data
        ? `Full recap, stats, and award winners from Steam Review Guesser Season #${data.season.seasonNumber}.`
        : `Detailed stats for Steam Review Guesser Season #${seasonLabel}.`;
    const canonical = Routes.seasonDetail(seasonLabel);

    return pageMetadata({
        title,
        description,
        path: canonical,
        keywords: [
            "recap",
            "statistics",
            "winners",
            "awards",
            "season history",
            "Steam Review Guesser",
            `Season ${seasonLabel}`
        ],
    });
}

export const revalidate = 600;

export default async function SeasonDetailPage({params}: {params: PageParams["params"]}) {
    const {seasonNumber} = await params;
    const data = await fetchSeasonDetail(seasonNumber);
    if (!data) {
        notFound();
    }
    const {season, summary, topPlayers, highlights} = data;
    const progressPct = summary.durationDays > 0
        ? Math.round((summary.completedDays / summary.durationDays) * 100)
        : 0;
    const statusLabel = season.status === "FINALIZED"
        ? "Finalized"
        : season.status === "ACTIVE"
            ? "Active"
            : "Planned";
    const statsUpdated = summary.dataThrough ? formatDate(summary.dataThrough) : null;
    const breadcrumbJsonLd = buildBreadcrumbJsonLd([
        {name: "Home", url: Routes.home},
        {name: "Seasons", url: Routes.seasons},
        {name: `Season #${season.seasonNumber}`, url: Routes.seasonDetail(season.seasonNumber)},
    ]);

    return (
        <section className="container season-detail">
            <JsonLd data={breadcrumbJsonLd} />

            <header className="season-detail__hero">
                <div className="season-detail__pill">Season #{season.seasonNumber}</div>
                <h1>Season #{season.seasonNumber} recap</h1>
                <p className="season-detail__subline">
                    {formatDate(season.startDate)} — {formatDate(season.endDate)} · <span>{statusLabel}</span>
                </p>
                <div className="season-detail__progress">
                    <div className="season-detail__progress-label">
                        {summary.completedDays} / {summary.durationDays} days recorded
                    </div>
                    <progress
                        className="season-detail__progress-bar"
                        value={Math.min(Math.max(progressPct, 0), 100)}
                        max={100}
                        aria-label="Season progress"
                    />
                </div>
                {season.status !== "FINALIZED" && (
                    <p className="season-detail__muted">
                        Awards finalize once the season closes. Live stats update every few minutes.
                    </p>
                )}
            </header>

            <section className="season-detail__section">
                <SectionHeader
                    eyebrow="Season snapshot"
                    title="Performance overview"
                    aside={statsUpdated && <p className="season-detail__muted">Updated through {statsUpdated}</p>}
                />
                {summary.totalPlayers === 0 ? (
                    <p className="season-detail__muted">No rounds have been recorded for this season yet.</p>
                ) : (
                    <div className="season-detail__stats-grid">
                        <StatsCard
                            label="Players"
                            value={numberFormatter.format(summary.totalPlayers)}
                            subline={`${summary.averageActiveDays.toFixed(1)} active days on avg`}
                        />
                        <StatsCard
                            label="Rounds played"
                            value={numberFormatter.format(summary.totalRounds)}
                            subline={`${numberFormatter.format(summary.totalPoints)} total points`}
                        />
                        <StatsCard
                            label="Points / round"
                            value={decimalFormatter.format(summary.averagePointsPerRound)}
                            subline={`${decimalFormatter.format(summary.averagePointsPerPlayer)} per player`}
                        />
                        <StatsCard
                            label="Hit rate"
                            value={percentFormatter.format(summary.hitRate)}
                            subline={`${numberFormatter.format(summary.totalHits)} correct buckets`}
                        />
                        <StatsCard
                            label="Longest streak"
                            value={`${summary.longestStreak || 0} ${summary.longestStreak === 1 ? "day" : "days"}`}
                            subline="Best uninterrupted run"
                        />
                        <StatsCard
                            label="Season progress"
                            value={`${Math.min(Math.max(progressPct, 0), 100)}%`}
                            subline={`${summary.completedDays} of ${summary.durationDays} days`}
                        />
                    </div>
                )}
            </section>

            {summary.totalPlayers > 0 && (
                <section className="season-detail__section">
                    <SectionHeader
                        eyebrow="Daily highlights"
                        title="Standout challenge days"
                        aside={<p className="season-detail__muted">Links jump to the archive for each day.</p>}
                    />
                    <div className="season-detail__highlights">
                        <HighlightCard highlight={highlights?.highestAvg} title="Highest average score" description="Players crushed the picks this day."/>
                        <HighlightCard highlight={highlights?.lowestAvg} title="Toughest challenge" description="Lowest average score across the season."/>
                        <HighlightCard highlight={highlights?.busiest} title="Most active day" description="Highest number of unique players."/>
                        <HighlightCard highlight={highlights?.easiestRound} title="Easiest round" description="Highest average points in a single round."/>
                        <HighlightCard highlight={highlights?.hardestRound} title="Hardest round" description="Lowest average points in a single round."/>
                    </div>
                </section>
            )}

            <section className="season-detail__section">
                <SectionHeader
                    eyebrow="Top performers"
                    title="Season leaderboard"
                    aside={<p className="season-detail__muted">Top 15 players ranked by total points.</p>}
                />
                {topPlayers.length === 0 ? (
                    <p className="season-detail__muted">No player stats yet.</p>
                ) : (
                    <div className="season-detail__table-wrap">
                        <table className="season-detail__table">
                            <thead>
                            <tr>
                                <th scope="col" className="num">#</th>
                                <th scope="col">Player</th>
                                <th scope="col" className="num">Points</th>
                                <th scope="col" className="num">Rounds</th>
                                <th scope="col" className="num">Hits</th>
                                <th scope="col" className="num">Flops</th>
                                <th scope="col" className="num">Avg / round</th>
                                <th scope="col" className="num">Avg / day</th>
                                <th scope="col" className="num">Streak</th>
                            </tr>
                            </thead>
                            <tbody>
                            {topPlayers.map(player => (
                                <tr key={player.steamId}>
                                    <td className="num">{player.rank}</td>
                                    <td>
                                        <div className="season-detail__player">
                                            {player.avatar && (
                                                <div className="season-detail__player-avatar" aria-hidden="true">
                                                    <Image
                                                        src={player.avatar}
                                                        alt=""
                                                        width={32}
                                                        height={32}
                                                        placeholder={player.avatarBlurHash ? "blur" : "empty"}
                                                        blurDataURL={player.avatarBlurHash || undefined}
                                                    />
                                                </div>
                                            )}
                                            <Link href={`/profile/${encodeURIComponent(player.steamId)}`}
                                                  className="season-detail__player-link">
                                                {player.personaName}
                                            </Link>
                                        </div>
                                    </td>
                                    <td className="num">{numberFormatter.format(player.totalPoints)}</td>
                                    <td className="num">{numberFormatter.format(player.rounds)}</td>
                                    <td className="num">{numberFormatter.format(player.hits)}</td>
                                    <td className="num">{numberFormatter.format(player.flops)}</td>
                                    <td className="num">{decimalFormatter.format(player.avgPointsPerRound)}</td>
                                    <td className="num">{decimalFormatter.format(player.avgPointsPerDay)}</td>
                                    <td className="num">{player.longestStreak}</td>
                                </tr>
                            ))}
                            </tbody>
                        </table>
                    </div>
                )}
            </section>

            <section className="season-detail__section">
                <SectionHeader
                    eyebrow="Season awards"
                    title="Category winners"
                    aside={<p className="season-detail__muted">Top placements per award category.</p>}
                />
                {season.awards.length === 0 ? (
                    <p className="season-detail__muted">Awards will appear once the season is finalized.</p>
                ) : (
                    <div className="season-detail__awards-grid">
                        {groupAwardsByCategory(season.awards).map(group => (
                            <section className="season-card" key={group.category}>
                                <header className="season-card__header">
                                    <div>
                                        <p className="season-card__eyebrow">{group.label}</p>
                                        <h3>{group.label}</h3>
                                    </div>
                                </header>
                                <div className="season-card__awards">
                                    <section className="season-card__category">
                                        <ol className="season-card__placements">
                                            {group.awards.map(award => (
                                                <SeasonAwardPlacement
                                                    key={`${group.category}-${award.steamId}-${award.placementLevel}`}
                                                    award={award}
                                                />
                                            ))}
                                        </ol>
                                    </section>
                                </div>
                            </section>
                        ))}
                    </div>
                )}
            </section>
        </section>
    );
}

function SectionHeader({eyebrow, title, aside}: {eyebrow: string; title: string; aside?: ReactNode}) {
    return (
        <header className="season-detail__section-header">
            <div>
                <p className="season-detail__eyebrow">{eyebrow}</p>
                <h2>{title}</h2>
            </div>
            {aside}
        </header>
    );
}

function StatsCard({label, value, subline}: {label: string; value: string; subline?: string}) {
    return (
        <article className="season-detail__stat-card">
            <p className="season-detail__stat-label">{label}</p>
            <p className="season-detail__stat-value">{value}</p>
            {subline && <p className="season-detail__stat-subline">{subline}</p>}
        </article>
    );
}

function HighlightCard({highlight, title, description}: {
    highlight: DailyHighlight | RoundHighlight | null | undefined;
    title: string;
    description: string;
}) {
    if (!highlight) {
        return (
            <article className="season-detail__highlight-card">
                <p className="season-detail__muted">{title}</p>
                <p className="season-detail__stat-value">—</p>
                <p className="season-detail__muted">{description}</p>
            </article>
        );
    }
    const round = "roundIndex" in highlight ? highlight : null;
    const archiveLink = round
        ? `${Routes.archive}/${highlight.date}#round-${round.roundIndex}`
        : `${Routes.archive}/${highlight.date}`;
    const heading = round ? (round.appName || `App ${round.appId}`) : formatDate(highlight.date);
    return (
        <article className="season-detail__highlight-card">
            <p className="season-detail__eyebrow">{title}</p>
            <h3>{heading}</h3>
            <p className="season-detail__muted">{description}</p>
            {round && (
                <p className="season-detail__muted">{formatDate(highlight.date)} · Round {round.roundIndex}</p>
            )}
            <dl className="season-detail__highlight-metrics">
                <div>
                    <dt>{round ? "Avg points" : "Avg score"}</dt>
                    <dd>{decimalFormatter.format(highlight.avgScore)}</dd>
                </div>
                <div>
                    <dt>Players</dt>
                    <dd>{numberFormatter.format(highlight.playerCount)}</dd>
                </div>
            </dl>
            <Link href={archiveLink} className="season-detail__highlight-link">
                View archive →
            </Link>
        </article>
    );
}

