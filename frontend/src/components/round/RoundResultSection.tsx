"use client";

import OtherPlayersNow from "@/components/OtherPlayersNow";
import RoundResultDialog from "@/components/RoundResultDialog";
import RoundResultActions from "@/components/RoundResultActions";
import ShareControls from "@/components/ShareControls";
import RoundSummary from "@/components/RoundSummary";
import {startSteamLogin} from "@/lib/steamLogin";
import type {CommentGameRef} from "@/lib/comments";
import type {GuessResponse} from "@/types/review-game";
import type {RoundResult} from "@/lib/storage";

type RoundResultSectionProps = {
    appId: number;
    buckets: string[];
    selectedLabel: string | null;
    result: GuessResponse;
    prevHref: string | null;
    /** Next round link; null after the last round. */
    nextHref: string | null;
    /** Random-archive link; null before the last round. */
    randomArchiveHref: string | null;
    canShowShare: boolean;
    gameDate: string;
    totalRounds: number;
    games?: CommentGameRef[];
    /** Pick-validated per-round results for today's games. */
    shareResults: Record<number, RoundResult>;
    signedIn: boolean | null;
    /** True when the session was lost mid-round (result did not count). */
    signedOutDuringPlay: boolean;
};

/**
 * The round-result view: result dialog with navigation actions, share/summary
 * controls, and the sign-in nudges shown when a result was not saved.
 */
export default function RoundResultSection({
                                               appId,
                                               buckets,
                                               selectedLabel,
                                               result,
                                               prevHref,
                                               nextHref,
                                               randomArchiveHref,
                                               canShowShare,
                                               gameDate,
                                               totalRounds,
                                               games,
                                               shareResults,
                                               signedIn,
                                               signedOutDuringPlay
                                           }: RoundResultSectionProps) {
    return (
        <RoundResultDialog
            buckets={buckets}
            selectedLabel={selectedLabel}
            result={result}
            headerRight={<OtherPlayersNow/>}
        >
            <RoundResultActions
                appId={appId}
                prevHref={prevHref}
                nextHref={nextHref}
                randomArchiveHref={randomArchiveHref}
            >
                {canShowShare && (
                    <>
                        <ShareControls
                            buckets={buckets}
                            gameDate={gameDate}
                            totalRounds={totalRounds}
                            games={games}
                            results={shareResults}
                        />
                        <RoundSummary
                            buckets={buckets}
                            totalRounds={totalRounds}
                            results={shareResults}
                        />
                        {(signedOutDuringPlay || signedIn === false) && (
                            <p className="text-muted review-round__signin-nudge">
                                {signedOutDuringPlay && "You've been signed out, so this result wasn't saved. "}
                                <button type="button" className="btn-link" onClick={() => {
                                    startSteamLogin();
                                }}>Sign in with Steam</button>
                                &nbsp;to save your results, track streaks, and appear on the leaderboard.
                            </p>
                        )}
                    </>
                )}
            </RoundResultActions>
        </RoundResultDialog>
    );
}
