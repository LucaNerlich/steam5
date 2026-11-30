"use client";

import React, {useEffect, useRef, useState} from "react";
import useSWR from "swr";
import "@/styles/components/reviewShareControls.css";
import {scoreForRound} from "@/lib/scoring";
import {ExportIcon} from "@phosphor-icons/react/ssr";
import type {RoundResult, StoredDay} from "@/lib/storage";
import useStoredDay from "@/components/round/useStoredDay";
import {BACKEND_ORIGIN} from "@/lib/backend";

export default function ShareControls(props: {
    buckets: string[];
    gameDate: string;
    totalRounds: number;
    latestRound: number;
    latest: {
        appId: number;
        pickName?: string;
        selectedLabel: string;
        actualBucket: string;
        totalReviews: number;
        correct: boolean
    },
    // Optional: an authoritative, pick-validated map from the round page. When present it
    // replaces localStorage as the completion source (no stale-key top-ups).
    results?: Record<number, RoundResult>,
    /** True when the results above came from the server, not only localStorage. */
    hasServerResults?: boolean,
}) {
    const {buckets, gameDate, totalRounds, latestRound, latest, results, hasServerResults} = props;
    const [copyState, setCopyState] = useState<'idle' | 'copied' | 'failed'>('idle');
    const resetTimer = useRef<number | null>(null);
    const isLocalhost = typeof window !== 'undefined' && (location.hostname === 'localhost' || location.hostname === '127.0.0.1');

    const namesFetchUrl = `/api/review-game/day/summary/${encodeURIComponent(gameDate)}`;

    const {data: namesData, isLoading: namesLoading} = useSWR(namesFetchUrl, (url: string) =>
        fetch(url, {cache: 'no-store'}).then(r => {
            if (!r.ok) return null;
            return r.json();
        }), {revalidateOnFocus: false});

    const appNamesById = (() => {
        const map: Record<number, string> = {};
        if (!namesData) return map;
        if (Array.isArray(namesData)) {
            for (const p of namesData as Array<{ appId: number; name?: string }>) {
                if (p && typeof p.appId === 'number' && p.name) map[p.appId] = p.name;
            }
        } else if (namesData.picks && Array.isArray(namesData.picks)) {
            for (const p of namesData.picks as Array<{ appId: number; name?: string }>) {
                if (p && typeof p.appId === 'number' && p.name) map[p.appId] = p.name;
            }
        }
        return map;
    })();

    const stored = useStoredDay(gameDate);
    // An authoritative, pick-validated map replaces localStorage as the completion source.
    const data: StoredDay | null = results !== undefined
        ? {totalRounds, results}
        : stored;

    const indices = new Set<number>(
        data?.results ? Object.keys(data.results).map(n => parseInt(n, 10)) : []
    );
    // An authoritative map already contains the current round only when it is valid for
    // today's pick; adding the index unconditionally would resurrect a stale result.
    if (!results) indices.add(latestRound);
    const isComplete = Boolean(data?.results) && indices.size >= totalRounds;

    // Best-effort dev-only sync of local guesses to the backend.
    //
    // This used to run in the render body, so every re-render (the names SWR
    // revalidation, a parent render, StrictMode's double invoke) fired another round of
    // POSTs for the same completed day. An effect plus a ref makes it once per mount.
    const syncAttempted = useRef(false);
    useEffect(() => {
        if (syncAttempted.current || !isLocalhost || !data || !isComplete) return;
        syncAttempted.current = true;
        void syncLocalGuessesToBackend();
    });

    // Only allow sharing after finishing all rounds (regardless of auth state)
    if (!isComplete) return null;

    async function syncLocalGuessesToBackend() {
        try {
            if (!isLocalhost) return;
            // Only attempt when we do NOT have server results
            if (hasServerResults) return;
            await Promise.all(Array.from(indices).map(async (i) => {
                const r = (i === latestRound ? latest : data!.results[i]);
                if (!r) return;
                // Fire-and-forget; backend will ignore duplicates
                await fetch(`${BACKEND_ORIGIN}/api/review-game/guess`, {
                    method: 'POST',
                    headers: {'content-type': 'application/json', 'accept': 'application/json'},
                    body: JSON.stringify({appId: r.appId, bucketGuess: r.selectedLabel}),
                    cache: 'no-store'
                }).catch(() => {
                });
            }));
        } catch {
            // ignore sync errors
        }
    }

    function buildShareText(): string | null {
        const lines: string[] = [];
        const title = `Steam5 | Review Game — ${gameDate}`;
        lines.push(title);
        let total = 0;
        const bars: string[] = [];
        lines.push('');

        if (!isComplete) return null;

        for (let i = 1; i <= totalRounds; i++) {
            const r = i === latestRound ? latest : data!.results[i];
            if (!r) continue;
            const {bar, points} = scoreForRound(buckets, r.selectedLabel, r.actualBucket);
            total += points;
            bars.push(bar);
            const displayName = r.pickName || appNamesById[r.appId] || ('App ' + r.appId);
            lines.push(`${bar} | ${i}: ${displayName}`);
        }

        if (bars.length > 0) {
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
        if (namesLoading) return; // ensure names were fetched at least once

        const text = buildShareText();
        if (!text) return;

        const showCopyState = (next: 'copied' | 'failed') => {
            setCopyState(next);
            if (resetTimer.current !== null) window.clearTimeout(resetTimer.current);
            // The failure message stays a little longer than the success confirmation.
            resetTimer.current = window.setTimeout(() => setCopyState('idle'), next === 'failed' ? 4000 : 1500);
        };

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
                disabled={namesLoading}
                onClick={copyToClipboard}
                title={namesLoading ? 'Preparing…' : undefined}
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


