export type RoundResult = {
    appId: number;
    pickName?: string;
    selectedLabel: string;
    actualBucket: string;
    totalReviews: number;
    correct: boolean;
};

export type StoredDay = { totalRounds: number; results: Record<number, RoundResult> };

export function storageKeyForDate(gameDate: string): string {
    return `review-guesser:${gameDate}`;
}

export function readStorageItem(key: string): string | null {
    try {
        return window.localStorage.getItem(key);
    } catch {
        return null;
    }
}

export function writeStorageItem(key: string, value: string): boolean {
    try {
        window.localStorage.setItem(key, value);
        return true;
    } catch {
        return false;
    }
}

export function removeStorageItem(key: string): void {
    try {
        window.localStorage.removeItem(key);
    } catch {
    }
}

function storedKeys(): string[] {
    try {
        const keys: string[] = [];
        for (let i = 0; i < window.localStorage.length; i++) {
            const key = window.localStorage.key(i);
            if (key) keys.push(key);
        }
        return keys;
    } catch {
        return [];
    }
}

function parseStoredDay(raw: string | null): StoredDay | null {
    if (!raw) return null;
    try {
        return JSON.parse(raw) as StoredDay;
    } catch {
        return null;
    }
}

export function loadDay(gameDate: string): StoredDay | null {
    return parseStoredDay(readStorageItem(storageKeyForDate(gameDate)));
}

export function saveRound(gameDate: string, roundIndex: number, totalRounds: number, data: RoundResult): StoredDay | null {
    const prev = loadDay(gameDate) ?? {totalRounds, results: {}};
    prev.totalRounds = totalRounds;
    prev.results[roundIndex] = data;
    let serialized: string;
    try {
        serialized = JSON.stringify(prev);
    } catch {
        return null;
    }
    if (!writeStorageItem(storageKeyForDate(gameDate), serialized)) return null;
    notifyStoredDayChanged();
    return prev;
}

const STORAGE_PREFIX = 'review-guesser:';

function todayUtc(): string {
    return new Date().toISOString().slice(0, 10);
}

/** Archive keys are `review-guesser:<yyyy-mm-dd>`; ISO dates compare lexicographically. */
function isArchivedKey(key: string, beforeDate: string): boolean {
    return key.startsWith(STORAGE_PREFIX) && key.slice(STORAGE_PREFIX.length) < beforeDate;
}

/**
 * Removes stored archive days, never the live round's key: the archive controls only ever
 * show past dates, so wiping today's progress is outside their stated scope.
 */
export function clearAll(beforeDate: string = todayUtc()): void {
    for (const key of storedKeys()) {
        if (isArchivedKey(key, beforeDate)) removeStorageItem(key);
    }
    notifyStoredDayChanged();
}

export function clearDay(gameDate: string): void {
    removeStorageItem(storageKeyForDate(gameDate));
    notifyStoredDayChanged();
}

export function hasAny(beforeDate: string = todayUtc()): boolean {
    return storedKeys().some((key) => isArchivedKey(key, beforeDate));
}

// localStorage is an external system React cannot observe, so the stored day is
// read through useSyncExternalStore instead of being mirrored into component
// state by an effect. The snapshot is cached because getSnapshot must return a
// stable value between writes; it is validated against the raw localStorage
// string, which also picks up same-tab writes made by other components.
const snapshotCache = new Map<string, { raw: string | null; value: StoredDay | null }>();

export function readStoredDaySnapshot(gameDate: string): StoredDay | null {
    const raw = readStorageItem(storageKeyForDate(gameDate));
    const cached = snapshotCache.get(gameDate);
    if (!cached || cached.raw !== raw) {
        const entry = {raw, value: parseStoredDay(raw)};
        snapshotCache.set(gameDate, entry);
        return entry.value;
    }
    return cached.value;
}

const subscribers = new Set<() => void>();

export function notifyStoredDayChanged(): void {
    if (typeof window === "undefined") return;
    snapshotCache.clear();
    for (const subscriber of subscribers) subscriber();
}

export function subscribeStoredDay(onStoreChange: () => void): () => void {
    subscribers.add(onStoreChange);
    const handleStorage = (event: StorageEvent) => {
        if (event.storageArea === window.localStorage) notifyStoredDayChanged();
    };
    const handleVisibilityChange = () => {
        if (document.visibilityState === "visible") notifyStoredDayChanged();
    };
    window.addEventListener("storage", handleStorage);
    document.addEventListener("visibilitychange", handleVisibilityChange);
    return () => {
        subscribers.delete(onStoreChange);
        window.removeEventListener("storage", handleStorage);
        document.removeEventListener("visibilitychange", handleVisibilityChange);
    };
}
