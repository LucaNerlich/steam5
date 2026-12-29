"use client";

import {useEffect, useRef, useState} from "react";

export type CopyState = "idle" | "copied" | "failed";

export function useCopyFeedback({
    copied = 2000,
    failed = copied,
}: {
    copied?: number;
    failed?: number;
} = {}) {
    const [copyState, setCopyState] = useState<CopyState>("idle");
    const resetTimer = useRef<number | null>(null);

    useEffect(() => () => {
        if (resetTimer.current !== null) window.clearTimeout(resetTimer.current);
    }, []);

    const showCopyState = (next: Exclude<CopyState, "idle">) => {
        setCopyState(next);
        if (resetTimer.current !== null) window.clearTimeout(resetTimer.current);
        resetTimer.current = window.setTimeout(() => {
            resetTimer.current = null;
            setCopyState("idle");
        }, next === "failed" ? failed : copied);
    };

    return {copyState, showCopyState};
}
