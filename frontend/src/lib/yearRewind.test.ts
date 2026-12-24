import {afterEach, describe, expect, it, vi} from "vitest";
import {biasCopy, dayListCount, fetchRewindList, formatRewindWindow, rewindComments} from "@/lib/yearRewind";

afterEach(() => {
    vi.unstubAllGlobals();
});

describe("fetchRewindList", () => {
    it("returns null when the optional list fetch rejects or returns non-JSON", async () => {
        vi.stubGlobal("fetch", vi.fn().mockRejectedValue(new Error("timeout")));
        expect(await fetchRewindList("76561198000000000")).toBeNull();

        vi.stubGlobal("fetch", vi.fn().mockResolvedValue({
            ok: true,
            json: () => Promise.reject(new SyntaxError("bad json")),
        }));
        expect(await fetchRewindList("76561198000000000")).toBeNull();
    });

    it("uses revalidate instead of no-store when revalidate is requested", async () => {
        const fetchMock = vi.fn().mockResolvedValue({
            ok: true,
            json: () => Promise.resolve({steamId: "76561198000000000", years: []}),
        });
        vi.stubGlobal("fetch", fetchMock);

        await fetchRewindList("76561198000000000", {revalidate: 300});

        const init = fetchMock.mock.calls[0][1];
        expect(init.cache).toBeUndefined();
        expect(init.next).toEqual({revalidate: 300, tags: ["profile:76561198000000000"]});
    });

    it("returns the parsed list on success and null for non-2xx", async () => {
        vi.stubGlobal("fetch", vi.fn().mockResolvedValue({
            ok: true,
            json: () => Promise.resolve({steamId: "76561198000000000", years: []}),
        }));
        expect(await fetchRewindList("76561198000000000")).toEqual({steamId: "76561198000000000", years: []});

        vi.stubGlobal("fetch", vi.fn().mockResolvedValue({ok: false, status: 500}));
        expect(await fetchRewindList("76561198000000000")).toBeNull();
    });
});

describe("biasCopy", () => {
    it("describes high bias", () => {
        expect(biasCopy("TOO_HIGH").title).toMatch(/optimist/i);
    });

    it("describes low bias", () => {
        expect(biasCopy("TOO_LOW").title).toMatch(/cautious/i);
    });

    it("defaults to balanced", () => {
        expect(biasCopy("BALANCED").title).toMatch(/balanced/i);
    });
});

describe("dayListCount", () => {
    it("uses list length, not a separate count field", () => {
        expect(dayListCount([{date: "2026-01-01", points: 25}])).toBe(1);
        expect(dayListCount([])).toBe(0);
        expect(dayListCount(undefined)).toBe(0);
    });
});

describe("formatRewindWindow", () => {
    it("labels the half-open Dec1→Dec1 window, not calendar year or Nov 30", () => {
        expect(formatRewindWindow({start: "2025-12-01", endExclusive: "2026-12-01"}))
            .toBe("Dec 1, 2025 → Dec 1, 2026");
        expect(formatRewindWindow({start: "2024-12-01", endExclusive: "2025-12-01"}))
            .toBe("Dec 1, 2024 → Dec 1, 2025");
    });
});

describe("rewindComments", () => {
    it("uses full comments list when present", () => {
        expect(rewindComments({
            commentCount: 1,
            comments: [{commentId: 1, gameDate: "2026-01-02", body: "hi"}],
        })).toHaveLength(1);
    });

    it("falls back to legacy reacted list", () => {
        expect(rewindComments({
            reactionsReceived: 3,
            topReactedComments: [{commentId: 9, gameDate: "2026-02-01", body: "yo", reactionCount: 3}],
        })[0]?.commentId).toBe(9);
    });
});
