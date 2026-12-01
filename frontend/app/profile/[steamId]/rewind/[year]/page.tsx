import Image from "next/image";
import Link from "next/link";
import {notFound} from "next/navigation";
import type {Metadata} from "next";
import "@/styles/components/profile.css";
import "@/styles/components/yearRewind.css";
import YearRewindShareButton from "@/components/YearRewindShareButton";
import {formatDate, ordinal, placementTier} from "@/lib/format";
import {formatAwardMetric} from "@/lib/seasons";
import {BACKEND_ORIGIN as backend, BACKEND_TIMEOUT_MS} from "@/lib/backend";
import {Routes} from "../../../../routes";
import {INSIGHT_EMOJI, type InsightType} from "@/lib/insights";
import {archiveHref} from "@/lib/format";
import {
    biasCopy,
    dayListCount,
    formatRewindWindow,
    rewindComments,
    type YearRewindListResponse,
    type YearRewindResponse,
} from "@/lib/yearRewind";

// Snapshots are job-written and rematerialized infrequently; never serve a stale
// Next data-cache copy after DELETE + rematerialize (or local payload schema bumps).
export const dynamic = "force-dynamic";

type PageParams = { steamId: string; year: string };

async function fetchRewind(steamId: string, year: number): Promise<YearRewindResponse | null> {
    const res = await fetch(
        `${backend}/api/profile/${encodeURIComponent(steamId)}/rewind/${year}`,
        {signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS), cache: "no-store"},
    );
    if (res.status === 404) return null;
    if (!res.ok) throw new Error(`Failed to load year rewind: ${res.status}`);
    return await res.json() as YearRewindResponse;
}

async function fetchRewindList(steamId: string): Promise<YearRewindListResponse | null> {
    const res = await fetch(
        `${backend}/api/profile/${encodeURIComponent(steamId)}/rewind`,
        {signal: AbortSignal.timeout(BACKEND_TIMEOUT_MS), cache: "no-store"},
    );
    if (res.status === 404) return null;
    if (!res.ok) return null;
    return await res.json() as YearRewindListResponse;
}

export default async function YearRewindPage({params}: { params: Promise<PageParams> }) {
    const {steamId, year: yearRaw} = await params;
    const year = Number.parseInt(yearRaw, 10);
    if (!Number.isFinite(year) || String(year) !== yearRaw) notFound();

    const [data, list] = await Promise.all([
        fetchRewind(steamId, year),
        fetchRewindList(steamId),
    ]);
    if (!data) notFound();

    const name = data.personaName?.trim() || data.steamId;
    const sharePath = data.share?.path || Routes.profileRewind(steamId, year);
    const years = list?.years ?? [];
    const comments = rewindComments(data.moments?.community);

    return (
        <section className="container">
            <article className="year-rewind" aria-labelledby="year-rewind-title">
                {/* div, not <header>: global header.css targets all header elements */}
                <div className="year-rewind__hero">
                    <p className="year-rewind__kicker">{data.productName}</p>
                    <h1 id="year-rewind-title" className="year-rewind__title">{name}&apos;s {year}</h1>
                    <p className="year-rewind__subtitle">
                        {data.available && data.range
                            ? `Window ${formatRewindWindow(data.range)} (UTC, half-open).`
                            : "This year summary is not available yet."}
                        {data.range?.partial ? " Coverage starts from their first play in the window." : ""}
                    </p>
                    <div className="year-rewind__meta">
                        {data.avatar && (
                            <Image
                                className="year-rewind__avatar"
                                src={data.avatar}
                                alt=""
                                width={56}
                                height={56}
                                placeholder={data.avatarBlurdata ? "blur" : "empty"}
                                blurDataURL={data.avatarBlurdata || undefined}
                            />
                        )}
                        {years.length > 0 && (
                            <nav className="year-rewind__years" aria-label="Year switcher">
                                {years.map(y => (
                                    <Link
                                        key={y.year}
                                        href={Routes.profileRewind(steamId, y.year)}
                                        className={`year-rewind__year-link${y.year === year ? " is-active" : ""}${y.eligible ? "" : " is-locked"}`}
                                        aria-current={y.year === year ? "page" : undefined}
                                    >
                                        {y.year}
                                    </Link>
                                ))}
                            </nav>
                        )}
                    </div>
                    {data.available && data.eligibility.eligible && (
                        <div className="year-rewind__hero-actions">
                            <YearRewindShareButton path={sharePath} className="year-rewind__share--inline" />
                        </div>
                    )}
                </div>

                {!data.available ? (
                    <div className="year-rewind__empty">
                        <h2>Not unlocked yet</h2>
                        <p className="muted">
                            {data.reason === "year_not_frozen"
                                ? "This year freezes on Dec 1 (UTC). Check back after the window closes."
                                : "This year is outside the supported range."}
                        </p>
                        <div className="year-rewind__actions">
                            <Link className="btn" href={Routes.profile(steamId)}>Back to profile</Link>
                        </div>
                    </div>
                ) : !data.eligibility.eligible ? (
                    <div className="year-rewind__empty">
                        <h2>{data.reason === "not_ready" ? "Not ready yet" : "Keep guessing"}</h2>
                        <p className="muted">
                            {data.reason === "not_ready"
                                ? "This year summary is prepared once by a background job after the window freezes. Check back soon — opening the page never computes a rewind."
                                : `Unlock requires ${data.eligibility.minRounds} rounds in this window. Progress: ${data.eligibility.rounds} / ${data.eligibility.minRounds}.`}
                        </p>
                        <div className="year-rewind__actions">
                            <Link className="btn-cta" href={Routes.reviewGuesser1}>Play today</Link>
                            <Link className="btn" href={Routes.profile(steamId)}>Back to profile</Link>
                        </div>
                    </div>
                ) : data.stats && data.moments ? (
                    <>
                        <section className="year-rewind__slide" aria-labelledby="yr-volume">
                            <h2 id="yr-volume">The year in volume</h2>
                            <p>Rounds played, points banked, and days showing up.</p>
                            <dl className="year-rewind__stat-grid">
                                <div><dt>Points</dt><dd>{data.stats.totalPoints}</dd></div>
                                <div><dt>Rounds</dt><dd>{data.stats.rounds}</dd></div>
                                <div><dt>Active days</dt><dd>{data.stats.activeDays}</dd></div>
                                <div><dt>Avg / round</dt><dd>{data.stats.avgPoints.toFixed(2)}</dd></div>
                            </dl>
                        </section>

                        <section className="year-rewind__slide" aria-labelledby="yr-accuracy">
                            <h2 id="yr-accuracy">{biasCopy(data.moments.bias).title}</h2>
                            <p>{biasCopy(data.moments.bias).detail}</p>
                            <dl className="year-rewind__stat-grid">
                                <div><dt>Hit rate</dt><dd>{(data.moments.hitRate * 100).toFixed(1)}%</dd></div>
                                <div><dt>Hits</dt><dd>{data.stats.hits}</dd></div>
                                <div><dt>Too high</dt><dd>{data.stats.tooHigh}</dd></div>
                                <div><dt>Too low</dt><dd>{data.stats.tooLow}</dd></div>
                            </dl>
                        </section>

                        <section className="year-rewind__slide" aria-labelledby="yr-streak">
                            <h2 id="yr-streak">Longest streak</h2>
                            <p className="year-rewind__stat">{data.stats.longestStreak}</p>
                            <p>{data.stats.longestStreak === 1 ? "day in a row" : "days in a row"} inside this window.</p>
                        </section>

                        <section className="year-rewind__slide" aria-labelledby="yr-perfect">
                            <h2 id="yr-perfect">Perfect days</h2>
                            <p>
                                Days where every generated round was an exact hit
                                {` · ${dayListCount(data.stats.perfectDayList)}`}.
                            </p>
                            {dayListCount(data.stats.perfectDayList) === 0 ? (
                                <p>No perfect days in this window.</p>
                            ) : (
                                <div className="year-rewind__table-wrap">
                                    <table className="year-rewind__table">
                                        <thead>
                                        <tr>
                                            <th scope="col">Date</th>
                                            <th scope="col" className="num">Points</th>
                                        </tr>
                                        </thead>
                                        <tbody>
                                        {data.stats.perfectDayList!.map(day => {
                                            const href = archiveHref(day.date);
                                            return (
                                                <tr key={day.date}>
                                                    <td>
                                                        {href ? (
                                                            <Link href={href} prefetch={false}>{formatDate(day.date)}</Link>
                                                        ) : formatDate(day.date)}
                                                    </td>
                                                    <td className="num">{day.points}</td>
                                                </tr>
                                            );
                                        })}
                                        </tbody>
                                    </table>
                                </div>
                            )}
                        </section>

                        <section className="year-rewind__slide" aria-labelledby="yr-flops">
                            <h2 id="yr-flops">Flop days</h2>
                            <p>
                                Days with {data.stats.flopDayMaxPoints ?? 6} points or fewer
                                {` · ${dayListCount(data.stats.flopDayList)}`}.
                            </p>
                            {dayListCount(data.stats.flopDayList) === 0 ? (
                                <p>No flop days in this window.</p>
                            ) : (
                                <div className="year-rewind__table-wrap">
                                    <table className="year-rewind__table">
                                        <thead>
                                        <tr>
                                            <th scope="col">Date</th>
                                            <th scope="col" className="num">Points</th>
                                        </tr>
                                        </thead>
                                        <tbody>
                                        {data.stats.flopDayList!.map(day => {
                                            const href = archiveHref(day.date);
                                            return (
                                                <tr key={day.date}>
                                                    <td>
                                                        {href ? (
                                                            <Link href={href} prefetch={false}>{formatDate(day.date)}</Link>
                                                        ) : formatDate(day.date)}
                                                    </td>
                                                    <td className="num">{day.points}</td>
                                                </tr>
                                            );
                                        })}
                                        </tbody>
                                    </table>
                                </div>
                            )}
                        </section>

                        <section className="year-rewind__slide" aria-labelledby="yr-signature">
                            <h2 id="yr-signature">Signature game</h2>
                            {data.moments.signatureApp ? (
                                <>
                                    <p className="year-rewind__stat">{data.moments.signatureApp.name}</p>
                                    <p>
                                        Guessed {data.moments.signatureApp.rounds} times
                                        · avg {data.moments.signatureApp.avgPoints.toFixed(2)} pts
                                    </p>
                                </>
                            ) : (
                                <p>No signature game yet.</p>
                            )}
                        </section>

                        <section className="year-rewind__slide" aria-labelledby="yr-awards">
                            <h2 id="yr-awards">Season highlights</h2>
                            {(data.awards?.length ?? 0) === 0 ? (
                                <p>No season awards overlapped this window.</p>
                            ) : (
                                <ul className="year-rewind__list">
                                    {data.awards!.map(award => (
                                        <li key={`${award.seasonNumber}-${award.category}-${award.placementLevel}`}>
                                            <strong className={`profile__award-badge profile__award-badge--${placementTier(award.placementLevel)}`}>
                                                {ordinal(award.placementLevel)}
                                            </strong>
                                            {" "}Season #{award.seasonNumber}: {award.categoryLabel}
                                            {" · "}{formatAwardMetric(award)}
                                        </li>
                                    ))}
                                </ul>
                            )}
                        </section>

                        <section className="year-rewind__slide" aria-labelledby="yr-spotlights">
                            <h2 id="yr-spotlights">Spotlight reel</h2>
                            {(data.spotlights?.length ?? 0) === 0 ? (
                                <p>No player spotlights in this window.</p>
                            ) : (
                                <ul className="year-rewind__list">
                                    {data.spotlights!.map(s => (
                                        <li key={s.gameDate}>
                                            <span aria-hidden="true">
                                                {INSIGHT_EMOJI[s.insightType as InsightType] ?? "⭐"}
                                            </span>{" "}
                                            <strong>{s.headline}</strong>
                                            {" · "}{formatDate(s.gameDate)}
                                            <div className="muted">{s.detail}</div>
                                        </li>
                                    ))}
                                </ul>
                            )}
                        </section>

                        <section className="year-rewind__slide" aria-labelledby="yr-community">
                            <h2 id="yr-community">Your comments</h2>
                            <p>
                                Day comments in this window
                                {` · ${comments.length}`}.
                            </p>
                            {comments.length === 0 ? (
                                <p>No comments in this window.</p>
                            ) : (
                                <ul className="year-rewind__list">
                                    {comments.map(c => {
                                        const href = c.gameDate ? archiveHref(c.gameDate) : null;
                                        return (
                                            <li key={c.commentId}>
                                                {c.gameDate ? (
                                                    href ? (
                                                        <Link href={href} prefetch={false}>
                                                            {formatDate(c.gameDate)}
                                                        </Link>
                                                    ) : formatDate(c.gameDate)
                                                ) : (
                                                    <strong>Comment</strong>
                                                )}
                                                {(c.reactionCount ?? 0) > 0 ? (
                                                    <span className="muted">{` · ${c.reactionCount} reactions`}</span>
                                                ) : null}
                                                <div className="muted">
                                                    {href ? (
                                                        <Link href={href} prefetch={false}>{c.body}</Link>
                                                    ) : c.body}
                                                </div>
                                            </li>
                                        );
                                    })}
                                </ul>
                            )}
                        </section>
                    </>
                ) : null}
            </article>
        </section>
    );
}

export async function generateMetadata({params}: { params: Promise<PageParams> }): Promise<Metadata> {
    const {steamId, year: yearRaw} = await params;
    const year = Number.parseInt(yearRaw, 10);
    let name = steamId;
    try {
        const data = Number.isFinite(year) ? await fetchRewind(steamId, year) : null;
        if (data?.personaName?.trim()) name = data.personaName.trim();
    } catch {
        // ignore
    }
    const title = `${name}'s ${yearRaw} · Your Year in Steam5`;
    const description = `A year summary of Review Guesser play for ${name} on Steam5.`;
    const path = Routes.profileRewind(steamId, yearRaw);
    const ogImage = `/og?variant=profile&steamId=${encodeURIComponent(steamId)}`;
    return {
        title,
        description,
        alternates: {canonical: path},
        openGraph: {title, description, url: path, images: [ogImage]},
        twitter: {card: "summary_large_image", title, description, images: [ogImage]},
    };
}
