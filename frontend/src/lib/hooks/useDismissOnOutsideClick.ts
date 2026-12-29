"use client";

import {useEffect, useEffectEvent, type RefObject} from "react";
import {focusWithinElement} from "@/lib/focusGuards";

/**
 * Closes a popup on outside pointer-down or Escape. On Escape from inside the
 * popup, restores focus to the return target after the popup unmounts.
 */
export function useDismissOnOutsideClick<T extends HTMLElement, R extends HTMLElement = HTMLElement>({
    active = true,
    onDismiss,
    rootRef,
    returnFocusRef,
}: {
    active?: boolean;
    onDismiss: () => void;
    rootRef: RefObject<T | null>;
    returnFocusRef?: RefObject<R | null>;
}): void {
    const dismiss = useEffectEvent(onDismiss);

    useEffect(() => {
        if (!active) return;

        const onPointerDown = (event: MouseEvent | TouchEvent) => {
            const target = event.target as Node | null;
            if (rootRef.current && target && !rootRef.current.contains(target)) {
                dismiss();
            }
        };
        const onKeyDown = (event: KeyboardEvent) => {
            if (event.key !== "Escape") return;
            dismiss();
            if (focusWithinElement(rootRef.current, document.activeElement)) {
                returnFocusRef?.current?.focus();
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
    }, [active]);
}
