"use client";

import React from "react";

export default function PerfCard({title, full = false, children}: {
    title: string;
    full?: boolean;
    children: React.ReactNode;
}): React.ReactElement {
    return (
        <div className={full ? "perf-card perf-card--full" : "perf-card"}>
            <div className="perf-card__title">{title}</div>
            {children}
        </div>
    );
}
