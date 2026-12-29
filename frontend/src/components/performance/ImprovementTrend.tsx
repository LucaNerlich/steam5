"use client";

import React from "react";
import ChartGrid from "./ChartGrid";
import PerfCard from "./PerfCard";

type Round = { points: number; date?: string };

function avgPoints(rs: Round[]): number {
    return rs.reduce((s, r) => s + r.points, 0) / rs.length;
}

export default function ImprovementTrend({rounds}: { rounds: Round[] }): React.ReactElement {
    const {early, recent, delta, third, earlyLabel, recentLabel} = (() => {
        if (rounds.length < 6) return {early: null, recent: null, delta: null, third: 0, earlyLabel: "", recentLabel: ""};
        const t = Math.floor(rounds.length / 3);
        const earlySlice = rounds.slice(0, t);
        const recentSlice = rounds.slice(rounds.length - t);
        const e = avgPoints(earlySlice);
        const r = avgPoints(recentSlice);

        const fmtLabel = (slice: Round[]): string => {
            const dates = slice.flatMap(rd => rd.date ? [rd.date] : []);
            if (dates.length >= 2) {
                const first = dates[0];
                const last = dates[dates.length - 1];
                const fmt = (d: string) => {
                    const parts = d.split("-");
                    return `${parts[1]}/${parts[2]}`;
                };
                if (first === last) return fmt(first);
                return `${fmt(first)} – ${fmt(last)}`;
            }
            return "";
        };

        return {early: e, recent: r, delta: r - e, third: t, earlyLabel: fmtLabel(earlySlice), recentLabel: fmtLabel(recentSlice)};
    })();

    const noData = delta === null;
    const improving = !noData && delta > 0.1;
    const declining = !noData && delta < -0.1;

    const trendColor = noData
        ? "var(--color-muted)"
        : improving
            ? "var(--color-success-text)"
            : declining
                ? "var(--color-danger)"
                : "var(--color-muted)";

    const trendLabel = noData ? "Need more data" : improving ? "Improving" : declining ? "Declining" : "Stable";
    const trendArrow = noData ? "" : improving ? "▲" : declining ? "▼" : "▶";

    const WIDTH = 300;
    const HEIGHT = 100;
    const PAD = {top: 14, right: 24, bottom: 14, left: 24};
    const plotW = WIDTH - PAD.left - PAD.right;
    const plotH = HEIGHT - PAD.top - PAD.bottom;
    const yScale = (v: number) => PAD.top + plotH - (Math.max(0, Math.min(5, v)) / 5) * plotH;
    const xEarly = PAD.left + plotW * 0.18;
    const xRecent = PAD.left + plotW * 0.82;

    const subtitle = noData
        ? null
        : `First ${third} vs last ${third} of ${rounds.length} rounds`;

    return (
        <PerfCard title="Improvement trend">
            {noData ? (
                <p style={{color: "var(--color-muted)", fontSize: "0.85rem", margin: "0.25rem 0"}}>
                    Not enough data (need at least 6 rounds)
                </p>
            ) : (
                <>
                    <p style={{color: "var(--color-muted)", fontSize: "0.75rem", margin: "0.15rem 0 0.35rem", lineHeight: 1.3}}>
                        {subtitle}
                    </p>
                    <svg viewBox={`0 0 ${WIDTH} ${HEIGHT}`} className="perf-line" role="img"
                         aria-label={`Improvement trend: first ${third} rounds avg ${early!.toFixed(2)}, last ${third} rounds avg ${recent!.toFixed(2)}`}>
                        {/* Reference lines */}
                        <ChartGrid values={[0, 5]} x1={PAD.left} x2={WIDTH - PAD.right} y={yScale} strokeOpacity="0.4" />
                        {/* Connecting line */}
                        <line
                            x1={xEarly}
                            y1={yScale(early!)}
                            x2={xRecent}
                            y2={yScale(recent!)}
                            stroke={trendColor}
                            strokeWidth="2"
                            strokeDasharray={improving || declining ? "none" : "4 3"}
                            opacity="0.7"
                        />
                        {[
                            {x: xEarly, value: early!, label: earlyLabel, prefix: "First", fallback: "First ⅓",
                             color: "var(--color-primary, #6366f1)", opacity: 0.7},
                            {x: xRecent, value: recent!, label: recentLabel, prefix: "Last", fallback: "Last ⅓",
                             color: trendColor, opacity: 0.9},
                        ].map(({x, value, label, prefix, fallback, color, opacity}) => {
                            const y = yScale(value);
                            return (
                                <React.Fragment key={prefix}>
                                    <circle cx={x} cy={y} r="5" fill={color} fillOpacity={opacity}/>
                                    <text x={x} y={y - 8} fontSize="10" fill="var(--color-muted)" textAnchor="middle">
                                        {label ? `${prefix} ${third}` : fallback}
                                    </text>
                                    <text x={x} y={y + 16} fontSize="12" fill={color} textAnchor="middle" fontWeight="600">
                                        {value.toFixed(2)}
                                    </text>
                                    {label && (
                                        <text x={x} y={y + 28} fontSize="9" fill="var(--color-muted)"
                                              textAnchor="middle" opacity="0.8">
                                            {label}
                                        </text>
                                    )}
                                </React.Fragment>
                            );
                        })}
                        {/* Trend label */}
                        <text x={WIDTH / 2} y={HEIGHT - 1} fontSize="11" fill={trendColor}
                              textAnchor="middle" fontWeight="600">
                            {trendArrow} {trendLabel} ({delta! >= 0 ? "+" : ""}{delta!.toFixed(2)})
                        </text>
                    </svg>
                </>
            )}
        </PerfCard>
    );
}
