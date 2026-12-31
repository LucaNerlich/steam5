import type {Metadata} from "next";
import LeaderboardTable from "@/components/LeaderboardTable";
import PerfectDaysTable from "@/components/PerfectDaysTable";
import HardestGamesTable from "@/components/HardestGamesTable";
import JsonLd from "@/components/JsonLd";
import {buildBreadcrumbJsonLd, pageMetadata} from "@/lib/seo";
import {fetchLeaderboardPageData} from "@/lib/leaderboard";
import {fetchPerfectDays} from "@/lib/perfectDays";
import {fetchHardestGames} from "@/lib/hardestGames";
import {getLeaderboardRoute} from "@/lib/leaderboardRoutes";
import {Routes} from "../../app/routes";

export function leaderboardMetadata(href: string): Metadata {
    const route = getLeaderboardRoute(href);
    return pageMetadata({
        title: `Leaderboard — ${route.label}`,
        description: route.description,
        path: route.href,
        keywords: route.keywords,
        socialDescription: route.socialDescription,
    });
}

export default async function LeaderboardPage({href, revalidate}: {href: string; revalidate: number}) {
    const route = getLeaderboardRoute(href);
    const breadcrumbJsonLd = buildBreadcrumbJsonLd([
        {name: "Home", url: Routes.home},
        {name: "Leaderboard", url: Routes.leaderboard},
        {name: route.crumbLabel ?? route.label, url: route.href},
    ]);
    let table;

    if (route.kind === "leaderboard") {
        const [leaderboardData, achievementsData] = await fetchLeaderboardPageData(
            route.endpoint, route.timeframe, revalidate
        );
        table = (
            <LeaderboardTable
                mode={route.mode}
                refreshMs={route.refreshMs}
                initialData={leaderboardData}
                initialAchievements={achievementsData}
            />
        );
    } else if (route.kind === "perfect-days") {
        const result = await fetchPerfectDays();
        table = <PerfectDaysTable initialData={result?.data ?? null} />;
    } else {
        const games = await fetchHardestGames();
        table = <HardestGamesTable initialData={games} />;
    }

    return (
        <>
            <JsonLd data={breadcrumbJsonLd} />
            {table}
        </>
    );
}
