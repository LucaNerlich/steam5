"use client";

import React, {useActionState, useEffect, useId, useReducer, useRef, useState} from "react";
import Link from "next/link";
import Form from "next/form";
import {useFormStatus} from "react-dom";
import useSWR from "swr";
import {focusWithinElement} from "@/lib/focusGuards";
import {ArchiveIcon, GameControllerIcon, PaperPlaneRightIcon} from "@phosphor-icons/react/ssr";
import {useAuth} from "@/contexts/AuthContext";
import {startSteamLogin} from "@/lib/steamLogin";
import ReactionBar from "@/components/ReactionBar";
import Avatar from "@/components/Avatar";
import ConfirmModal from "@/components/ConfirmModal";
import {
    COMMENT_MODERATOR_STEAM_ID,
    archiveComment,
    commentsUrl,
    fetchComments,
    MentionSearchRateLimitedError,
    searchMentionCandidates,
    steamStoreUrl,
    type CommentGameRef,
    type DayComment,
    type MentionCandidate,
} from "@/lib/comments";
import {formatRelativeTime} from "@/lib/format";
import {useDebouncedValue} from "@/lib/hooks/useDebouncedValue";
import {nextOpenPickerId} from "@/lib/reactionPicker";
import type {RoundResult, StoredDay} from "@/lib/storage";
import {Routes} from "../../app/routes";
import {
    postCommentAction,
    type CommentActionState,
} from "../../app/review-guesser/comments/actions";
import "@/styles/components/dayComments.css";

const MAX_BODY_LENGTH = 1000;
const MIN_MENTION_QUERY_LENGTH = 2;
const MENTION_DEBOUNCE_MS = 300;

const initialActionState: CommentActionState = {ok: false};

/** Markdown game refs from chips, plus bare Steam store URLs. */
const GAME_LINK_RE =
    /\[([^\]]+)]\((https:\/\/store\.steampowered\.com\/app\/\d+)\)|https:\/\/store\.steampowered\.com\/app\/\d+/g;

/** Markdown @mention tokens inserted by the composer's mention picker. */
const MENTION_RE = /\[(@[^\]]+)]\(mention:([^)]+)\)/g;

/** SteamID64s are numeric; reject anything else (e.g. `../`) before it reaches an href. */
const STEAM_ID_RE = /^\d{1,20}$/;

function sanitizeGameLinkLabel(name: string): string {
    return name.replace(/[\[\]]/g, "").trim() || "Steam game";
}

/** Strips markdown-breaking characters from a persona name used as a mention label. */
function sanitizeMentionLabel(name: string): string {
    return name.replace(/[\[\]]/g, "").trim() || "Player";
}

type BodyMatch = {
    index: number;
    length: number;
    node: React.ReactNode;
};

/**
 * Renders comment text with valid Steam game references and user mentions as links.
 *
 * @param body - The comment text to render
 * @returns The rendered comment text
 */
export function CommentBodyText({body}: {body: string}): React.ReactElement {
    const matches: BodyMatch[] = [];

    for (const match of body.matchAll(GAME_LINK_RE)) {
        const index = match.index ?? 0;
        const label = match[1] ? sanitizeGameLinkLabel(match[1]) : match[0];
        const url = match[2] ?? match[0];
        matches.push({
            index,
            length: match[0].length,
            node: (
                <a
                    key={`game-${url}-${index}`}
                    href={url}
                    target="_blank"
                    rel="noopener noreferrer"
                    className="day-comments__game-link"
                    title={label}
                >
                    {label}
                </a>
            ),
        });
    }

    for (const match of body.matchAll(MENTION_RE)) {
        const steamId = match[2];
        if (!STEAM_ID_RE.test(steamId)) continue; // malformed token; leave the raw text unlinked
        const index = match.index ?? 0;
        const label = sanitizeMentionLabel(match[1]);
        matches.push({
            index,
            length: match[0].length,
            node: (
                <Link
                    key={`mention-${steamId}-${index}`}
                    href={Routes.profile(steamId)}
                    className="day-comments__mention-link"
                >
                    {label}
                </Link>
            ),
        });
    }

    matches.sort((a, b) => a.index - b.index);

    const nodes: React.ReactNode[] = [];
    let last = 0;
    for (const match of matches) {
        if (match.index < last) continue; // overlapping match, keep the earlier one
        if (match.index > last) nodes.push(body.slice(last, match.index));
        nodes.push(match.node);
        last = match.index + match.length;
    }
    if (last < body.length) nodes.push(body.slice(last));
    return <>{nodes}</>;
}

/**
 * Links the comment author's avatar to their profile.
 *
 * @param props - The author's Steam ID, display name, and optional avatar URL.
 */
function CommentAvatar(props: {
    steamId: string;
    personaName: string;
    avatar: string | null;
}): React.ReactElement {
    const {steamId, personaName, avatar} = props;
    const displayName = personaName || "Player";
    const profileUrl = `/profile/${steamId}`;
    return (
        <Link href={profileUrl} className="day-comments__avatar-link" aria-label={`View ${displayName}'s profile`}>
            <Avatar src={avatar} name={personaName} size={32}/>
        </Link>
    );
}

/**
 * Renders a comment submission button that indicates when submission is in progress.
 *
 * @param disabled - When true, the button cannot be clicked (e.g. empty body).
 * @returns The comment submission button.
 */
function CommentSubmitButton({disabled}: {disabled: boolean}): React.ReactElement {
    const {pending} = useFormStatus();
    return (
        <button
            type="submit"
            className="btn btn-cta comment-composer__submit"
            disabled={pending || disabled}
        >
            {pending ? "Posting…" : "Post"}
            {!pending && <PaperPlaneRightIcon size={16} weight="bold" aria-hidden="true"/>}
        </button>
    );
}

// Trailing pad is only needed before a word; sentence punctuation keeps its place.
function needsSpaceAfter(after: string): boolean {
    return after.length > 0 && !/^[\s,.;:!?)\]]/.test(after);
}

/**
 * Inserts a Steam store reference for a day's game at the textarea caret.
 */
export function insertGameReference(
    textarea: HTMLTextAreaElement,
    game: CommentGameRef,
    maxLength: number,
): number | null {
    const label = sanitizeGameLinkLabel(game.name);
    const snippet = `[${label}](${steamStoreUrl(game.appId)})`;
    const start = textarea.selectionStart ?? textarea.value.length;
    const end = textarea.selectionEnd ?? start;
    const before = textarea.value.slice(0, start);
    const after = textarea.value.slice(end);
    const padBefore = before.length > 0 && !/\s$/.test(before) ? " " : "";
    const padAfter = needsSpaceAfter(after) ? " " : "";
    const insertion = `${padBefore}${snippet}${padAfter}`;
    const next = before + insertion + after;
    if (next.length > maxLength) return null;
    textarea.value = next;
    const caret = (before + insertion).length;
    textarea.focus();
    textarea.setSelectionRange(caret, caret);
    return next.length;
}

/**
 * Scans left from the caret for an active, unclosed `@query` mention token.
 * Returns null when the caret isn't inside one (no '@' before whitespace, or
 * the '@' is part of a word like an email address).
 */
function detectMentionQuery(value: string, caret: number): {start: number; query: string} | null {
    const upToCaret = value.slice(0, caret);
    const atIndex = upToCaret.lastIndexOf("@");
    if (atIndex === -1) return null;
    const query = upToCaret.slice(atIndex + 1);
    if (/\s/.test(query)) return null;
    const charBeforeAt = atIndex > 0 ? upToCaret[atIndex - 1] : "";
    if (/\w/.test(charBeforeAt)) return null;
    return {start: atIndex, query};
}

/** Completion for the comment gate: only the pick-validated map counts. */
export function isDayComplete(results: Record<number, RoundResult> | undefined, totalRounds: number): boolean {
    return results !== undefined && Object.keys(results).length >= totalRounds;
}

/** Reset the composer only when it still holds the body that was submitted. */
export function shouldResetComposer(currentValue: string, submittedBody: string): boolean {
    return currentValue === submittedBody;
}

/**
 * Replaces the in-progress `@query` token that ends at `caret` with `snippet`, returning the
 * new body and caret position, or null when the caret is no longer inside a mention token
 * (the suggestion menu is stale) or the result would exceed `maxLength`.
 *
 * The token is derived from the live caret rather than the one the menu captured: Home/End
 * and arrow keys move the caret without firing an input event, so the stored token start can
 * point somewhere else than the caret the insertion replaces from.
 */
export function insertMentionIntoBody(
    value: string,
    caret: number,
    snippet: string,
    maxLength: number,
): {value: string; caret: number} | null {
    const token = detectMentionQuery(value, caret);
    if (token === null) return null;
    // Consume the rest of the typed name, but not trailing punctuation the user typed
    // after it (e.g. "hi @al, see" keeps its comma).
    let tokenEnd = caret;
    while (tokenEnd < value.length && !/[\s,.;:!?)\]]/.test(value[tokenEnd])) tokenEnd++;
    const before = value.slice(0, token.start);
    const after = value.slice(tokenEnd);
    const padAfter = needsSpaceAfter(after) ? " " : "";
    const insertion = `${snippet}${padAfter}`;
    const next = before + insertion + after;
    if (next.length > maxLength) return null;
    return {value: next, caret: (before + insertion).length};
}

/**
 * Replaces an in-progress `@query` token with a mention reference at the textarea
 * caret. Exported so the live-textarea call path (menu pick → caret read from
 * `selectionStart`) is testable without a DOM.
 */
export function insertMentionReference(
    textarea: HTMLTextAreaElement,
    candidate: MentionCandidate,
    maxLength: number,
): number | null {
    const label = sanitizeMentionLabel(candidate.personaName);
    const snippet = `[@${label}](mention:${candidate.steamId})`;
    const caret = textarea.selectionStart ?? textarea.value.length;
    const inserted = insertMentionIntoBody(textarea.value, caret, snippet, maxLength);
    if (inserted === null) return null;
    textarea.value = inserted.value;
    textarea.focus();
    textarea.setSelectionRange(inserted.caret, inserted.caret);
    return inserted.value.length;
}

/**
 * Compact trigger that opens today's game picks for inserting Steam links.
 */
/** Exported for the Escape-refocus interaction test (the wiring lives in an effect). */
export function GameLinkPicker(props: {
    games: CommentGameRef[];
    onPick: (game: CommentGameRef) => void;
}): React.ReactElement {
    const {games, onPick} = props;
    const [open, setOpen] = useState(false);
    const rootRef = useRef<HTMLDivElement>(null);
    const triggerRef = useRef<HTMLButtonElement | null>(null);
    const pickerId = useId();

    useEffect(() => {
        if (!open) return;

        const onPointerDown = (event: MouseEvent | TouchEvent) => {
            const target = event.target as Node | null;
            if (rootRef.current && target && !rootRef.current.contains(target)) {
                setOpen(false);
            }
        };
        const onKeyDown = (event: KeyboardEvent) => {
            if (event.key === "Escape") {
                setOpen(false);
                // The options unmount with the menu; keep the keyboard position on the
                // trigger. Guarded so Escape pressed anywhere else (e.g. the composer
                // textarea while Tab-ing through) can't yank focus into the picker.
                if (focusWithinElement(rootRef.current, document.activeElement)) {
                    triggerRef.current?.focus();
                }
            }
        };

        document.addEventListener("mousedown", onPointerDown);
        document.addEventListener("touchstart", onPointerDown, {passive: true});
        document.addEventListener("keydown", onKeyDown);
        return () => {
            document.removeEventListener("mousedown", onPointerDown);
            document.removeEventListener("touchstart", onPointerDown);
            document.removeEventListener("keydown", onKeyDown);
        };
    }, [open]);

    return (
        <div className="comment-composer__game-picker" ref={rootRef}>
            <button
                type="button"
                ref={triggerRef}
                className={`comment-composer__game-trigger${open ? " comment-composer__game-trigger--open" : ""}`}
                aria-haspopup="menu"
                aria-expanded={open}
                aria-controls={pickerId}
                title="Insert a game link"
                aria-label="Insert a game link"
                onClick={() => setOpen((value) => !value)}
            >
                <GameControllerIcon size={18} weight="regular" aria-hidden="true"/>
                <span className="comment-composer__game-trigger-plus" aria-hidden="true">+</span>
            </button>
            {open && (
                <div
                    id={pickerId}
                    className="comment-composer__game-menu"
                    role="menu"
                    aria-label="Today's games"
                >
                    {games.map((game) => {
                        const label = game.name || `App ${game.appId}`;
                        return (
                            <button
                                key={game.appId}
                                type="button"
                                role="menuitem"
                                className="comment-composer__game-option"
                                title={label}
                                aria-label={label}
                                onClick={() => {
                                    onPick(game);
                                    setOpen(false);
                                }}
                            >
                                {label}
                            </button>
                        );
                    })}
                </div>
            )}
        </div>
    );
}

/**
 * Suggestion dropdown for the @mention autocomplete, anchored below the composer's textarea.
 * Closes on outside-click or Escape.
 */
export function MentionMenu(props: {
    id: string;
    candidates: MentionCandidate[];
    onPick: (candidate: MentionCandidate) => void;
    onClose: () => void;
    /** Element to refocus on Escape when focus was inside the menu (the composer textarea). */
    focusOnClose?: React.RefObject<HTMLElement | null>;
}): React.ReactElement {
    const {id, candidates, onPick, onClose, focusOnClose} = props;
    const rootRef = useRef<HTMLDivElement>(null);

    useEffect(() => {
        const onPointerDown = (event: MouseEvent | TouchEvent) => {
            const target = event.target as Node | null;
            if (rootRef.current && target && !rootRef.current.contains(target)) {
                onClose();
            }
        };
        const onKeyDown = (event: KeyboardEvent) => {
            if (event.key === "Escape") {
                onClose();
                // The suggestions unmount with the menu; put the caret back in the composer
                // instead of dropping focus to <body> — but only when focus was inside the
                // menu, so Escape elsewhere cannot yank it away from the control in use.
                if (focusWithinElement(rootRef.current, document.activeElement)) {
                    focusOnClose?.current?.focus();
                }
            }
        };

        document.addEventListener("mousedown", onPointerDown);
        document.addEventListener("touchstart", onPointerDown, {passive: true});
        document.addEventListener("keydown", onKeyDown);
        return () => {
            document.removeEventListener("mousedown", onPointerDown);
            document.removeEventListener("touchstart", onPointerDown);
            document.removeEventListener("keydown", onKeyDown);
        };
    }, [onClose]);

    return (
        <div
            id={id}
            ref={rootRef}
            className="comment-composer__mention-menu"
            role="group"
            aria-label="Mention suggestions"
        >
            {candidates.map((candidate) => (
                <button
                    key={candidate.steamId}
                    type="button"
                    className="comment-composer__mention-option"
                    title={candidate.personaName}
                    onClick={() => onPick(candidate)}
                >
                    <Avatar src={candidate.avatar} name={candidate.personaName} size={20} className="comment-composer__mention-avatar"/>
                    <span>{candidate.personaName}</span>
                </button>
            ))}
        </div>
    );
}

type MentionSelection = {start: number; query: string};

type ComposerState = {
    /** True while the transient "Posted" confirmation is visible. */
    posted: boolean;
    bodyLength: number;
    mention: MentionSelection | null;
    mentionCandidates: MentionCandidate[];
    mentionRateLimited: boolean;
};

type ComposerAction =
    | {type: "bodyInput"; bodyLength: number; mention: MentionSelection | null}
    | {type: "insertionLength"; bodyLength: number}
    | {type: "mentionMenuClosed"}
    | {type: "postSucceeded"; bodyLength: number}
    | {type: "postedIndicatorExpired"}
    | {type: "mentionSearchSucceeded"; candidates: MentionCandidate[]}
    | {type: "mentionSearchRateLimited"};

const initialComposerState: ComposerState = {
    posted: false,
    bodyLength: 0,
    mention: null,
    mentionCandidates: [],
    mentionRateLimited: false,
};

/**
 * Single source of truth for the comment composer's related UI state.
 * Mirrors the previous per-slice useState transitions exactly.
 */
function composerReducer(state: ComposerState, action: ComposerAction): ComposerState {
    switch (action.type) {
        case "bodyInput":
            return {...state, bodyLength: action.bodyLength, mention: action.mention};
        case "insertionLength":
            return {...state, bodyLength: action.bodyLength};
        case "mentionMenuClosed":
            return {...state, mention: null, mentionCandidates: [], mentionRateLimited: false};
        case "postSucceeded":
            return {
                posted: true,
                bodyLength: action.bodyLength,
                mention: null,
                mentionCandidates: [],
                mentionRateLimited: false,
            };
        case "postedIndicatorExpired":
            return state.posted ? {...state, posted: false} : state;
        case "mentionSearchSucceeded":
            return {...state, mentionRateLimited: false, mentionCandidates: action.candidates};
        case "mentionSearchRateLimited":
            return {...state, mentionRateLimited: true, mentionCandidates: []};
    }
}

/**
 * Renders a form for submitting a comment associated with a game date.
 *
 * @param props - The game date and callbacks for successful or unauthorized submissions.
 */
function CommentComposer(props: {
    gameDate: string;
    games?: CommentGameRef[];
    onPosted: () => void | Promise<unknown>;
    onUnauthorized: () => void;
}): React.ReactElement {
    const {gameDate, games = [], onPosted, onUnauthorized} = props;
    const {isSignedIn, steamId} = useAuth();
    const formRef = useRef<HTMLFormElement>(null);
    const textareaRef = useRef<HTMLTextAreaElement>(null);
    const postedTimerRef = useRef<number | null>(null);
    const [composer, dispatch] = useReducer(composerReducer, initialComposerState);
    const [state, formAction] = useActionState(
        async (prev: CommentActionState, formData: FormData) => {
            const submittedBody = String(formData.get('body') ?? '');
            const next = await postCommentAction(prev, formData);
            if (next.ok) {
                // Do not discard text typed for the next comment while this post was pending,
                // and keep the counter/Post button consistent with the draft that survived.
                const draft = textareaRef.current?.value ?? submittedBody;
                const resetting = shouldResetComposer(draft, submittedBody);
                if (resetting) {
                    formRef.current?.reset();
                }
                if (postedTimerRef.current !== null) window.clearTimeout(postedTimerRef.current);
                dispatch({type: "postSucceeded", bodyLength: resetting ? 0 : draft.length});
                postedTimerRef.current = window.setTimeout(() => {
                    postedTimerRef.current = null;
                    dispatch({type: "postedIndicatorExpired"});
                }, 1500);
                void onPosted();
            }
            if (next.outcomeUnknown) {
                // Refresh so a comment that may have landed is visible before any re-submit.
                void onPosted();
            }
            if (next.unauthorized) {
                onUnauthorized();
            }
            return next;
        },
        initialActionState,
    );
    const remaining = MAX_BODY_LENGTH - composer.bodyLength;
    const mentionMenuId = useId();

    const debouncedMentionQuery = useDebouncedValue(composer.mention?.query ?? null, MENTION_DEBOUNCE_MS);
    const mentionQueryActive = isSignedIn === true && debouncedMentionQuery !== null
        && debouncedMentionQuery.trim().length >= MIN_MENTION_QUERY_LENGTH;

    // Clear the "Posted" indicator timer on unmount.
    useEffect(() => () => {
        if (postedTimerRef.current !== null) window.clearTimeout(postedTimerRef.current);
    }, []);

    useEffect(() => {
        if (!mentionQueryActive) return;
        let cancelled = false;
        const query = debouncedMentionQuery.trim();
        void searchMentionCandidates(query).then((candidates) => {
            if (cancelled) return;
            dispatch({
                type: "mentionSearchSucceeded",
                candidates: candidates.filter((candidate) => candidate.steamId !== steamId),
            });
        }).catch((error: unknown) => {
            if (cancelled) return;
            if (error instanceof MentionSearchRateLimitedError) {
                dispatch({type: "mentionSearchRateLimited"});
            }
        });
        return () => {
            cancelled = true;
        };
    }, [mentionQueryActive, debouncedMentionQuery, steamId]);

    const handleInsertGame = (game: CommentGameRef) => {
        const ta = textareaRef.current;
        if (!ta) return;
        const nextLength = insertGameReference(ta, game, MAX_BODY_LENGTH);
        if (nextLength !== null) dispatch({type: "insertionLength", bodyLength: nextLength});
    };

    const closeMentionMenu = () => {
        dispatch({type: "mentionMenuClosed"});
    };

    const handlePickMention = (candidate: MentionCandidate) => {
        const ta = textareaRef.current;
        if (ta) {
            const nextLength = insertMentionReference(ta, candidate, MAX_BODY_LENGTH);
            if (nextLength !== null) dispatch({type: "insertionLength", bodyLength: nextLength});
        }
        closeMentionMenu();
    };

    const handleBodyInput = (e: React.FormEvent<HTMLTextAreaElement>) => {
        const value = e.currentTarget.value;
        const caret = e.currentTarget.selectionStart ?? value.length;
        dispatch({type: "bodyInput", bodyLength: value.length, mention: detectMentionQuery(value, caret)});
    };

    // Derived: an inactive mention query hides stale candidates without an
    // extra effect-driven state reset.
    const visibleMentionCandidates = mentionQueryActive ? composer.mentionCandidates : [];
    const mentionOpen = isSignedIn === true && composer.mention !== null && visibleMentionCandidates.length > 0;

    return (
        <Form ref={formRef} className="comment-composer" action={formAction}>
            <input type="hidden" name="gameDate" value={gameDate}/>
            <label className="comment-composer__label" htmlFor={`day-comment-${gameDate}`}>
                Your comment
            </label>
            <div className="comment-composer__input-wrap">
                <textarea
                    ref={textareaRef}
                    id={`day-comment-${gameDate}`}
                    className="comment-composer__input"
                    name="body"
                    maxLength={MAX_BODY_LENGTH}
                    placeholder="Share your take on today's games… Type @ to mention someone."
                    required
                    aria-controls={mentionOpen ? mentionMenuId : undefined}
                    onInput={handleBodyInput}
                />
                {mentionOpen ? (
                    <MentionMenu
                        id={mentionMenuId}
                        candidates={visibleMentionCandidates}
                        onPick={handlePickMention}
                        onClose={closeMentionMenu}
                        focusOnClose={textareaRef}
                    />
                ) : (composer.mention !== null && composer.mentionRateLimited && (
                    <p className="comment-composer__mention-status" role="status">
                        Mention search is busy — try again in a moment.
                    </p>
                ))}
            </div>
            <div className="comment-composer__actions">
                {games.length > 0 && (
                    <GameLinkPicker games={games} onPick={handleInsertGame}/>
                )}
                <span
                    className={`comment-composer__count${remaining <= 40 ? " comment-composer__count--warn" : ""}`}
                    title="Characters remaining"
                    aria-live="polite"
                >
                    {remaining} chars left
                </span>
                <span className={`comment-composer__posted ${composer.posted ? "is-visible" : ""}`}>
                    Posted
                </span>
                <CommentSubmitButton disabled={composer.bodyLength === 0}/>
            </div>
            {state && !state.ok && state.error && (
                <p className="comment-composer__error" role="alert">{state.error}</p>
            )}
        </Form>
    );
}

/**
 * Displays comments and comment interactions for a game date.
 *
 * @param props - Component properties.
 * @param props.gameDate - The game date whose comments are displayed.
 * @param props.games - Today's picks for quick Steam-link chips in the composer.
 * @param props.readOnly - When true, shows the comment list only (no composer or react).
 * @param props.totalRounds - Total rounds for this day; with `latestRound`/`latest`/`results`,
 * used to hide comments from signed-in players until they finish the day (readOnly is exempt).
 * @returns The comments section, or `null` when no game date is provided, or when a signed-in
 * player has not yet completed all rounds for this day.
 */
export default function DayComments(props: {
    gameDate?: string;
    games?: CommentGameRef[];
    readOnly?: boolean;
    totalRounds?: number;
    latestRound?: number;
    latest?: RoundResult;
    results?: Record<number, RoundResult>;
}): React.ReactElement | null {
    const {gameDate, games, readOnly = false, totalRounds, latestRound, latest, results} = props;
    const {isSignedIn, steamId, refreshAuth} = useAuth();
    const canModerate = isSignedIn === true && steamId === COMMENT_MODERATOR_STEAM_ID;
    const [archivingId, setArchivingId] = useState<number | null>(null);
    const [archiveError, setArchiveError] = useState<{commentId: number; message: string} | null>(null);
    const [confirmArchiveId, setConfirmArchiveId] = useState<number | null>(null);
    const [openPickerCommentId, setOpenPickerCommentId] = useState<number | null>(null);

    const swrKey = gameDate ? commentsUrl(gameDate) : null;
    const {data, error: loadError, isLoading, mutate} = useSWR<DayComment[]>(
        swrKey,
        () => fetchComments(gameDate as string),
        readOnly && !canModerate
            ? {
                revalidateOnFocus: false,
                revalidateOnReconnect: false,
                revalidateIfStale: false,
            }
            : {revalidateOnFocus: false},
    );

    const handlePosted = () => {
        void mutate();
    };

    const handleUnauthorized = () => {
        refreshAuth();
    };

    const handleArchive = async (commentId: number) => {
        if (archivingId !== null) return;
        setArchivingId(commentId);
        setArchiveError(null);
        try {
            await archiveComment(commentId);
            await mutate();
        } catch (e) {
            const message = e instanceof Error ? e.message : "";
            if (message === "unauthorized") {
                refreshAuth();
            } else {
                setArchiveError({
                    commentId,
                    message: message || "Could not archive the comment. Please try again.",
                });
            }
        }
        setArchivingId(null);
    };

    const confirmArchive = () => {
        if (confirmArchiveId === null) return;
        const id = confirmArchiveId;
        setConfirmArchiveId(null);
        void handleArchive(id);
    };

    if (!gameDate) return null;

    // Comments unlock for signed-in players only once they've finished every
    // round for this day. Only the pick-validated map counts: falling back to raw
    // localStorage would let results for a regenerated day's old picks unlock it.
    // Readonly (archive) views and anonymous visitors are exempt from this gate.
    if (!readOnly && isSignedIn === true && totalRounds !== undefined && latestRound !== undefined && latest) {
        if (!isDayComplete(results, totalRounds)) return null;
    }

    const commentCount = data?.length ?? 0;
    const canReact = !readOnly && isSignedIn === true;

    return (
        <section className="day-comments" aria-label="Day comments">
            <div className="day-comments__header">
                <h3 className="day-comments__title">Comments</h3>
                {commentCount > 0 && (
                    <span className="day-comments__count" aria-label={`${commentCount} comments`}>
                        {commentCount}
                    </span>
                )}
            </div>

            {isLoading && <p className="day-comments__status">Loading comments…</p>}
            {loadError && <p className="day-comments__status">Could not load comments.</p>}
            {!isLoading && !loadError && commentCount === 0 && (
                <p className="day-comments__empty">
                    {readOnly
                        ? "No comments for this day."
                        : "No comments yet. Be the first to share a take — strong reactions can earn a Player Spotlight."}
                </p>
            )}

            {data && data.length > 0 && (
                <ul className={`day-comments__list${openPickerCommentId !== null ? " day-comments__list--picker-open" : ""}`}>
                    {data.map((comment) => {
                        const author = comment.author;
                        const displayName = author.personaName || author.steamId;
                        const relative = comment.createdAt ? formatRelativeTime(comment.createdAt) : "";
                        return (
                            <li
                                key={comment.id}
                                className={`day-comments__item${openPickerCommentId === comment.id ? " day-comments__item--picker-open" : ""}`}
                            >
                                <CommentAvatar
                                    steamId={author.steamId}
                                    personaName={displayName}
                                    avatar={author.avatar}
                                />
                                <div className="day-comments__body">
                                    <div className="day-comments__top">
                                        <div className="day-comments__meta">
                                            <Link
                                                href={`/profile/${author.steamId}`}
                                                className="day-comments__author"
                                            >
                                                {displayName}
                                            </Link>
                                            {relative && (
                                                <time
                                                    className="day-comments__time"
                                                    dateTime={comment.createdAt ?? undefined}
                                                    title={comment.createdAt ?? undefined}
                                                >
                                                    {relative}
                                                </time>
                                            )}
                                            {canModerate && (
                                                <button
                                                    type="button"
                                                    className="day-comments__archive"
                                                    title="Archive comment"
                                                    aria-label="Archive comment"
                                                    disabled={archivingId !== null}
                                                    onClick={() => setConfirmArchiveId(comment.id)}
                                                >
                                                    <ArchiveIcon size={14} weight="regular" aria-hidden="true"/>
                                                    <span>{archivingId === comment.id ? "…" : "Archive"}</span>
                                                </button>
                                            )}
                                            {archiveError?.commentId === comment.id && (
                                                <p className="day-comments__archive-error" role="alert">
                                                    {archiveError.message}
                                                </p>
                                            )}
                                        </div>
                                        <ReactionBar
                                            commentId={comment.id}
                                            reactions={comment.reactions}
                                            canReact={canReact}
                                            readOnly={readOnly}
                                            onToggled={handlePosted}
                                            onUnauthorized={handleUnauthorized}
                                            open={openPickerCommentId === comment.id}
                                            onPickerOpenChange={(isOpen) => {
                                                setOpenPickerCommentId((prev) => nextOpenPickerId(prev, comment.id, isOpen));
                                            }}
                                        />
                                    </div>
                                    <p className="day-comments__text">
                                        <CommentBodyText body={comment.body}/>
                                    </p>
                                </div>
                            </li>
                        );
                    })}
                </ul>
            )}

            {!readOnly && (isSignedIn === true ? (
                <CommentComposer
                    gameDate={gameDate}
                    games={games}
                    onPosted={handlePosted}
                    onUnauthorized={handleUnauthorized}
                />
            ) : (
                <p className="day-comments__signin">
                    <button
                        type="button"
                        className="btn-link"
                        onClick={() => {
                            startSteamLogin();
                        }}
                    >
                        Sign in with Steam
                    </button>
                    {" "}to leave a comment or react.
                </p>
            ))}

            <ConfirmModal
                isOpen={confirmArchiveId !== null}
                title="Archive this comment?"
                message="The comment will be hidden from everyone. This can't be undone from here."
                confirmLabel="Archive"
                cancelLabel="Cancel"
                onConfirm={confirmArchive}
                onCancel={() => setConfirmArchiveId(null)}
            />
        </section>
    );
}
