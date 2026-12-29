"use client";

import React, {useRef} from "react";
import {useModalDialog} from "@/lib/hooks/useModalDialog";
import "@/styles/components/confirmModal.css";

type ConfirmModalProps = {
    isOpen: boolean;
    title: string;
    message?: string;
    confirmLabel?: string;
    cancelLabel?: string;
    onConfirm: () => void;
    onCancel: () => void;
};

/**
 * Generic accessible confirm/cancel dialog built on the native <dialog>
 * element (showModal provides focus trap, Escape handling, and scroll
 * lock). The parent still owns open state via `isOpen`.
 */
export default function ConfirmModal({
    isOpen,
    title,
    message,
    confirmLabel = "Confirm",
    cancelLabel = "Cancel",
    onConfirm,
    onCancel,
}: Readonly<ConfirmModalProps>): React.ReactElement | null {
    const cancelRef = useRef<HTMLButtonElement | null>(null);
    const {dialogRef, contentRef, handleCancel} = useModalDialog({
        isOpen,
        onBackdrop: onCancel,
        onEscape: onCancel,
        initialFocusRef: cancelRef,
    });

    if (!isOpen) return null;

    return (
        <dialog
            ref={dialogRef}
            className="confirm-modal__card"
            aria-labelledby="confirm-modal-title"
            onCancel={handleCancel}
        >
            <div ref={contentRef} className="confirm-modal__body">
            <h2 id="confirm-modal-title">{title}</h2>
            {message && <p className="text-muted">{message}</p>}
            <div className="confirm-modal__actions">
                <button type="button" className="btn-cta" onClick={onConfirm}>
                    {confirmLabel}
                </button>
                {/* Focused explicitly in the showModal effect: an accidental Enter must
                    cancel, not confirm (WAI-ARIA guidance for confirmation dialogs). */}
                <button ref={cancelRef} type="button" className="btn-ghost" onClick={onCancel}>
                    {cancelLabel}
                </button>
            </div>
            </div>
        </dialog>
    );
}
