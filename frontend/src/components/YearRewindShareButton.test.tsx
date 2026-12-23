// @vitest-environment happy-dom
import {afterEach, describe, expect, it, vi} from 'vitest';
import {act} from 'react';
import {createRoot} from 'react-dom/client';
import YearRewindShareButton from './YearRewindShareButton';

function mount() {
    const container = document.createElement('div');
    document.body.appendChild(container);
    const root = createRoot(container);
    act(() => {
        root.render(<YearRewindShareButton path="/rewind/2026" />);
    });
    return {container, root, button: container.querySelector('button')!};
}

afterEach(() => {
    document.body.innerHTML = '';
    vi.restoreAllMocks();
});

describe('YearRewindShareButton', () => {
    it('leaves the clipboard untouched when the share sheet is cancelled', async () => {
        const share = vi.fn().mockRejectedValue(Object.assign(new Error('cancelled'), {name: 'AbortError'}));
        const writeText = vi.fn().mockResolvedValue(undefined);
        Object.defineProperty(navigator, 'share', {configurable: true, value: share});
        Object.defineProperty(navigator, 'clipboard', {configurable: true, value: {writeText}});
        const {container, root, button} = mount();

        await act(async () => {
            button.click();
            await Promise.resolve();
        });

        expect(share).toHaveBeenCalledTimes(1);
        expect(writeText).not.toHaveBeenCalled();
        expect(container.textContent).not.toContain('Link copied');
        act(() => root.unmount());
    });

    it('falls back to the clipboard once when native share is unavailable', async () => {
        Object.defineProperty(navigator, 'share', {configurable: true, value: undefined});
        const writeText = vi.fn().mockResolvedValue(undefined);
        Object.defineProperty(navigator, 'clipboard', {configurable: true, value: {writeText}});
        const {container, root, button} = mount();

        await act(async () => {
            button.click();
            await Promise.resolve();
        });

        expect(writeText).toHaveBeenCalledTimes(1);
        expect(container.textContent).toContain('Link copied');
        act(() => root.unmount());
    });

    it('reports Copy failed once when the clipboard write is denied', async () => {
        Object.defineProperty(navigator, 'share', {configurable: true, value: undefined});
        const writeText = vi.fn().mockRejectedValue(new Error('denied'));
        Object.defineProperty(navigator, 'clipboard', {configurable: true, value: {writeText}});
        const {container, root, button} = mount();

        await act(async () => {
            button.click();
            await Promise.resolve();
        });

        expect(writeText).toHaveBeenCalledTimes(1);
        expect(container.textContent).toContain('Copy failed');
        act(() => root.unmount());
    });

    it('falls back to the clipboard when native share fails for a non-cancel reason', async () => {
        const share = vi.fn().mockRejectedValue(new Error('not allowed'));
        const writeText = vi.fn().mockResolvedValue(undefined);
        Object.defineProperty(navigator, 'share', {configurable: true, value: share});
        Object.defineProperty(navigator, 'clipboard', {configurable: true, value: {writeText}});
        const {container, root, button} = mount();

        await act(async () => {
            button.click();
            await Promise.resolve();
        });

        expect(share).toHaveBeenCalledTimes(1);
        expect(writeText).toHaveBeenCalledTimes(1);
        expect(container.textContent).toContain('Link copied');
        act(() => root.unmount());
    });
});
