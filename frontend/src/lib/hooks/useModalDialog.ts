"use client";

import {useEffect, useEffectEvent, useRef, type RefObject, type SyntheticEvent} from "react";
import {isBackdropClick} from "@/lib/backdropClick";

/**
 * Shared native <dialog> lifecycle: showModal on open, backdrop click and
 * Escape handling, optional initial focus, and close on unmount.
 */
export function useModalDialog<T extends HTMLElement = HTMLElement>({
    isOpen,
    onBackdrop,
    onEscape,
    initialFocusRef,
}: {
    isOpen: boolean;
    onBackdrop: () => void;
    onEscape: () => void;
    initialFocusRef?: RefObject<T | null>;
}): {
    dialogRef: RefObject<HTMLDialogElement | null>;
    contentRef: RefObject<HTMLDivElement | null>;
    handleCancel: (event: SyntheticEvent<HTMLDialogElement>) => void;
} {
    const dialogRef = useRef<HTMLDialogElement | null>(null);
    const contentRef = useRef<HTMLDivElement | null>(null);

    // Clicks on ::backdrop target the <dialog> element itself; attached in the
    // effect so the non-interactive <dialog> keeps no JSX interaction handler.
    const handleBackdropClick = useEffectEvent((event: MouseEvent) => {
        if (isBackdropClick(event.target, dialogRef.current, contentRef.current)) {
            onBackdrop();
        }
    });

    useEffect(() => {
        if (!isOpen) return;

        const dialog = dialogRef.current;
        if (!dialog) return;

        dialog.showModal();
        initialFocusRef?.current?.focus();
        dialog.addEventListener("click", handleBackdropClick);

        return () => {
            dialog.removeEventListener("click", handleBackdropClick);
            dialog.close();
        };
    }, [isOpen]);

    return {
        dialogRef,
        contentRef,
        handleCancel: (event) => {
            // Escape: keep the parent as the single source of truth for open state.
            event.preventDefault();
            onEscape();
        },
    };
}
