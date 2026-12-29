"use client";

import React from "react";
import "@/styles/components/reviewShareControls.css";
import {ExportIcon} from "@phosphor-icons/react/ssr";
import type {CommentGameRef} from "@/lib/comments";
import type {RoundResult} from "@/lib/storage";
import {useCopyFeedback} from "@/lib/hooks/useCopyFeedback";
import {scoreDay} from "@/components/RoundSummary";

export default function ShareControls(props: {
    buckets: string[];
    gameDate: string;
    totalRounds: number;
    results: Record<number, RoundResult>;
    games?: CommentGameRef[];
}) {
    const {buckets, gameDate, totalRounds, results, games} = props;
    const {copyState, showCopyState} = useCopyFeedback({copied: 1500, failed: 4000});
    if (Object.keys(results).length < totalRounds) return null;

    const namesById: Record<number, string> = {};
    for (const game of games ?? []) namesById[game.appId] = game.name;

    function buildShareText(): string {
        const lines: string[] = [];
        const title = `Steam5 | Review Game — ${gameDate}`;
        lines.push(title);
        lines.push('');

        const {rows, total} = scoreDay(buckets, results, totalRounds);
        for (const {index, result, bar} of rows) {
            const displayName = result.pickName || namesById[result.appId] || ('App ' + result.appId);
            lines.push(`${bar} | ${index}: ${displayName}`);
        }

        if (rows.length > 0) {
            const maxTotal = 5 * totalRounds;
            lines.push('');
            lines.push(`${total}/${maxTotal} Points`);
        }
        lines.push('');
        lines.push('---');
        lines.push('');
        lines.push('Play: https://steam5.org');
        lines.push('Leaderboard: https://steam5.org/leaderboard');
        return lines.join('\n');
    }

    async function copyToClipboard() {
        const text = buildShareText();

        const copyWithTextarea = () => {
            try {
                const textarea = document.createElement('textarea');
                textarea.value = text;
                textarea.setAttribute('readonly', '');
                textarea.style.position = 'fixed';
                textarea.style.left = '-9999px';
                document.body.appendChild(textarea);
                try {
                    textarea.select();
                    return document.execCommand('copy');
                } finally {
                    // A refused or throwing copy must not leave the off-screen node behind
                    // (it holds focus in some browsers).
                    textarea.remove();
                }
            } catch {
                return false;
            }
        };

        try {
            if (typeof navigator !== 'undefined' && navigator.clipboard && window.isSecureContext) {
                await navigator.clipboard.writeText(text);
                showCopyState('copied');
                return;
            }
        } catch {
            // fall through to textarea fallback
        }
        if (copyWithTextarea()) {
            showCopyState('copied');
        } else {
            // The clipboard API is unavailable and the deprecated fallback refused: say so,
            // instead of leaving the button looking like it did nothing.
            showCopyState('failed');
        }
    }

    return (
        <div className="share-inline">
            <button
                type="button"
                className="btn-success"
                onClick={copyToClipboard}
                data-umami-event="share-results">Share Results <ExportIcon size={28}/>
            </button>
            <span
                className={`share-copied ${copyState === 'idle' ? '' : 'is-visible'}`}
                aria-live="polite"
            >
                {copyState === 'idle' ? '' : copyState === 'failed' ? 'Copy failed' : 'Copied'}
            </span>
        </div>
    );
}
