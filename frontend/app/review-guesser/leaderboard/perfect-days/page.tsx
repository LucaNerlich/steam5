import LeaderboardPage, {leaderboardMetadata} from "@/components/LeaderboardPage";
import {Routes} from "../../../routes";

export const revalidate = 3600;

export const metadata = leaderboardMetadata(Routes.leaderboardPerfectDays);

export default function Page() {
    return <LeaderboardPage href={Routes.leaderboardPerfectDays} revalidate={revalidate}/>;
}
