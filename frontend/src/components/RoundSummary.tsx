"use client";

import React from "react";
import "@/styles/components/reviewRoundSummary.css";
import {scoreForRound} from "@/lib/scoring";
import type {RoundResult} from "@/lib/storage";

export function scoreDay(
    buckets: string[],
    results: Record<number, RoundResult>,
    totalRounds: number,
): {rows: Array<{index: number; result: RoundResult; bar: string}>; total: number} {
    const rows: Array<{index: number; result: RoundResult; bar: string}> = [];
    let total = 0;
    for (let i = 1; i <= totalRounds; i++) {
        const result = results[i];
        if (!result) continue;
        const {bar, points} = scoreForRound(buckets, result.selectedLabel, result.actualBucket);
        total += points;
        rows.push({index: i, result, bar});
    }
    return {rows, total};
}

export default function RoundSummary(props: {
    buckets: string[];
    totalRounds: number;
    results: Record<number, RoundResult>;
}) {
    const {buckets, totalRounds, results} = props;
    if (Object.keys(results).length < totalRounds) return null;

    const {rows, total} = scoreDay(buckets, results, totalRounds);
    const maxTotal = 5 * totalRounds;

    return (
        <div className="review-round__summary" aria-live="polite">
            <div className="summary-bar">{rows.map((r) => r.bar).join('')}</div>
            <div className="summary-points"><strong>Score:</strong> {total}/{maxTotal}</div>
        </div>
    );
}
