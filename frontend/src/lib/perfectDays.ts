import {fetchBackendJson} from "@/lib/backend";

export type PerfectDay = {
    steamId: string;
    personaName: string;
    avatar?: string | null;
    profileUrl?: string | null;
    gameDate: string;
    appNames: string[];
};

export async function fetchPerfectDays(): Promise<{ data: PerfectDay[] } | null> {
    const {data} = await fetchBackendJson<PerfectDay[]>(
        '/api/stats/game/perfect-days',
        {revalidate: 3600, tags: ["stats-perfect-days"]},
    );
    return data ? {data} : null;
}
