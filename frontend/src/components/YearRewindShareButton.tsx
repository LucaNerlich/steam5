"use client";

import React, {useEffect, useRef, useState} from "react";

export default function YearRewindShareButton({
    path,
    label = "Share",
    className,
}: {
    path: string;
    label?: string;
    className?: string;
}): React.ReactElement {
    const [copyState, setCopyState] = useState<"idle" | "copied" | "failed">("idle");
    const resetTimer = useRef<number | null>(null);

    useEffect(() => {
        return () => {
            if (resetTimer.current != null) window.clearTimeout(resetTimer.current);
        };
    }, []);

    async function onShare(): Promise<void> {
        const url = typeof window !== "undefined"
            ? new URL(path, window.location.origin).toString()
            : path;
        if (typeof navigator.share === "function") {
            try {
                await navigator.share({title: "Your Year in Steam5", url});
                return;
            } catch (e) {
                if ((e as DOMException | undefined)?.name === "AbortError") return;
                // Share failed for a non-cancel reason: fall through to clipboard once.
            }
        }
        let next: "copied" | "failed";
        try {
            await navigator.clipboard.writeText(url);
            next = "copied";
        } catch {
            next = "failed";
        }
        setCopyState(next);
        if (resetTimer.current != null) window.clearTimeout(resetTimer.current);
        resetTimer.current = window.setTimeout(() => setCopyState("idle"), 2000);
    }

    return (
        <div className={["year-rewind__share", className].filter(Boolean).join(" ")}>
            <button type="button" className="btn" onClick={onShare} data-umami-event="rewind_share">
                {label}
            </button>
            <span
                className={`year-rewind__share-status ${copyState === "idle" ? "" : "is-visible"}`}
                aria-live="polite"
            >
                {copyState === "copied" ? "Link copied" : copyState === "failed" ? "Copy failed" : ""}
            </span>
        </div>
    );
}
