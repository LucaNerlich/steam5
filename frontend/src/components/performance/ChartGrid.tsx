"use client";

import React from "react";

export default function ChartGrid({
    values,
    x1,
    x2,
    y,
    labelX,
    labelYOffset = 3,
    fontSize = 9,
    textAnchor = "end",
    label = String,
    strokeOpacity = "0.5",
}: {
    values: readonly number[];
    x1: number;
    x2: number;
    y: (value: number) => number;
    labelX?: number;
    labelYOffset?: number;
    fontSize?: number;
    textAnchor?: "start" | "middle" | "end";
    label?: (value: number) => string | null;
    strokeOpacity?: string;
}): React.ReactElement {
    return (
        <>
            {values.map(v => {
                const text = label(v);
                return (
                    <g key={v}>
                        <line x1={x1} x2={x2} y1={y(v)} y2={y(v)}
                              stroke="var(--color-border)" strokeOpacity={strokeOpacity} strokeWidth="1"/>
                        {labelX !== undefined && text !== null && (
                            <text x={labelX} y={y(v) + labelYOffset} fontSize={fontSize}
                                  fill="var(--color-muted)" textAnchor={textAnchor}>{text}</text>
                        )}
                    </g>
                );
            })}
        </>
    );
}
