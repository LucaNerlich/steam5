import {afterEach, describe, expect, it, vi} from 'vitest';
import {NextRequest, NextResponse} from 'next/server';
import {BACKEND_TIMEOUT_MS, bearerAuthHeaders, fetchBackendJson, forwardedForHeaderValue, proxyBackendJson, type ProxyOptions} from './backend';

describe('forwardedForHeaderValue', () => {
    it.each([
        ['relays the client IP the trusted edge proxy set', '203.0.113.7', {'x-forwarded-for': '203.0.113.7'}],
        ['relays a multi-hop chain unchanged rather than picking one entry', '203.0.113.7, 70.41.3.18', {
            'x-forwarded-for': '203.0.113.7, 70.41.3.18',
        }],
        ['relays nothing when the edge did not set the header', null, {}],
        ['relays nothing when the edge did not set the header', undefined, {}],
        ['relays nothing when the edge did not set the header', '', {}],
    ])('%s', (_name, input, expected) => {
        expect(forwardedForHeaderValue(input)).toEqual(expected);
    });
});

describe('bearerAuthHeaders', () => {
    afterEach(() => {
        vi.unstubAllEnvs();
        vi.resetModules();
    });

    it('attaches the token when the backend origin may receive it', () => {
        expect(bearerAuthHeaders('token-1')).toEqual({authorization: 'Bearer token-1'});
    });

    it('refuses a plain-http non-loopback backend in production', async () => {
        vi.resetModules();
        vi.stubEnv('NODE_ENV', 'production');
        vi.stubEnv('NEXT_PUBLIC_API_DOMAIN', 'http://backend:8080');
        const mod = await import('./backend');
        expect(mod.bearerAuthHeaders('token-1')).toBeNull();
    });
});

function stubFetch(handler: (init?: RequestInit) => Promise<Response> | Response) {
    const fetchMock = vi.fn(async (_url: string | URL | Request, init?: RequestInit) => handler(init));
    vi.stubGlobal('fetch', fetchMock);
    return fetchMock;
}

describe('fetchBackendJson', () => {
    afterEach(() => {
        vi.unstubAllGlobals();
        vi.restoreAllMocks();
    });

    it('bounds the upstream call and returns the parsed body', async () => {
        const fetchMock = stubFetch(() => NextResponse.json({ok: true}));

        const result = await fetchBackendJson<{ ok: boolean }>('/api/x', {revalidate: 60});

        expect(result.data).toEqual({ok: true});
        expect(fetchMock.mock.calls[0]?.[1]?.signal).toBeInstanceOf(AbortSignal);
    });

    it('bounds the call with BACKEND_TIMEOUT_MS', async () => {
        const timeoutSpy = vi.spyOn(AbortSignal, 'timeout');
        stubFetch(() => NextResponse.json({ok: true}));

        await fetchBackendJson('/api/x');

        expect(timeoutSpy).toHaveBeenCalledWith(BACKEND_TIMEOUT_MS);
    });

    it('returns null data when the upstream stalls and the signal aborts', async () => {
        vi.spyOn(AbortSignal, 'timeout').mockReturnValue(AbortSignal.abort());
        stubFetch(() => { throw new Error('aborted'); });

        expect((await fetchBackendJson('/api/x')).data).toBeNull();
    });

    it('returns null data on a non-ok response instead of throwing', async () => {
        stubFetch(() => new NextResponse('nope', {status: 503}));

        expect((await fetchBackendJson('/api/x')).data).toBeNull();
    });
});

describe('proxyBackendJson', () => {
    const req = (xff?: string) => new NextRequest('https://steam5.org/api/x', {
        headers: xff ? {'x-forwarded-for': xff} : {},
    });
    const proxy = (options: ProxyOptions, xff?: string) => proxyBackendJson(req(xff), options);

    afterEach(() => {
        vi.unstubAllGlobals();
        vi.restoreAllMocks();
    });

    it('does not put the caller IP into a shared-cached upstream call', async () => {
        const fetchMock = stubFetch(() => NextResponse.json({ok: true}));

        await proxy({path: '/api/leaderboard/all', revalidate: 600, errorMessage: 'nope'}, '203.0.113.7');

        const init = fetchMock.mock.calls[0][1] as RequestInit;
        expect(init.headers).toEqual({accept: 'application/json'});
        expect(init).not.toHaveProperty('signal', undefined);
        expect((init as {next?: {revalidate?: number}}).next?.revalidate).toBe(600);
    });

    it('relays the caller IP on a per-request route', async () => {
        const fetchMock = stubFetch(() => NextResponse.json({ok: true}));

        await proxy({path: '/api/users/search?q=a', errorMessage: 'nope'}, '203.0.113.7');

        const init = fetchMock.mock.calls[0][1] as RequestInit;
        expect(init.headers).toEqual({accept: 'application/json', 'x-forwarded-for': '203.0.113.7'});
        expect((init as {next?: unknown}).next).toBeUndefined();
    });

    it('passes an upstream error through with its status and logs it once', async () => {
        const errorSpy = vi.spyOn(console, 'error').mockImplementation(() => undefined);
        stubFetch(() => NextResponse.json({detail: 'boom'}, {status: 503}));

        const res = await proxy({path: '/api/x', errorMessage: 'failed'});

        expect(res.status).toBe(503);
        await expect(res.json()).resolves.toEqual({detail: 'boom'});
        expect(errorSpy).toHaveBeenCalledTimes(1);
    });

    it('never applies the route Cache-Control to an error response', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        stubFetch(() => new NextResponse('nope', {status: 500}));

        const res = await proxy({
            path: '/api/x', errorMessage: 'failed', cacheControl: 'public, s-maxage=60, max-age=30',
        });

        expect(res.status).toBe(500);
        expect(res.headers.get('cache-control')).toBe('no-store');
    });

    it('applies the route Cache-Control to a successful response', async () => {
        stubFetch(() => NextResponse.json({ok: true}));

        const res = await proxy({
            path: '/api/x', errorMessage: 'failed', cacheControl: 'public, s-maxage=60, max-age=30',
        });

        expect(res.status).toBe(200);
        expect(res.headers.get('cache-control')).toBe('public, s-maxage=60, max-age=30');
    });

    it('refuses to send a bearer token to a disallowed origin', async () => {
        vi.resetModules();
        vi.stubEnv('NODE_ENV', 'production');
        vi.stubEnv('NEXT_PUBLIC_API_DOMAIN', 'http://backend:8080');
        const fetchMock = vi.fn();
        vi.stubGlobal('fetch', fetchMock);
        const mod = await import('./backend');

        const res = await mod.proxyBackendJson(req(), {
            path: '/api/x', bearerToken: 'secret', errorMessage: 'blocked',
        });

        expect(res.status).toBe(503);
        expect(fetchMock).not.toHaveBeenCalled();
    });

    it('marks private proxy failures no-store', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        stubFetch(() => { throw new Error('down'); });

        const res = await proxy({path: '/api/x', privateNoStore: true, errorMessage: 'failed'});

        expect(res.status).toBe(502);
        expect(res.headers.get('cache-control')).toBe('private, no-store');
    });

    it('keeps the problem+json contract when asked', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        stubFetch(() => new NextResponse('nope', {status: 500}));

        const res = await proxy({path: '/api/x', errorMessage: 'failed', problemJsonOnError: true});

        expect(res.status).toBe(500);
        expect(res.headers.get('content-type')).toContain('application/problem+json');
        await expect(res.json()).resolves.toMatchObject({status: 500, detail: 'failed'});
    });

    it('answers 502 when the upstream call exceeds its bound', async () => {
        vi.spyOn(console, 'error').mockImplementation(() => undefined);
        stubFetch(init => new Promise((_resolve, reject) => {
            init?.signal?.addEventListener('abort', () => reject(new Error('aborted')));
        }));

        const res = await proxy({path: '/api/x', errorMessage: 'failed', timeoutMs: 5});

        expect(res.status).toBe(502);
        await expect(res.json()).resolves.toEqual({error: 'failed'});
    });
});
