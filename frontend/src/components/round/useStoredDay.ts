"use client";

import {useSyncExternalStore} from "react";
import {
    notifyStoredDayChanged,
    readStoredDaySnapshot,
    subscribeStoredDay,
    type StoredDay,
} from "@/lib/storage";

export {notifyStoredDayChanged, subscribeStoredDay};

/**
 * Live snapshot of the day's stored results from localStorage.
 *
 */
export default function useStoredDay(gameDate: string | undefined): StoredDay | null {
    return useSyncExternalStore(
        subscribeStoredDay,
        () => (gameDate ? readStoredDaySnapshot(gameDate) : null),
        () => null,
    );
}
