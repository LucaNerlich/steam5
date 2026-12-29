// @vitest-environment happy-dom
// The Escape-refocus wiring runs in effects against a live document, so this file
// needs a DOM; the static-markup tests here are env-agnostic and run under it too.
// (Vitest 4 removed `environmentMatchGlobs`, so the per-file docblock is the hook.)
import React, {act, type ReactNode} from 'react';
import {createRoot} from 'react-dom/client';
import {describe, expect, it, vi} from 'vitest';
import {renderToStaticMarkup} from 'react-dom/server';
import ReactionBar from './ReactionBar';
import type {CommentReactionDto} from '@/lib/comments';

function reaction(overrides: Partial<CommentReactionDto> = {}): CommentReactionDto {
    return {
        reactionType: 'THUMBS_UP',
        count: 2,
        reactedByViewer: false,
        reactors: ['Alice', 'Bob'],
        ...overrides,
    };
}

type Props = React.ComponentProps<typeof ReactionBar>;

function renderBar(overrides: Partial<Props> = {}): string {
    return renderToStaticMarkup(
        <ReactionBar commentId={1} reactions={[reaction()]} canReact={false} onToggled={() => {}} {...overrides}/>,
    );
}

describe('ReactionBar reactor tooltip', () => {
    it('sets the title on the read-only chip to the joined reactor names', () => {
        expect(renderBar({readOnly: true})).toContain('title="Alice, Bob"');
    });

    it('appends an overflow note when count exceeds the returned reactor names', () => {
        expect(renderBar({readOnly: true, reactions: [reaction({count: 5, reactors: ['Alice', 'Bob']})]}))
            .toContain('title="Alice, Bob and 3 more"');
    });

    it('omits the title attribute on the read-only chip when there are no resolved reactor names', () => {
        expect(renderBar({readOnly: true, reactions: [reaction({reactors: []})]})).not.toContain('title=');
    });

    it('combines reactor names with the action hint in the interactive chip title', () => {
        expect(renderBar({canReact: true})).toContain('title="Add reaction — Alice, Bob"');
    });

    it('appends the overflow note to the interactive chip title too', () => {
        const html = renderBar({canReact: true, reactions: [reaction({count: 4, reactedByViewer: true, reactors: ['Alice', 'Bob']})]});
        expect(html).toContain('title="Remove reaction — Alice, Bob and 2 more"');
    });

    it('falls back to only the action hint on the interactive chip when there are no reactor names', () => {
        expect(renderBar({reactions: [reaction({reactors: []})]})).toContain('title="Sign in to react"');
    });

    it('keeps the action hint available through aria-label on the interactive chip, alongside reactor names', () => {
        expect(renderBar()).toContain('aria-label="👍 reaction, 2 (sign in to react) — Alice, Bob"');
    });

    it('omits the reactor-name suffix from aria-label on the interactive chip when there are none', () => {
        expect(renderBar({reactions: [reaction({reactors: []})]}))
            .toContain('aria-label="👍 reaction, 2 (sign in to react)"');
    });

    it('exposes reactor names through aria-label on the read-only chip too, since native title tooltips are not reliably announced by screen readers or shown on touch', () => {
        const html = renderBar({readOnly: true, reactions: [reaction({count: 5, reactors: ['Alice', 'Bob']})]});
        // A generic span cannot carry a name, so the label was dropped until role="img".
        expect(html).toContain('role="img"');
        expect(html).toContain('aria-label="👍 reaction, 5 — Alice, Bob and 3 more"');
    });
});

(globalThis as {IS_REACT_ACT_ENVIRONMENT?: boolean}).IS_REACT_ACT_ENVIRONMENT = true;

async function mount(node: ReactNode) {
    const container = document.createElement('div');
    document.body.appendChild(container);
    const root = createRoot(container);
    await act(async () => root.render(node));
    return {
        container,
        cleanup: async () => {
            await act(async () => root.unmount());
            container.remove();
        },
    };
}

function stubFetch(status: number, body: unknown) {
    vi.stubGlobal('fetch', vi.fn(async () => new Response(JSON.stringify(body), {
        status, headers: {'content-type': 'application/json'},
    })));
}

describe('ReactionBar Escape refocus', () => {
    it('puts focus back on the trigger when Escape is pressed inside the open picker', async () => {
        const {container, cleanup} = await mount(
            <ReactionBar commentId={1} reactions={[]} canReact={true} onToggled={() => {}} open={true} onPickerOpenChange={() => {}}/>,
        );
        try {
            const option = container.querySelector<HTMLButtonElement>('[role="menuitemcheckbox"]');
            const trigger = container.querySelector<HTMLButtonElement>('button[aria-haspopup="menu"]');
            if (!option || !trigger) throw new Error('reaction picker did not render');

            const options = [...container.querySelectorAll('[role="menuitemcheckbox"]')];
            expect(options).toHaveLength(4);
            for (const item of options) {
                expect(item.getAttribute('aria-label')).toBeTruthy();
            }

            option.focus();
            expect(document.activeElement).toBe(option);

            await act(async () => {
                document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}));
            });

            expect(document.activeElement).toBe(trigger);
        } finally {
            await cleanup();
        }
    });
});

describe('ReactionBar success refocus', () => {
    it('puts focus back on the trigger after a successful toggle closes the picker', async () => {
        // The focused option unmounts with the picker; without the deferred restore focus
        // falls to <body> and the next Tab restarts at the top of the page.
        stubFetch(200, {});
        function Harness() {
            const [open, setOpen] = React.useState(true);
            return (
                <ReactionBar
                    commentId={1} reactions={[]} canReact={true} onToggled={async () => {}}
                    open={open} onPickerOpenChange={setOpen}
                />
            );
        }
        const {container, cleanup} = await mount(<Harness/>);
        try {
            const trigger = container.querySelector('.reaction-bar__trigger') as HTMLButtonElement;
            const option = container.querySelector('[role="menu"] button') as HTMLButtonElement;
            await act(async () => option.focus());
            await act(async () => { option.click(); });

            expect(document.activeElement).toBe(trigger);
        } finally {
            await cleanup();
            vi.unstubAllGlobals();
        }
    });
});

describe('ReactionBar error surface', () => {
    it('surfaces a rate-limited toggle instead of swallowing it', async () => {
        stubFetch(429, {error: 'rate_limit_exceeded'});
        const {container, cleanup} = await mount(
            <ReactionBar commentId={1} reactions={[]} canReact={true} onToggled={() => {}} open={true} onPickerOpenChange={() => {}}/>,
        );
        try {
            const option = container.querySelector<HTMLButtonElement>('[role="menuitemcheckbox"]');
            if (!option) throw new Error('reaction picker did not render');

            await act(async () => { option.click(); });

            expect(container.querySelector('[role="alert"]')?.textContent).toContain('Too many reactions');
        } finally {
            await cleanup();
            vi.unstubAllGlobals();
        }
    });
});
