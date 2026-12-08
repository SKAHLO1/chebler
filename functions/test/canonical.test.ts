import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { evidencePolicyHash, evidencePolicyPreimage, termsHash, termsPreimage } from "../src/domain/canonical";
import { formatUnits, parseBaseUnits, toBaseUnits, valueOf } from "../src/domain/units";

const golden = (f: string) => JSON.parse(readFileSync(join(__dirname, "../../spec/golden", f), "utf8"));

describe("canonical encoding golden vectors (shared with Rust and Kotlin)", () => {
  for (const c of golden("terms_v1.json").cases) {
    it(`terms ${c.name}`, () => {
      expect(termsPreimage(c.input).toString("hex")).toBe(c.preimageHex);
      expect(termsHash(c.input)).toBe(c.termsHash);
    });
  }
  for (const c of golden("evidence_policy_v1.json").cases) {
    it(`policy ${c.name}`, () => {
      expect(evidencePolicyPreimage(c.input).toString("hex")).toBe(c.preimageHex);
      expect(evidencePolicyHash(c.input)).toBe(c.hash);
    });
  }
  it("any field change alters the hash", () => {
    const base = golden("terms_v1.json").cases[0].input;
    const h = termsHash(base);
    for (const k of Object.keys(base)) {
      if (k === "programId" || k.endsWith("Mint") || ["sponsor", "contributor", "reviewer"].includes(k)) continue;
      const v = base[k] as string;
      const changed = /^[0-9a-f]+$/.test(v) && v.length >= 32 ? (v[0] === "0" ? "1" : "0") + v.slice(1) : String(BigInt(v) + 1n);
      expect(termsHash({ ...base, [k]: changed }), k).not.toBe(h);
    }
  });
});

describe("base units", () => {
  it("rejects floats, negatives, overflow and leading zeros", () => {
    for (const bad of ["1.5", "-1", "01", "1e6", "", " 1", "18446744073709551616"]) expect(() => parseBaseUnits(bad)).toThrow();
    expect(parseBaseUnits("18446744073709551615")).toBe((1n << 64n) - 1n);
  });
  it("formats and parses exactly", () => {
    expect(formatUnits(600_000_000n, 6)).toBe("600");
    expect(formatUnits(10_000_123_000n, 6)).toBe("10,000.123");
    expect(toBaseUnits("600.5", 6)).toBe(600_500_000n);
    expect(() => toBaseUnits("0.0000001", 6)).toThrow();
  });
  it("values amounts without floating point", () => {
    expect(valueOf(10_000_000_000n, 6, "0.074")).toBe("740.00");
    expect(valueOf(1n, 6, "0.999999")).toBe("0.00");
  });
});
