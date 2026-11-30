// @vitest-environment happy-dom
import {act} from 'react';
import {createRoot} from 'react-dom/client';
import {afterEach, beforeEach, describe, expect, it, vi} from 'vitest';
import ConfirmModal from './ConfirmModal';

describe('ConfirmModal focus', () => {
    beforeEach(() => {
        (globalThis as {IS_REACT_ACT_ENVIRONMENT?: boolean}).IS_REACT_ACT_ENVIRONMENT = true;
    });

    afterEach(() => {
        vi.restoreAllMocks();
    });

    it('focuses Cancel after showModal so Enter cannot confirm', async () => {
        // showModal() focuses the first focusable element, which is the destructive Confirm
        // button; removing the explicit focus() call restores that default.
        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        try {
            await act(async () => root.render(
                <ConfirmModal
                    isOpen={true}
                    title="Archive this day?"
                    onConfirm={() => undefined}
                    onCancel={() => undefined}
                />,
            ));

            const cancel = [...container.querySelectorAll('button')]
                .find((button) => button.textContent === 'Cancel') as HTMLButtonElement;
            expect(cancel).toBeDefined();
            expect(document.activeElement).toBe(cancel);
        } finally {
            await act(async () => root.unmount());
            container.remove();
        }
    });
});
