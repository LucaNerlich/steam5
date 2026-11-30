import {describe, expect, it, vi} from 'vitest';
import {renderToStaticMarkup} from 'react-dom/server';
import React from 'react';
import LeaderboardHeader from './LeaderboardHeader';
import {LEADERBOARD_ROUTES} from '@/lib/leaderboardRoutes';

const pathname = vi.hoisted(() => ({value: '/'}));
vi.mock('next/navigation', () => ({usePathname: () => pathname.value}));

describe('LeaderboardHeader copy', () => {
    // Table-driven over the one list: a transposed or missing title/subline fails here,
    // which the href-only test cannot see.
    for (const route of LEADERBOARD_ROUTES) {
        it(`renders the copy for ${route.href}`, () => {
            pathname.value = route.href;

            const html = renderToStaticMarkup(<LeaderboardHeader/>);

            expect(html).toContain(`<h2>${route.title}</h2>`);
            expect(html.replace(/&#x27;/g, "'")).toContain(route.subline);
        });
    }
});
