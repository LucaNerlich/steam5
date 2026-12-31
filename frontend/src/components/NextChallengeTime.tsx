"use client";

import useSWR from "swr";
import {fetchJson} from "@/lib/backend";

type NextChallengeTimeData = {nextChallengeTime: string, serverTimezoneOffset: number};

export default function NextChallengeTime() {
    const { data: nextChallengeData } = useSWR<NextChallengeTimeData>(
        '/api/review-game/next-challenge-time',
        (url) => fetchJson<NextChallengeTimeData>(url),
        {
            refreshInterval: 60000, // Refresh every minute
            revalidateOnFocus: true,
        }
    );

    const nextChallengeTimeLocal = formatChallengeTime(nextChallengeData?.nextChallengeTime);

    if (!nextChallengeTimeLocal) return null;

    return (
        <>Next daily challenge at: <span style={{opacity: 0.7}}>{nextChallengeTimeLocal}</span></>
    );
}

/**
 * Formats the backend's next-challenge timestamp for display, or null when it cannot be parsed.
 *
 * <p>`new Date(value)` never throws — it yields an Invalid Date — so a try/catch could not catch
 * anything, while the real failure mode went unguarded: a malformed timestamp rendered as
 * "NaN:NaN AM" (truthy, so the caller's null check passed it through) instead of hiding the line.</p>
 *
 */
export function formatChallengeTime(raw: string | null | undefined): string | null {
    if (!raw) return null;
    const utcDate = new Date(raw);
    if (Number.isNaN(utcDate.getTime())) return null;
    const hours = utcDate.getHours();
    const mins = utcDate.getMinutes();
    const period = hours >= 12 ? 'PM' : 'AM';
    const displayHours = hours === 0 ? 12 : hours > 12 ? hours - 12 : hours;
    return `${displayHours}:${mins.toString().padStart(2, '0')} ${period}`;
}
