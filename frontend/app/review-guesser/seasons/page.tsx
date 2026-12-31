import Link from "next/link";
import {formatDate} from "@/lib/format";
import {groupAwardsByCategory} from "@/lib/seasons";
import SeasonAwardPlacement from "@/components/SeasonAwardPlacement";
import type {SeasonView} from "@/types/seasons";
import "@/styles/components/seasons.css";
import {Routes} from "../../routes";
import {fetchBackendJson} from "@/lib/backend";
import {pageMetadata} from "@/lib/seo";

type CurrentSeasonResponse = {
    season: SeasonView;
    today: string;
    daysRemaining: number;
    nextSeasonStart: string;
};

async function loadCurrentSeason(): Promise<CurrentSeasonResponse | null> {
    const {data} = await fetchBackendJson<CurrentSeasonResponse>(
        "/api/seasons/current",
        {revalidate: 300, tags: ["seasons-current"]},
    );
    return data;
}

// null means "could not load", [] means "no finished seasons yet": the page must not tell
// visitors the archive is empty during a partial backend failure.
export async function loadSeasons(): Promise<SeasonView[] | null> {
    const {data} = await fetchBackendJson<SeasonView[]>(
        "/api/seasons?limit=8",
        {revalidate: 600, tags: ["seasons-list"]},
    );
    return data;
}

export default async function SeasonsPage() {
    const [currentData, seasons] = await Promise.all([
        loadCurrentSeason(),
        loadSeasons()
    ]);

    if (!currentData) {
        return (
            <section className="container seasons">
                <header className="seasons__hero">
                    <h1>Seasons</h1>
                    <p className="seasons__intro">
                        Seasons are temporarily unavailable. Please try again soon.
                    </p>
                </header>
            </section>
        );
    }

    const previousSeasons = seasons === null ? null : seasons.filter(season =>
        season.status === "FINALIZED" && season.id !== currentData.season.id
    );

    return (
        <section className="container seasons">
            <header className="seasons__hero">
                <Link href={`/review-guesser/seasons/${currentData.season.seasonNumber}`} className="seasons__pill">Season #{currentData.season.seasonNumber}</Link>
                <h1>Seasons</h1>
                <dl className="seasons__meta">
                    <div>
                        <dt>Runs</dt>
                        <dd>{formatDate(currentData.season.startDate)} — {formatDate(currentData.season.endDate)}</dd>
                    </div>
                    <div>
                        <dt>Days remaining</dt>
                        <dd>{currentData.daysRemaining}</dd>
                    </div>
                    <div>
                        <dt>Next awards</dt>
                        <dd>{formatDate(currentData.nextSeasonStart)}</dd>
                    </div>
                </dl>
                <p className="seasons__intro">
                    Seasons reset the playing field every few weeks so new challengers can climb to the top.
                    Awards are handed out the day after a season ends, then the next race begins.
                </p>
            </header>

            <section className="seasons__section" aria-labelledby="past-seasons-title">
                <div className="seasons__section-header">
                    <div>
                        <p className="seasons__eyebrow">Past seasons</p>
                        <h2 id="past-seasons-title">Award winners</h2>
                    </div>
                    <p className="seasons__muted">Top placements for each category per season.</p>
                </div>
                {previousSeasons === null ? (
                    <p className="seasons__muted">Couldn&apos;t load past seasons. Please try again shortly.</p>
                ) : previousSeasons.length === 0 ? (
                    <p className="seasons__muted">No completed seasons yet. Check back once the first season wraps up.</p>
                ) : (
                    <div className="seasons__list">
                        {previousSeasons.map(season => (
                            <article className="season-card" key={season.id}>
                                <header className="season-card__header">
                                    <div>
                                        <Link href={Routes.seasonDetail(season.seasonNumber)} className="season-card__eyebrow">Season #{season.seasonNumber}</Link>
                                        <h3>
                                            <Link href={Routes.seasonDetail(season.seasonNumber)}
                                                  className="season-card__title-link"
                                                  aria-label={`Open recap for season #${season.seasonNumber}`}>
                                                {formatDate(season.startDate)} – {formatDate(season.endDate)}
                                            </Link>
                                        </h3>
                                    </div>
                                </header>
                                <div className="season-card__awards">
                                    {groupAwardsByCategory(season.awards).map(group => (
                                        <section className="season-card__category" key={group.category}>
                                            <h4>{group.label}</h4>
                                            <ol className="season-card__placements">
                                                {group.awards.map(award => (
                                                    <SeasonAwardPlacement
                                                        key={`${group.category}-${award.steamId}-${award.placementLevel}`}
                                                        award={award}
                                                    />
                                                ))}
                                            </ol>
                                        </section>
                                    ))}
                                </div>
                                <div className="season-card__footer">
                                    <Link href={Routes.seasonDetail(season.seasonNumber)}
                                          className="season-card__link"
                                          aria-label={`View detailed recap for season #${season.seasonNumber}`}>
                                        View season recap →
                                    </Link>
                                </div>
                            </article>
                        ))}
                    </div>
                )}
            </section>
        </section>
    );
}

export const metadata = pageMetadata({
    title: "Seasons — Steam Review Guesser",
    description: "Track the current season schedule and browse past Steam Review Guesser award winners.",
    path: Routes.seasons,
    keywords: [
        "seasons",
        "awards",
        "winners",
        "Steam games",
        "competition",
        "schedule"
    ],
    socialTitle: "Steam Review Guesser Seasons",
    socialDescription: "Track the current season schedule and browse past award winners.",
});

export const revalidate = 300;
