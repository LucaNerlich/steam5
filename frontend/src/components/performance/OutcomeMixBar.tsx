"use client";

import React from "react";
import {outcomeCounts, roundsInWindow} from "@/lib/rounds";
import PerfCard from "./PerfCard";

type Round = { selectedBucket: string; actualBucket: string; date?: string };

export default function OutcomeMixBar({rounds, todayUtc}: { rounds: Round[]; todayUtc: string }): React.ReactElement {
    const DAYS_WINDOW = 30;
    const last = roundsInWindow(rounds, DAYS_WINDOW, todayUtc);
    const {hits, tooHigh, tooLow} = outcomeCounts(last);
    const total = hits + tooHigh + tooLow;
    const hasData = last.length > 0 && total > 0;
    const bars = hasData ? [
        {key: 'Hit', value: hits, color: 'var(--color-success, #16a34a)', pct: hits / total},
        {key: 'Too High', value: tooHigh, color: 'var(--color-warning, #f59e0b)', pct: tooHigh / total},
        {key: 'Too Low', value: tooLow, color: 'var(--color-danger, #ef4444)', pct: tooLow / total},
    ] : [];

    return (
        <PerfCard title={`Outcome mix (last ${DAYS_WINDOW} days)`}>
            {!hasData ? (
                <p className="text-muted">No data</p>
            ) : (
                <>
                    <div className="perf-stacked" role="img" aria-label={`Outcome mix: ${bars.map(b => `${b.key} ${b.value} (${Math.round(b.pct * 100)}%)`).join(", ")}`}>
                        {bars.map(part => (
                            <div key={part.key} className="perf-stacked__part" style={{width: `${part.pct * 100}%`, background: part.color}}/>
                        ))}
                    </div>
                    <div className="perf-legend">
                        {bars.map(p => (
                            <div key={p.key} className="perf-legend__item">
                                <span className="dot" style={{background: p.color}}/>
                                <span>{p.key}: {p.value}</span>
                            </div>
                        ))}
                    </div>
                </>
            )}
        </PerfCard>
    );
}


