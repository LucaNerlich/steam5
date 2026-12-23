// @vitest-environment happy-dom
// GameLinkPicker restores focus from a document-level Escape handler in an effect,
// so this file runs with a DOM (Vitest 4 removed `environmentMatchGlobs`; the
// per-file docblock is the supported hook). The other tests here are env-agnostic.
import type {ReactNode} from 'react';
import {act} from 'react';
import {createRoot} from 'react-dom/client';
import {describe, expect, it, vi} from 'vitest';
import {renderToStaticMarkup} from 'react-dom/server';

// Avoid pulling in Next's App Router context / request-scoped APIs for a plain
// string-matching render test — mirrors the mocking approach used by actions.test.ts.
vi.mock('next/headers', () => ({
    cookies: async () => ({get: () => undefined}),
}));
vi.mock('next/link', () => ({
    default: ({href, className, children}: {href: string; className?: string; children?: ReactNode}) => (
        <a href={href} className={className}>{children}</a>
    ),
}));

import {CommentBodyText, GameLinkPicker, MentionMenu, insertGameReference, insertMentionIntoBody, insertMentionReference, isDayComplete, shouldResetComposer} from './DayComments';

function render(body: string): string {
    return renderToStaticMarkup(<CommentBodyText body={body}/>);
}

describe('CommentBodyText mentions', () => {
    it('renders a mention token as a link to the profile page', () => {
        const html = render('Hey [@Alice](mention:76500000000000001), nice guess!');

        expect(html).toContain('href="/profile/76500000000000001"');
        expect(html).toContain('@Alice');
    });

    it('preserves surrounding plain text around a mention', () => {
        const html = render('Hey [@Alice](mention:76500000000000001), nice guess!');

        expect(html).toContain('Hey ');
        expect(html).toContain(', nice guess!');
    });

    it('strips brackets from the mention label for defense in depth', () => {
        // The label capture group allows '[' (only ']' terminates it), so a stray
        // '[' can still reach sanitizeMentionLabel, which strips it before rendering.
        const html = render('cc [@Al[ice](mention:76500000000000001)');

        expect(html).not.toContain('Al[ice');
        expect(html).toContain('@Alice');
    });

    it('renders plain text with no links when there are no tokens', () => {
        const html = render('just a normal comment, no refs here');

        expect(html).not.toContain('<a');
        expect(html).toContain('just a normal comment, no refs here');
    });

    it('leaves a mention with a non-numeric steamId unlinked instead of rendering it as an href', () => {
        const html = render('sketchy [@Alice](mention:../) mention');

        expect(html).not.toContain('href="/profile/../"');
        expect(html).not.toContain('<a');
        expect(html).toContain('[@Alice](mention:../)');
    });

    it('renders both a game link and a mention together in caret order', () => {
        const html = render(
            'ping [@Alice](mention:76500000000000001) about [Half-Life 2](https://store.steampowered.com/app/220)',
        );

        expect(html).toContain('href="/profile/76500000000000001"');
        expect(html).toContain('href="https://store.steampowered.com/app/220"');
        const mentionIndex = html.indexOf('/profile/76500000000000001');
        const gameIndex = html.indexOf('/app/220');
        expect(mentionIndex).toBeGreaterThan(-1);
        expect(gameIndex).toBeGreaterThan(mentionIndex);
    });
});

describe('isDayComplete', () => {
    it('stays closed when there is no pick-validated map', () => {
        // Stale localStorage keys are not a completion source after a picks regeneration.
        expect(isDayComplete(undefined, 5)).toBe(false);
    });

    it('requires every round in the validated map', () => {
        const result = {appId: 1, selectedLabel: '1-10', actualBucket: '1-10', totalReviews: 5, correct: true};
        expect(isDayComplete({1: result, 2: result, 3: result, 4: result}, 5)).toBe(false);
        expect(isDayComplete({1: result, 2: result, 3: result, 4: result, 5: result}, 5)).toBe(true);
    });
});

describe('shouldResetComposer', () => {
    it('resets only when the textarea still holds the submitted body', () => {
        expect(shouldResetComposer('posted body', 'posted body')).toBe(true);
        expect(shouldResetComposer('next draft', 'posted body')).toBe(false);
    });
});

describe('insertMentionIntoBody', () => {
    const snippet = '[@Alice](mention:7)';

    it('replaces the token that ends at the caret and moves the caret after it', () => {
        const result = insertMentionIntoBody('hello @al', 9, snippet, 1000);

        expect(result).toEqual({value: `hello ${snippet}`, caret: `hello ${snippet}`.length});
    });

    it('closes the menu without inserting when the caret moved left of the token', () => {
        // Home/End and arrow keys move the caret without firing an input event; using the
        // menu's stored token start here duplicated the text between caret and token.
        expect(insertMentionIntoBody('hello @al', 0, snippet, 1000)).toBeNull();
    });

    it('closes the menu without inserting when the caret moved right past the token', () => {
        expect(insertMentionIntoBody('hi @al there', 12, snippet, 1000)).toBeNull();
    });

    it('consumes the rest of the token when the caret sits inside it', () => {
        // Picking a suggestion after ArrowLeft left the tail of the typed name behind:
        // "hi @ali" with the caret after "@al" became "hi [@Alice](...) li".
        const result = insertMentionIntoBody('hi @ali', 5, snippet, 1000);

        expect(result).toEqual({value: `hi ${snippet}`, caret: `hi ${snippet}`.length});
    });

    it('leaves the text that follows the token intact', () => {
        const result = insertMentionIntoBody('hi @al and more', 6, snippet, 1000);

        expect(result).toEqual({
            value: `hi ${snippet} and more`,
            caret: `hi ${snippet}`.length,
        });
    });

    it('keeps trailing punctuation attached and still separates a following word', () => {
        const beforeComma = insertMentionIntoBody('hi @al, see', 6, snippet, 1000);
        expect(beforeComma).toEqual({
            value: `hi ${snippet}, see`,
            caret: `hi ${snippet}`.length,
        });

        const beforeWord = insertMentionIntoBody('hi @al and more', 6, snippet, 1000);
        expect(beforeWord?.value).toBe(`hi ${snippet} and more`);
    });

    it('refuses an insertion that would exceed the body limit', () => {
        expect(insertMentionIntoBody('hi @al', 6, snippet, 3)).toBeNull();
    });
});

describe('insertGameReference', () => {
    const game = {appId: 730, name: 'Counter-Strike 2'};
    const snippet = '[Counter-Strike 2](https://store.steampowered.com/app/730)';

    function stubTextarea(value: string, selectionStart: number) {
        const focus = vi.fn();
        const setSelectionRange = vi.fn();
        const ta = {
            value, selectionStart, selectionEnd: selectionStart, focus, setSelectionRange,
        } as unknown as HTMLTextAreaElement;
        return {ta, focus, setSelectionRange};
    }

    it('keeps trailing punctuation attached and separates a following word', () => {
        const comma = stubTextarea('hi , see', 3);
        insertGameReference(comma.ta, game, 1000);
        expect(comma.ta.value).toBe(`hi ${snippet}, see`);
        expect(comma.setSelectionRange).toHaveBeenCalledWith(`hi ${snippet}`.length, `hi ${snippet}`.length);

        const word = stubTextarea('hi  there', 3);
        insertGameReference(word.ta, game, 1000);
        expect(word.ta.value).toBe(`hi ${snippet} there`);
    });
});

describe('insertMentionReference', () => {
    // Drives the real call path (menu pick reads the caret from the live textarea)
    // with a plain stub object — the vitest env has no DOM. For value 'hello @al'
    // the token's '@' sits at index 6, so a caret read from the stale stored token
    // start (6) differs from both live carets used below and would fail these tests.
    const candidate = {steamId: '7', personaName: 'Alice'};
    const snippet = '[@Alice](mention:7)';

    function stubTextarea(value: string, selectionStart: number) {
        const focus = vi.fn();
        const setSelectionRange = vi.fn();
        const ta = {value, selectionStart, focus, setSelectionRange} as unknown as HTMLTextAreaElement;
        return {ta, focus, setSelectionRange};
    }

    it('closes the menu without inserting when the live caret is left of the token', () => {
        //selectionStart 0 is left of the '@' at index 6: a caret taken from the stale
        // stored token start (6) would insert here and mutate the value instead.
        const {ta, focus, setSelectionRange} = stubTextarea('hello @al', 0);

        expect(insertMentionReference(ta, candidate, 1000)).toBeNull();
        expect(ta.value).toBe('hello @al');
        expect(focus).not.toHaveBeenCalled();
        expect(setSelectionRange).not.toHaveBeenCalled();
    });

    it('inserts the reference at the live caret and returns the new length', () => {
        // selectionStart 9 is the token end: insertion replaces exactly the token.
        // A caret taken from the stale token start (6) would leave '@al' behind and
        // return the longer length of `hello ${snippet} @al`.
        const {ta, focus, setSelectionRange} = stubTextarea('hello @al', 9);

        expect(insertMentionReference(ta, candidate, 1000)).toBe(`hello ${snippet}`.length);
        expect(ta.value).toBe(`hello ${snippet}`);
        expect(focus).toHaveBeenCalled();
        expect(setSelectionRange).toHaveBeenCalledWith(`hello ${snippet}`.length, `hello ${snippet}`.length);
    });
});

describe('GameLinkPicker Escape refocus', () => {
    // React 19's act() only drives effects when the test environment is declared.
    (globalThis as {IS_REACT_ACT_ENVIRONMENT?: boolean}).IS_REACT_ACT_ENVIRONMENT = true;

    it('puts focus back on the trigger when Escape is pressed inside the open menu', async () => {
        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        try {
            await act(async () => {
                root.render(
                    <GameLinkPicker
                        games={[{appId: 220, name: 'Half-Life 2'}]}
                        onPick={() => {}}
                    />,
                );
            });

            const trigger = container.querySelector<HTMLButtonElement>('button[aria-haspopup="menu"]');
            if (!trigger) throw new Error('game link trigger did not render');

            await act(async () => {
                trigger.click();
            });

            const option = container.querySelector<HTMLButtonElement>('[role="menuitem"]');
            if (!option) throw new Error('game link menu did not open');

            option.focus();
            expect(document.activeElement).toBe(option);

            await act(async () => {
                document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}));
            });

            expect(document.activeElement).toBe(trigger);
        } finally {
            await act(async () => root.unmount());
            container.remove();
        }
    });
});

describe('MentionMenu Escape refocus', () => {
    (globalThis as {IS_REACT_ACT_ENVIRONMENT?: boolean}).IS_REACT_ACT_ENVIRONMENT = true;

    const candidate = {steamId: 'u1', personaName: 'Alice', avatar: null};

    it('refocuses the composer on Escape from inside, but not from outside', async () => {
        const composer = document.createElement('textarea');
        document.body.appendChild(composer);
        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        try {
            await act(async () => root.render(
                <MentionMenu
                    id="mention-menu"
                    candidates={[candidate]}
                    onPick={() => {}}
                    onClose={() => {}}
                    focusOnClose={{current: composer}}
                />,
            ));

            const option = container.querySelector<HTMLButtonElement>('.comment-composer__mention-option');
            if (!option) throw new Error('mention menu did not render');

            // Escape while focus is elsewhere must not yank it into the composer.
            composer.blur();
            await act(async () => {
                document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}));
            });
            expect(document.activeElement).not.toBe(composer);

            // Escape from inside the menu restores the composer.
            await act(async () => option.focus());
            await act(async () => {
                document.dispatchEvent(new KeyboardEvent('keydown', {key: 'Escape', bubbles: true}));
            });
            expect(document.activeElement).toBe(composer);
        } finally {
            await act(async () => root.unmount());
            container.remove();
            composer.remove();
        }
    });
});
