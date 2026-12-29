"use client";

import React from "react";
import {roundsInWindow} from "@/lib/rounds";
import ChartGrid from "./ChartGrid";
import PerfCard from "./PerfCard";

type Round = { selectedBucket: string; actualBucket: string; date?: string };

const DAYS_WINDOW = 30;

function lastNDays(n: number, todayUtc: string): string[] {
    const now = new Date(todayUtc + "T00:00:00Z");
    const dates: string[] = [];
    for (let i = n - 1; i >= 0; i--) {
        const day = new Date(now);
        day.setUTCDate(now.getUTCDate() - i);
        dates.push(day.toISOString().slice(0, 10));
    }
    return dates;
}

export default function RollingHitRateSpark({rounds, todayUtc}: { rounds: Round[]; todayUtc: string }): React.ReactElement {
    const days = lastNDays(DAYS_WINDOW, todayUtc);
    const windowRounds = roundsInWindow(rounds, DAYS_WINDOW, todayUtc);
    const width = 600;
    const height = 140;
    const padding = 24;

    const daily = (() => {
        const grouped = new Map<string, {date: string; hits: number; total: number}>();
        for (const round of windowRounds) {
            const entry = grouped.get(round.date) ?? {date: round.date, hits: 0, total: 0};
            entry.total += 1;
            if (round.selectedBucket === round.actualBucket) entry.hits += 1;
            grouped.set(round.date, entry);
        }
        return days.map(date => grouped.get(date) ?? {date, hits: 0, total: 0});
    })();

    const series = (() => {
        const values: Array<number | null> = [];
        const ROLLING_WINDOW_DAYS = 7;
        // Rolling window: for each day, calculate hit rate over trailing 7 days
        for (let i = 0; i < daily.length; i++) {
            const s = Math.max(0, i - ROLLING_WINDOW_DAYS + 1);
            const slice = daily.slice(s, i + 1);
            const total = slice.reduce((sum, day) => sum + day.total, 0);
            const hits = slice.reduce((sum, day) => sum + day.hits, 0);
            values.push(total === 0 ? null : Math.round((hits / total) * 100));
        }
        return values;
    })();

    const y = (v: number) => {
        const min = 0, max = 100;
        const t = (v - min) / (max - min);
        return height - 6 - t * (height - 12);
    };

    const dataValues = series.filter((v): v is number => v !== null);
    const hasData = dataValues.length > 0;
    // One polyline per contiguous run of windows that actually have rounds; a null
    // window is a gap, not a measured 0%.
    const segments: string[] = [];
    let current: string[] = [];
    series.forEach((v, i) => {
        if (v === null) {
            if (current.length > 0) segments.push(current.join(' '));
            current = [];
            return;
        }
        current.push(`${padding + (i / Math.max(1, series.length - 1)) * (width - padding * 2)},${y(v)}`);
    });
    if (current.length > 0) segments.push(current.join(' '));

    return (
        <PerfCard title={`Hit rate (rolling last ${DAYS_WINDOW} days)`}>
            {!hasData ? (
                <p className="text-muted">No data</p>
            ) : (
            <svg viewBox={`0 0 ${width} ${height}`} className="perf-spark" role="img" aria-label={`Rolling hit rate over the last ${DAYS_WINDOW} days: min ${Math.min(...dataValues)}%, max ${Math.max(...dataValues)}%, latest ${dataValues[dataValues.length - 1]}%`}>
                <ChartGrid values={[0, 25, 50, 75, 100]} x1={padding} x2={width - padding} y={y}
                           labelX={padding - 4} fontSize={16} label={v => `${v}%`} />
                <defs>
                    <clipPath id="sparkClip">
                        <rect x={padding} y={0} width={width - padding * 2} height={height} />
                    </clipPath>
                </defs>
                <g clipPath="url(#sparkClip)">
                    {segments.map((points, i) => {
                        if (!points.includes(' ')) {
                            const [cx, cy] = points.split(',');
                            return <circle key={i} cx={cx} cy={cy} r="2.5" fill="var(--color-primary, #6366f1)" />;
                        }
                        return <polyline key={i} fill="none" stroke="var(--color-primary, #6366f1)" strokeWidth="2" points={points} />;
                    })}
                </g>
                {(() => {
                    const len = Math.max(2, series.length);
                    const idxs = [0, Math.floor((len - 1) / 2), len - 1];
                    const labels = ['older', 'mid', 'newer'] as const;
                    return idxs.map((idx, pos) => (
                        <text key={labels[pos]} x={padding + (idx / Math.max(1, len - 1)) * (width - padding * 2)} y={height - 2} fontSize="16" fill="var(--color-muted)" textAnchor={pos === 0 ? 'start' : pos === 2 ? 'end' : 'middle'}>
                            {labels[pos]}
                        </text>
                    ));
                })()}
            </svg>
            )}
        </PerfCard>
    );
}
