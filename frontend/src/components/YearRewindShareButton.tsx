"use client";

import React from "react";
import {useCopyFeedback} from "@/lib/hooks/useCopyFeedback";

export default function YearRewindShareButton({
    path,
    label = "Share",
    className,
}: {
    path: string;
    label?: string;
    className?: string;
}): React.ReactElement {
    const {copyState, showCopyState} = useCopyFeedback();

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
        try {
            await navigator.clipboard.writeText(url);
            showCopyState("copied");
        } catch {
            showCopyState("failed");
        }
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
