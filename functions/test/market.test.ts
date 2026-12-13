import { beforeEach, describe, expect, it } from "vitest";
import { marketView, MAINNET_USDC, cacheKey, resetMemoryCache } from "../src/market/service";
beforeEach(() => resetMemoryCache());
import { clock, fakeDeps } from "./fakes";

const JUP = "JUPyiwrYJFskUPiHa7hkeR8VUtAeFoSYbKedZNsDvCN";
const mainnet = {
  async getParsedAccountInfo() {
    return { value: { data: { parsed: { type: "mint", info: { decimals: 6 } } } } };
  },
} as never;

type Route = (url: string) => Response | Promise<Response>;
function router(routes: Record<string, Route>) {
  const calls: string[] = [];
  const fetch = async (url: string) => {
    calls.push(url);
    for (const [k, h] of Object.entries(routes)) if (url.includes(k)) return h(url);
    return new Response("{}", { status: 500 });
  };
  return { fetch: fetch as never, calls };
}

const ok = (j: unknown) => new Response(JSON.stringify(j), { status: 200 });
const price = () => ok({ data: { attributes: { token_prices: { [JUP]: "0.074" }, last_trade_timestamp: { [JUP]: "1796000000" }, h24_volume_usd: { [JUP]: "123" } } } });
const pools = () => ok({ data: [{ attributes: { address: "pool1", name: "JUP / USDC", reserve_in_usd: "1000", volume_usd: { h24: "50" }, token_price_usd: "0.074" }, relationships: { dex: { data: { id: "orca" } } } }] });
const candles = (n: number) => ok({ data: { attributes: { ohlcv_list: Array.from({ length: n }, (_, i) => [1796000000 - i * 86400, 1, 1, 1, 1, 1]) } } });
const quote = () => ok({ inAmount: "10000000000", outAmount: "510000000", otherAmountThreshold: "507450000", slippageBps: 50, priceImpactPct: "0.01", routePlan: [{ swapInfo: { label: "Orca" } }], contextSlot: 5 });

describe("market view", () => {
  it("separates USD market reference from USDC routing quote, computed without floats", async () => {
    const r = router({ "/token_price/": price, "/pools": pools, "/ohlcv/": () => candles(30), "/quote": quote });
    const v: any = await marketView(fakeDeps({ fetch: r.fetch }), { mint: JUP, amount: "10000000000" }, mainnet);
    expect(v.attribution).toBe("Powered by CoinGecko API");
    expect(v.attributionUrl).toBe("https://www.coingecko.com/en/api/?utm_source=chebler&utm_medium=referral");
    expect(v.identity.decimalsSource).toMatch(/mint account/);
    expect(v.marketReference).toMatchObject({ status: "ok", currency: "USD", priceUsd: "0.074", valueUsd: "740.00" });
    expect(v.quote).toMatchObject({ status: "ok", currency: "USDC", outAmount: "510000000", outDisplay: "510", hypothetical: true });
    expect(v.history).toMatchObject({ status: "ok", incomplete: false, missingCandles: 0 });
    expect(v.pools.items[0]).toMatchObject({ dex: "orca", reserveUsd: "1000" });
    expect(r.calls.find((u) => u.includes("/ohlcv/day"))).toBeTruthy();
    expect(r.calls.find((u) => u.includes(`outputMint=${MAINNET_USDC}`))).toBeTruthy();
  });

  it("calls only the paid CoinGecko API with the Analyst key header", async () => {
    const seen: [string, Record<string, string>][] = [];
    const fetch = (async (url: string, init: { headers: Record<string, string> }) => {
      seen.push([url, init.headers]);
      return url.includes("/quote") ? quote() : url.includes("/ohlcv/") ? candles(30) : url.includes("/pools") ? pools() : price();
    }) as never;
    await marketView(fakeDeps({ fetch }), { mint: JUP, amount: "10000000000" }, mainnet);
    const cg = seen.filter(([u]) => u.includes("coingecko"));
    expect(cg).toHaveLength(3);
    for (const [u, h] of cg) {
      expect(u.startsWith("https://pro-api.coingecko.com/api/v3/onchain/")).toBe(true);
      expect(h["x-cg-pro-api-key"]).toBe("test-key");
      expect(h["x-cg-demo-api-key"]).toBeUndefined();
    }
    expect(cg.some(([u]) => u.includes(`/tokens/${JUP}/ohlcv/day`))).toBe(true);
  });

  it("reports structured unavailability for 429, missing route, unindexed mint and incomplete candles", async () => {
    const r = router({
      "/token_price/": () => new Response("{}", { status: 429, headers: { "retry-after": "30" } }),
      "/pools": () => new Response("{}", { status: 404 }),
      "/ohlcv/": () => candles(12),
      "/quote": () => new Response(JSON.stringify({ error: "No routes found" }), { status: 400 }),
    });
    const v: any = await marketView(fakeDeps({ fetch: r.fetch }), { mint: JUP, amount: "10000000000" }, mainnet);
    expect(v.marketReference).toMatchObject({ status: "unavailable", reason: "rate_limited", retryAfterSec: 30 });
    expect(v.pools).toMatchObject({ status: "unavailable", reason: "not_indexed" });
    expect(v.history).toMatchObject({ status: "ok", incomplete: true, missingCandles: 18 });
    expect(v.quote).toMatchObject({ status: "unavailable", reason: "no_route" });
  });

  it("serves cached data within TTL, then flags stale fallback when upstream rate-limits", async () => {
    const c = clock();
    let limited = false;
    const r = router({ "/token_price/": () => (limited ? new Response("{}", { status: 429 }) : price()), "/pools": pools, "/ohlcv/": () => candles(30), "/quote": quote });
    const deps = fakeDeps({ fetch: r.fetch, now: c.now });
    await marketView(deps, { mint: JUP, amount: "10000000000" }, mainnet);
    const before = r.calls.filter((u) => u.includes("token_price")).length;
    c.advance(30_000);
    await marketView(deps, { mint: JUP, amount: "10000000000" }, mainnet);
    expect(r.calls.filter((u) => u.includes("token_price")).length).toBe(before); // cached
    limited = true;
    c.advance(10 * 60_000);
    const v: any = await marketView(deps, { mint: JUP, amount: "10000000000" }, mainnet);
    expect(v.marketReference).toMatchObject({ status: "ok", stale: true, priceUsd: "0.074" });
  });

  it("without an API key reports plan_or_key instead of guessing", async () => {
    const r = router({ "/quote": quote });
    const v: any = await marketView(fakeDeps({ fetch: r.fetch, secrets: { coingeckoKey: () => undefined, quoteKey: () => undefined } }), { mint: JUP, amount: "1" }, mainnet);
    expect(v.marketReference).toMatchObject({ status: "unavailable", reason: "plan_or_key" });
    expect(r.calls.some((u) => u.includes("coingecko"))).toBe(false);
  });

  it("cache keys depend on chain, mint, amount and parameters", () => {
    const a = cacheKey({ chain: "solana", mint: JUP, amount: "1" });
    expect(cacheKey({ amount: "1", mint: JUP, chain: "solana" })).toBe(a);
    expect(cacheKey({ chain: "solana", mint: JUP, amount: "2" })).not.toBe(a);
  });
});
