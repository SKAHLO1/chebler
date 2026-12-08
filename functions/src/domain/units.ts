/**
 * Token amounts are always handled as base-unit integers (bigint) and travel
 * as decimal strings. Floating point is never used for token units.
 */
export const U64_MAX = (1n << 64n) - 1n;

const BASE_UNITS_RE = /^(0|[1-9][0-9]{0,19})$/;

export function parseBaseUnits(s: string): bigint {
  if (typeof s !== "string" || !BASE_UNITS_RE.test(s)) throw new Error(`invalid base-unit string: ${s}`);
  const v = BigInt(s);
  if (v > U64_MAX) throw new Error("amount exceeds u64");
  return v;
}

export function isBaseUnits(s: unknown): s is string {
  try {
    parseBaseUnits(s as string);
    return true;
  } catch {
    return false;
  }
}

/** Format base units with `decimals` places, trimming trailing zeros. Exact. */
export function formatUnits(v: bigint, decimals: number): string {
  const neg = v < 0n;
  const a = neg ? -v : v;
  const d = 10n ** BigInt(decimals);
  const whole = a / d;
  let frac = (a % d).toString().padStart(decimals, "0").replace(/0+$/, "");
  const w = whole.toString().replace(/\B(?=(\d{3})+(?!\d))/g, ",");
  return (neg ? "-" : "") + w + (frac ? "." + frac : "");
}

/** Parse a human decimal ("600.5") into base units, rejecting excess precision. */
export function toBaseUnits(human: string, decimals: number): bigint {
  const m = /^([0-9]+)(?:\.([0-9]+))?$/.exec(human.trim().replace(/,/g, ""));
  if (!m) throw new Error(`invalid amount: ${human}`);
  const frac = m[2] ?? "";
  if (frac.length > decimals) throw new Error(`more than ${decimals} decimal places`);
  const v = BigInt(m[1]) * 10n ** BigInt(decimals) + BigInt(frac.padEnd(decimals, "0") || "0");
  if (v > U64_MAX) throw new Error("amount exceeds u64");
  return v;
}

/**
 * Multiply a base-unit amount by a decimal price string exactly, returning a
 * decimal string with `places` fraction digits (rounded down). Used only for
 * display of indicative values; never for settlement.
 */
export function valueOf(amount: bigint, decimals: number, price: string, places = 2): string {
  const m = /^([0-9]+)(?:\.([0-9]+))?$/.exec(price);
  if (!m) throw new Error(`invalid price: ${price}`);
  const pf = (m[2] ?? "").slice(0, 18);
  const p = BigInt(m[1] + pf.padEnd(18, "0"));
  const scaled = (amount * p) / 10n ** BigInt(decimals + 18 - places);
  const s = scaled.toString().padStart(places + 1, "0");
  return places ? `${s.slice(0, -places)}.${s.slice(-places)}` : s;
}
