// @vitest-environment happy-dom
import {act} from 'react';
import {createRoot} from 'react-dom/client';
import {afterEach, describe, expect, it, vi} from 'vitest';
import GameInfoVideos from './GameInfoVideos';

// Fancybox's bind() is the only way into the attach/detach handlers; capture them.
const handlers: Record<string, (...args: never[]) => void> = {};
vi.mock('@fancyapps/ui', () => ({
    Fancybox: {
        bind: (_selector: string, options: {on: Record<string, (...args: never[]) => void>}) => {
            Object.assign(handlers, options.on);
        },
        unbind: () => undefined,
        close: () => undefined,
    },
}));

const reset = vi.fn();
vi.mock('dashjs', () => ({
    default: {
        MediaPlayer: () => ({
            create: () => ({initialize: vi.fn(), setMute: vi.fn(), reset}),
        }),
    },
}));

describe('GameInfoVideos player lifecycle', () => {
    afterEach(() => {
        vi.clearAllMocks();
        for (const key of Object.keys(handlers)) delete handlers[key];
    });

    it('releases the player when Fancybox detaches the slide', async () => {
        const container = document.createElement('div');
        document.body.appendChild(container);
        const root = createRoot(container);
        try {
            await act(async () => root.render(
                <GameInfoVideos appId={1} movies={[{
                    id: 1, name: 'Trailer', thumbnail: 'https://cdn.example/t.jpg',
                    mp4: null, webm: null, dashAv1: null,
                    dashH264: 'https://cdn.example/stream.mpd', hlsH264: null,
                }]}/>,
            ));
            await act(async () => { await new Promise((resolve) => setTimeout(resolve, 20)); });

            const slide = document.createElement('div');
            const video = document.createElement('video');
            slide.appendChild(video);
            document.body.appendChild(slide);
            await act(async () => handlers['Carousel.attachSlideEl']({} as never, {} as never, {src: 'https://cdn.example/stream.mpd', el: slide} as never));
            await act(async () => { await new Promise((resolve) => setTimeout(resolve, 20)); });

            // Fancybox removes the element before the detach event reaches us.
            video.remove();
            await act(async () => handlers['Carousel.detachSlideEl']({} as never, {} as never, {} as never));

            expect(reset).toHaveBeenCalled();
            slide.remove();
        } finally {
            await act(async () => root.unmount());
            container.remove();
        }
    });
});
