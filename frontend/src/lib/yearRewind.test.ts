import {describe, expect, it} from "vitest";
import {biasCopy, dayListCount, formatRewindWindow, rewindComments} from "@/lib/yearRewind";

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
