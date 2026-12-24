// @vitest-environment happy-dom
import {afterEach, describe, expect, it, vi} from 'vitest';
import {act} from 'react';
import {createRoot} from 'react-dom/client';
import useAuthWarningGate from './useAuthWarningGate';

vi.mock('@/lib/steamLogin', () => ({startSteamLogin: vi.fn()}));
vi.mock('@/lib/authGuard', () => ({
    resolveLiveSignedIn: () => false,
    shouldWarnBeforeSubmit: () => true,
}));
vi.mock('./warningPreference', () => ({
    dismissAuthWarning: vi.fn(),
    hasDismissedAuthWarning: () => true,
}));

describe('useAuthWarningGate deferred submit', () => {
    afterEach(() => {
        document.body.innerHTML = '';
        vi.clearAllMocks();
    });

    it('submits through the closure captured when the modal opened', async () => {
        let gate!: ReturnType<typeof useAuthWarningGate>;
        function Harness({submit}: {submit: (data: FormData) => void}) {
            gate = useAuthWarningGate(false, () => {}, submit);
            return null;
        }

        const firstSubmit = vi.fn();
        const secondSubmit = vi.fn();
        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        act(() => {
            root.render(<Harness submit={firstSubmit} />);
        });

        const data = new FormData();
        data.append('appId', 'round-1');
        await act(async () => {
            await gate.handleAuthGuardedSubmit(data);
        });
        expect(gate.showAuthWarning).toBe(true);

        // The player navigates to another round while the modal is open, so the hook
        // receives a new submit closure whose round identity differs.
        act(() => {
            root.render(<Harness submit={secondSubmit} />);
        });
        act(() => {
            gate.handleSkip('button');
        });

        expect(firstSubmit).toHaveBeenCalledTimes(1);
        expect(secondSubmit).not.toHaveBeenCalled();
        expect(firstSubmit.mock.calls[0][0].get('appId')).toBe('round-1');
        act(() => root.unmount());
    });
});
