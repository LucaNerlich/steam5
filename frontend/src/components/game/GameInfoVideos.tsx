"use client";

import React, {useEffect, useRef, useState} from "react";
import Image from "next/image";
import type {Movie as SteamMovie} from "@/types/review-game";

// Helper to ensure URLs are absolute and use HTTPS
function normalizeUrl(url: string | null | undefined): string {
    if (!url) return "";
    if (url.startsWith("https://")) return url;
    if (url.startsWith("//")) return `https:${url}`;
    if (url.startsWith("http://")) return `https://${url.substring(7)}`;
    // Reject other unsupported schemes
    if (url.includes("://")) return "";
    return url;
}

/**
 * Builds a text-only caption node for Fancybox. Its default caption renderer assigns a
 * string caption with `innerHTML`, and a movie name is publisher-supplied text that the
 * backend stores verbatim — returning an element whose `textContent` carries the name
 * keeps that text from ever becoming live markup.
 */
export function textCaption(caption: string | null | undefined): HTMLElement {
    const el = document.createElement("div");
    el.textContent = caption ?? "";
    return el;
}

/** Streams the lightbox may play, ordered most-compatible first: progressive MP4/WebM
 * need no player at all, a DASH H.264 stream needs dash.js to have loaded, HLS plays
 * only where the browser supports it natively, and an AV1 DASH manifest additionally
 * needs an AV1 decoder (Safari and pre-AV1 hardware cannot play it). Picking a stream
 * the browser cannot decode left the slide black while a playable one was available. */
export function resolveMovieSource(movie: SteamMovie, hlsSupported = false): {
    src: string;
    type: string | undefined;
    format: string | undefined;
} {
    const ordered = hlsSupported
        ? [movie.mp4, movie.webm, movie.dashH264, movie.hlsH264, movie.dashAv1]
        : [movie.mp4, movie.webm, movie.dashH264, movie.dashAv1];
    const rawSrc = ordered.find((entry) => Boolean(entry));
    const normalizedSrc = normalizeUrl(rawSrc as string | null | undefined);
    if (!normalizedSrc) {
        return {src: "", type: undefined, format: undefined};
    }
    const lower = normalizedSrc.toLowerCase();
    if (lower.includes(".mpd")) {
        return {src: normalizedSrc, type: "html5video", format: "application/dash+xml"};
    }
    if (lower.includes(".m3u8")) {
        return {src: normalizedSrc, type: "html5video", format: "application/vnd.apple.mpegurl"};
    }
    return {src: normalizedSrc, type: undefined, format: undefined};
}

// Module-level lazy singletons so the dynamic imports stay out of the
// component/effect body (the React Compiler can't optimize them there).
let dashModulePromise: Promise<any> | null = null;

export const loadDashModule = (): Promise<any> => {
    if (dashModulePromise) return dashModulePromise;
    dashModulePromise = import("dashjs")
        .then((mod) => mod ?? null)
        .catch((err) => {
            console.error("Failed to load dash.js", err);
            // Never cache the failure: one flaky chunk load used to disable DASH playback
            // for the rest of the page session, even after connectivity returned.
            dashModulePromise = null;
            return null;
        });
    return dashModulePromise;
};

const loadFancybox = async (): Promise<any | null> => {
    try {
        const fancyboxModule = await import("@fancyapps/ui");
        return fancyboxModule.Fancybox;
    } catch (error) {
        console.error("Failed to load Fancybox", error);
        return null;
    }
};

/**
 * Renders the game's video thumbnails and wires up Fancybox with dash.js
 * playback for DASH streams.
 */
export default function GameInfoVideos({appId, movies}: {
    appId: number;
    movies: SteamMovie[];
}): React.ReactElement | null {
    const hasMovies = movies.length > 0;
    // Ref instead of a captured `let`: the Compiler can't optimize update
    // expressions on variables captured within lambdas (the Fancybox handlers
    // bump this counter). A ref is a plain property write. Declared at the
    // component top level — hooks cannot live inside the effect body.
    const playerGenerationRef = useRef(0);
    // Native <video> plays HLS only in Safari/iOS; Chrome/Firefox need dash.js for DASH.
    // Resolved after mount so SSR and hydration render the same attributes.
    const [hlsSupported, setHlsSupported] = useState(false);
    useEffect(() => {
        setHlsSupported(document.createElement("video").canPlayType("application/vnd.apple.mpegurl") !== "");
    }, []);

    useEffect(() => {
        if (!hasMovies) return;

        let disposed = false;
        let FancyboxInstance: any = null;
        // Player per slide <video> element. Fancybox removes and later re-creates that element
        // for a slide, so a flat list cannot tell which player to reset when one is detached:
        // every video viewed in a session kept streaming a torn-down element (its XHR loader,
        // timers and segment fetches alive) until the lightbox closed.
        const playersByVideoEl = new Map<HTMLVideoElement, { reset: () => void }>();
        const selector = `[data-fancybox="videos-${appId}"]`;

        // Resets and forgets the player bound to a slide element, if any.
        const releasePlayerFor = (videoEl: HTMLVideoElement | null | undefined) => {
            if (!videoEl) return;
            const player = playersByVideoEl.get(videoEl);
            if (!player) return;
            playersByVideoEl.delete(videoEl);
            try {
                player.reset();
            } catch {
                // ignore cleanup failures
            }
        };

        const disposePlayers = () => {
            for (const videoEl of Array.from(playersByVideoEl.keys())) {
                releasePlayerFor(videoEl);
            }
        };

        const initFancybox = async () => {
            const Fancybox = await loadFancybox();
            if (disposed || !Fancybox) return;
            FancyboxInstance = Fancybox;

            // @ts-ignore Fancybox global binding
            FancyboxInstance.bind(selector, {
                Carousel: {
                    // Movie names are third-party text; never let Fancybox's innerHTML path
                    // render them (see textCaption).
                    formatCaption: (_carousel: unknown, slide: { caption?: string }) => textCaption(slide?.caption),
                },
                Toolbar: {
                    display: {
                        left: ["infobar"],
                        middle: [],
                        right: ["close"]
                    }
                },
                on: {
                    "Carousel.attachSlideEl": (_fancyboxRef: unknown, _carouselRef: unknown, slide: { src?: string; el?: HTMLElement }) => {
                        const src = typeof slide?.src === "string" ? slide.src : "";
                        if (!src.toLowerCase().includes(".mpd")) return;
                        const videoEl = slide.el?.querySelector("video") as HTMLVideoElement | null;
                        if (!videoEl) return;
                        const generation = ++playerGenerationRef.current;
                        void loadDashModule().then((dashjsModule) => {
                            if (disposed || !videoEl.isConnected || generation !== playerGenerationRef.current) return;
                            if (!dashjsModule) return;
                            const dashLib = dashjsModule.default ?? dashjsModule;
                            if (!dashLib?.MediaPlayer) return;
                            const player = dashLib.MediaPlayer().create();
                            player.initialize(videoEl, src, true);
                            player.setMute(true);
                            releasePlayerFor(videoEl); // defensive: never leave an earlier player on this element
                            playersByVideoEl.set(videoEl, player);
                        });
                    },
                    "Carousel.detachSlideEl": () => {
                        // Fancybox's own Video plugin removes the slide's <video> before this
                        // event reaches us, so a querySelector lookup always returned null and
                        // the released player kept fetching segments. Sweep by DOM presence.
                        for (const videoEl of Array.from(playersByVideoEl.keys())) {
                            if (!videoEl.isConnected) releasePlayerFor(videoEl);
                        }
                    },
                    destroy: () => {
                        disposePlayers();
                    }
                }
            });
        };

        // Initialize Fancybox when needed
        void initFancybox();

        return () => {
            disposed = true;
            if (FancyboxInstance) {
                FancyboxInstance.unbind(selector);
                FancyboxInstance.close();
            }
            disposePlayers();
        };
    }, [hasMovies, appId]);

    if (!hasMovies) return null;

    return (
        <div className="game-info__section">
            <h3>Videos</h3>
            <div className="game-info__videos">
                {movies.map((m) => {
                    const {src: videoSrc, type: fancyboxType, format: fancyboxFormat} = resolveMovieSource(m, hlsSupported);
                    const thumbSrc = normalizeUrl(m.thumbnail);
                    if (!videoSrc || !thumbSrc) return null;
                    return (
                        <div key={`mov-${m.id}`} className="game-info__video">
                            <a
                                href={videoSrc || "#"}
                                data-fancybox={`videos-${appId}`}
                                data-caption={m.name}
                                data-thumb={thumbSrc}
                                data-type={fancyboxType}
                                data-html5video-format={fancyboxFormat}
                                className="video-link"
                            >
                                <div className="video-thumbnail">
                                    <Image
                                        src={thumbSrc}
                                        alt={m.name}
                                        fill
                                        sizes="(max-width: 640px) 100vw, 420px"
                                    />
                                    <div className="video-play-icon">▶</div>
                                </div>
                            </a>
                            <div className="caption">{m.name}</div>
                        </div>
                    );
                })}
            </div>
        </div>
    );
}
