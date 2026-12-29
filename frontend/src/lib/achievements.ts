/**
 * Achievement display metadata and formatting utilities.
 * Single source of truth for the frontend side of the achievement system.
 */

export type UserAchievement = {
    steamId: string;
    userAchievement: string;
    avgMinutes?: number;
    avgPoints?: number;
    perfectRounds?: number;
    perfectDays?: number;
    totalSeconds?: number;
};

type AchievementDefinition = {
    label: string;
    title: string;
    icon: string;
    metric: (achievement: UserAchievement) => {text: string; title: string} | null;
};

const timeMetric = (a: UserAchievement) => {
    const text = a.avgMinutes != null ? formatTimeOfDay(a.avgMinutes) : null;
    return text ? {text, title: `avg: ${text}`} : null;
};

const durationMetric = (a: UserAchievement) => {
    const text = a.totalSeconds != null ? formatDuration(a.totalSeconds) : null;
    return text ? {text, title: `total: ${text}`} : null;
};

const countMetric = (get: (a: UserAchievement) => number | undefined, text: (n: number) => string, title = text) =>
    (a: UserAchievement) => {
        const n = get(a);
        return n != null ? {text: text(n), title: title(n)} : null;
    };

const ACHIEVEMENTS: Record<string, AchievementDefinition> = {
    EARLY_BIRD: {label: 'Early Bird', title: 'Plays the earliest ☀', icon: '☀', metric: timeMetric},
    NIGHT_OWL: {label: 'Night Owl', title: 'Plays the latest 🌙', icon: '🌙', metric: timeMetric},
    SHARPSHOOTER: {label: 'Sharpshooter', title: 'Highest average points per guess 🔫', icon: '🔫',
        metric: countMetric(a => a.avgPoints, n => `${n.toFixed(2)} pts/guess`)},
    BULLSEYE: {label: 'Bullseye', title: 'Most perfect rounds (points = 5) 🎯', icon: '🎯',
        metric: countMetric(a => a.perfectRounds, n => `${n} rounds`, n => `${n} perfect rounds`)},
    PERFECT_DAY: {label: 'Perfect Day', title: 'Most days with perfect total points 🎩', icon: '🎩',
        metric: countMetric(a => a.perfectDays, n => `${n} days`, n => `${n} perfect days`)},
    CHEETAH: {label: 'Cheetah', title: 'Least time between first and last guess per day 🐆', icon: '🐆', metric: durationMetric},
    SLOTH: {label: 'Sloth', title: 'Most time between first and last guess per day 🦥', icon: '🦥', metric: durationMetric},
};

const achievementField = (field: 'label' | 'title' | 'icon'): Record<string, string> =>
    Object.fromEntries(Object.entries(ACHIEVEMENTS).map(([key, def]) => [key, def[field]]));

export const ACHIEVEMENT_LABELS = achievementField('label');
export const ACHIEVEMENT_TITLES = achievementField('title');
export const ACHIEVEMENT_ICONS = achievementField('icon');

export function getAchievementLabel(key: string | null | undefined): string | null {
    if (!key) return null;
    return ACHIEVEMENT_LABELS[key] ?? key.split('_').map(s => s.charAt(0) + s.slice(1).toLowerCase()).join(' ');
}

export function formatDuration(seconds: number): string {
    if (seconds < 60) return `${seconds}s`;
    const minutes = Math.floor(seconds / 60);
    const secs = seconds % 60;
    if (minutes < 60) return `${minutes}m ${secs}s`;
    const hours = Math.floor(minutes / 60);
    const mins = minutes % 60;
    return `${hours}h ${mins}m`;
}

/**
 * Formats the average submission time the backend reports.
 *
 * The value is already UTC wall-clock minutes: `GuessRepository` averages
 * `EXTRACT(HOUR FROM (created_at AT TIME ZONE 'UTC'))`, so applying the server's own timezone
 * offset to it double-converted and showed times shifted by that offset (2 h early on a
 * Europe/Berlin instance).
 */
export function formatTimeOfDay(minutesSinceMidnightUtc: number): string {
    // Round first, then normalize into [0, 1440): fractional averages must carry into the
    // hour instead of rendering "3:60".
    const total = Math.round(minutesSinceMidnightUtc);
    const normalized = ((total % 1440) + 1440) % 1440;
    const hours = Math.floor(normalized / 60);
    const minutes = normalized % 60;
    const period = hours >= 12 ? 'PM' : 'AM';
    const displayHours = hours === 0 ? 12 : hours > 12 ? hours - 12 : hours;
    return `${displayHours}:${minutes.toString().padStart(2, '0')} ${period}`;
}

export function getAchievementTitle(
    key: string | null | undefined,
    achievement?: UserAchievement,
): string | undefined {
    if (!key) return undefined;
    const def = ACHIEVEMENTS[key];
    if (!def) return undefined;
    if (!achievement) return def.title;
    const metric = def.metric(achievement);
    return metric ? `${def.title} (${metric.title})` : def.title;
}

export function achievementMetricText(key: string, achievement: UserAchievement): string | null {
    return ACHIEVEMENTS[key]?.metric(achievement)?.text ?? null;
}
