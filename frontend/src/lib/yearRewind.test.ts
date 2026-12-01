import {describe, expect, it} from "vitest";
import {biasCopy, dayListCount} from "@/lib/yearRewind";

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
