import {describe, expect, it} from "vitest";
import {biasCopy} from "@/lib/yearRewind";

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
