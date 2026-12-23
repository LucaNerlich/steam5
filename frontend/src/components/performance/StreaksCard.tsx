"use client";

import React from "react";

export default function StreaksCard({currentStreak, longestStreak}: {
    // Server-computed values from the full history. The visible rounds only cover the recent
    // display window and omit today's hidden answers, so the client cannot produce these.
    currentStreak: number;
    longestStreak: number;
}): React.ReactElement {
    return (
        <div className="perf-card">
            <div className="perf-card__title">Streaks</div>
            <dl className="stats-grid" aria-label="Current and longest daily play streaks">
                <dt>Current daily streak</dt>
                <dd>{currentStreak}</dd>
                <dt>Longest daily streak</dt>
                <dd>{longestStreak}</dd>
            </dl>
        </div>
    );
}
