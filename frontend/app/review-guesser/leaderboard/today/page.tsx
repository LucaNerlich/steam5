import LeaderboardPage, {leaderboardMetadata} from "@/components/LeaderboardPage";
import {Routes} from "../../../routes";

// Matches the 60-second Caffeine TTL on the backend's leaderboard-live cache
export const revalidate = 60;

export const metadata = leaderboardMetadata(Routes.leaderboardToday);

export default function Page() {
    return <LeaderboardPage href={Routes.leaderboardToday} revalidate={revalidate}/>;
}
