import LeaderboardPage, {leaderboardMetadata} from "@/components/LeaderboardPage";
import {Routes} from "../../../routes";

// Matches the 10-minute Caffeine TTL on the backend's leaderboard-static cache
export const revalidate = 600;

export const metadata = leaderboardMetadata(Routes.leaderboardSeason);

export default function Page() {
    return <LeaderboardPage href={Routes.leaderboardSeason} revalidate={revalidate}/>;
}
