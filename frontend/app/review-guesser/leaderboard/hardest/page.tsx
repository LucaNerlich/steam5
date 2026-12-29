import LeaderboardPage, {leaderboardMetadata} from "@/components/LeaderboardPage";
import {Routes} from "../../../routes";

export const revalidate = 3600;

export const metadata = leaderboardMetadata(Routes.leaderboardHardest);

export default function Page() {
    return <LeaderboardPage href={Routes.leaderboardHardest} revalidate={revalidate}/>;
}
