import { createHash } from "node:crypto";
import { Connection, PublicKey } from "@solana/web3.js";
import type { Deps } from "../deps";
import { formatUnits, valueOf } from "../domain/units";
import { mappingByDevnetMint, mappingByReferenceMint } from "../config";

/**
 * Market data for offer inspection. Every block carries its own status,
 * observation time and attribution; failures are structured, never thrown,
 * so a quote failure can never block an earned claim.
 */
export const CG_PRO_BASE = "https://pro-api.coingecko.com/api/v3/onchain";
export const QUOTE_BASE = process.env.QUOTE_API_BASE || "https://lite-api.jup.ag/swap/v1";
export const MAINNET_USDC = "EPjFWdd5AufqSSqeM2qN1xzybapC8G4wEGGkZwyTDt1v";
/** Wording and link from CoinGecko's attribution guide; shown beside every CoinGecko block. */
export const ATTRIBUTION = "Powered by CoinGecko API";
export const ATTRIBUTION_URL = "https://www.coingecko.com/en/api/?utm_source=chebler&utm_medium=referral";

export const TTL_MS = { price: 60_000, pools: 120_000, ohlcv: 15 * 60_000, quote: 20_000, decimals: 24 * 3600_000 } as const;
/** Data older than this is shown but flagged stale. */
export const STALE_MS = { price: 5 * 60_000, quote: 60_000, pools: 15 * 60_000, ohlcv: 2 * 3600_000 } as const;
const HISTORY_DAYS = 30;

export type Unavailable = { status: "unavailable"; reason: string; message: string; observedAt: string; retryAfterSec?: number };
type Block<T> = ({ status: "ok"; observedAt: string; stale: boolean } & T) | Unavailable;

class UpstreamError extends Error {
  constructor(public reason: string, message: string, public retryAfterSec?: number) {
    super(message);
  }
}

interface CacheEntry<T> {
  value: T;
  storedAt: number;
}
const memory = new Map<string, CacheEntry<unknown>>();
/** Test hook: drop the in-process cache layer. */
export function resetMemoryCache(): void {
  memory.clear();
}

export function cacheKey(parts: Record<string, string | number>): string {
  const canon = Object.keys(parts).sort().map((k) => `${k}=${parts[k]}`).join("&");
  return createHash("sha256").update(canon).digest("hex").slice(0, 40);
}

async function cached<T>(deps: Deps, kind: keyof typeof TTL_MS, parts: Record<string, string | number>, load: () => Promise<T>): Promise<{ value: T; storedAt: number; fromCache: boolean; staleFallback?: UpstreamError }> {
  const key = `${kind}:${cacheKey({ ...parts, kind })}`;
  const now = deps.now();
  let hit = memory.get(key) as CacheEntry<T> | undefined;
  if (!hit) {
    const snap = await deps.db.collection("marketCache").doc(key.replace(":", "_")).get().catch(() => undefined);
    if (snap?.exists) hit = { value: snap.data()!.value as T, storedAt: snap.data()!.storedAt as number };
  }
  if (hit && now - hit.storedAt < TTL_MS[kind]) return { ...hit, fromCache: true };
  try {
    const value = await load();
    const entry = { value, storedAt: now };
    memory.set(key, entry);
    await deps.db.collection("marketCache").doc(key.replace(":", "_")).set({ ...entry, kind, parts, expiresAt: new Date(now + TTL_MS[kind]) }).catch(() => undefined);
    return { ...entry, fromCache: false };
  } catch (e) {
    // Serve the last good value (flagged) when upstream fails, e.g. on 429.
    if (hit && e instanceof UpstreamError) return { ...hit, fromCache: true, staleFallback: e };
    throw e;
  }
}

async function getJson(deps: Deps, url: string, headers: Record<string, string>): Promise<any> {
  let res: Response;
  try {
    res = await deps.fetch(url, { headers: { accept: "application/json", ...headers }, signal: AbortSignal.timeout(8000) });
  } catch {
    throw new UpstreamError("upstream_unreachable", "Market provider could not be reached");
  }
  if (res.status === 429) {
    const ra = Number(res.headers.get("retry-after") ?? "60");
    throw new UpstreamError("rate_limited", "Market provider rate limit reached", Number.isFinite(ra) ? ra : 60);
  }
  if (res.status === 404) throw new UpstreamError("not_indexed", "Token or pool is not indexed by the provider");
  if (res.status === 401 || res.status === 403) throw new UpstreamError("plan_or_key", "Market API key missing, invalid or plan-restricted");
  if (!res.ok) throw new UpstreamError("upstream_error", `Market provider returned ${res.status}`);
  return res.json();
}

function unavailable(e: unknown, now: number): Unavailable {
  if (e instanceof UpstreamError) return { status: "unavailable", reason: e.reason, message: e.message, observedAt: new Date(now).toISOString(), retryAfterSec: e.retryAfterSec };
  return { status: "unavailable", reason: "internal", message: "Market data unavailable", observedAt: new Date(now).toISOString() };
}

/**
 * Call a CoinGecko onchain path on the paid (Analyst) API. Only a paid key is accepted: a Demo key is
 * refused by this host and the block reports plan_or_key instead of degrading to fewer endpoints.
 */
async function cgJson(deps: Deps, path: string): Promise<any> {
  const k = deps.secrets.coingeckoKey();
  if (!k) throw new UpstreamError("plan_or_key", "CoinGecko Analyst API key is not configured");
  return getJson(deps, CG_PRO_BASE + path, { "x-cg-pro-api-key": k });
}

/** Resolve decimals from the decoded mainnet mint account; never assumed. */
export async function mainnetDecimals(deps: Deps, mint: string, mainnet: Connection): Promise<number> {
  const r = await cached(deps, "decimals", { chain: "solana", mint }, async () => {
    const info = await mainnet.getParsedAccountInfo(new PublicKey(mint));
    const v = info.value;
    if (!v || !("parsed" in v.data) || v.data.parsed.type !== "mint") throw new UpstreamError("not_a_mint", "Address is not an SPL mint on mainnet");
    return v.data.parsed.info.decimals as number;
  });
  return r.value;
}

export interface MarketQuery {
  mint: string; // devnet settlement mint or mainnet reference mint
  amount: string; // base units of the mainnet reference token
}

export async function marketView(deps: Deps, q: MarketQuery, mainnet: Connection) {
  const now = deps.now();
  const mapping = mappingByDevnetMint(q.mint) ?? mappingByReferenceMint(q.mint);
  const referenceMint = mapping?.mainnetReference.mint ?? q.mint;
  const amount = BigInt(q.amount);

  let decimals: number;
  try {
    decimals = await mainnetDecimals(deps, referenceMint, mainnet);
  } catch (e) {
    return { identity: { chain: "solana", referenceMint, allowlisted: !!mapping }, error: unavailable(e, now), attribution: ATTRIBUTION, attributionUrl: ATTRIBUTION_URL };
  }
  if (mapping && mapping.mainnetReference.decimals !== decimals) {
    return { identity: { chain: "solana", referenceMint }, error: { status: "unavailable", reason: "mapping_mismatch", message: "Configured decimals differ from the mainnet mint account", observedAt: new Date(now).toISOString() }, attribution: ATTRIBUTION, attributionUrl: ATTRIBUTION_URL };
  }

  const [price, pools, history, quote] = await Promise.all([
    priceBlock(deps, referenceMint, amount, decimals),
    poolsBlock(deps, referenceMint),
    historyBlock(deps, referenceMint),
    quoteBlock(deps, referenceMint, amount),
  ]);

  return {
    identity: {
      chain: "solana",
      network: "mainnet-beta (reference)",
      referenceMint,
      symbol: mapping?.mainnetReference.symbol ?? null,
      decimals,
      decimalsSource: "decoded mainnet mint account",
      allowlisted: !!mapping,
      settlement: mapping?.devnetMint ? { cluster: "devnet", mint: mapping.devnetMint, decimals: mapping.decimals, label: mapping.label, note: "Test asset with no monetary value" } : null,
    },
    amount: { baseUnits: amount.toString(), decimals, display: formatUnits(amount, decimals) },
    marketReference: price,
    pools,
    history,
    quote,
    attribution: ATTRIBUTION,
    attributionUrl: ATTRIBUTION_URL,
    generatedAt: new Date(now).toISOString(),
  };
}

async function priceBlock(deps: Deps, mint: string, amount: bigint, decimals: number): Promise<Block<{ currency: "USD"; priceUsd: string; valueUsd: string; lastTradeAt: string | null; volume24hUsd: string | null; reserveUsd: string | null; source: string }>> {
  try {
    const r = await cached(deps, "price", { chain: "solana", mint }, async () => {
      const j = await cgJson(deps, `/simple/networks/solana/token_price/${mint}?include_24hr_vol=true&include_total_reserve_in_usd=true&include_inactive_source=false`);
      const a = j?.data?.attributes ?? {};
      const p = a.token_prices?.[mint];
      if (!p) throw new UpstreamError("not_indexed", "No active pool prices this token");
      return { priceUsd: String(p), lastTrade: a.last_trade_timestamp?.[mint] ?? null, vol: a.h24_volume_usd?.[mint] ?? null, reserve: a.total_reserve_in_usd?.[mint] ?? null };
    });
    const v = r.value;
    const age = deps.now() - r.storedAt;
    const priceStr = normalizeDecimal(v.priceUsd);
    return {
      status: "ok",
      observedAt: new Date(r.storedAt).toISOString(),
      stale: age > STALE_MS.price || !!r.staleFallback,
      currency: "USD",
      priceUsd: priceStr,
      valueUsd: valueOf(amount, decimals, priceStr),
      lastTradeAt: v.lastTrade ? new Date(Number(v.lastTrade) * 1000).toISOString() : null,
      volume24hUsd: v.vol,
      reserveUsd: v.reserve,
      source: "CoinGecko onchain token price (GeckoTerminal routing)",
    };
  } catch (e) {
    return unavailable(e, deps.now());
  }
}

async function poolsBlock(deps: Deps, mint: string): Promise<Block<{ items: { address: string; name: string; dex: string | null; reserveUsd: string | null; volume24hUsd: string | null; priceUsd: string | null; createdAt: string | null }[] }>> {
  try {
    const r = await cached(deps, "pools", { chain: "solana", mint, page: 1 }, async () => {
      const j = await cgJson(deps, `/networks/solana/tokens/${mint}/pools?include=dex&page=1`);
      return ((j?.data ?? []) as any[]).slice(0, 5).map((p) => ({
        address: p.attributes?.address,
        name: p.attributes?.name,
        dex: p.relationships?.dex?.data?.id ?? null,
        reserveUsd: p.attributes?.reserve_in_usd ?? null,
        volume24hUsd: p.attributes?.volume_usd?.h24 ?? null,
        priceUsd: p.attributes?.token_price_usd ?? null,
        createdAt: p.attributes?.pool_created_at ?? null,
      }));
    });
    if (r.value.length === 0) return { status: "unavailable", reason: "no_pools", message: "No pools found for this token", observedAt: new Date(r.storedAt).toISOString() };
    return { status: "ok", observedAt: new Date(r.storedAt).toISOString(), stale: deps.now() - r.storedAt > STALE_MS.pools || !!r.staleFallback, items: r.value };
  } catch (e) {
    return unavailable(e, deps.now());
  }
}

async function historyBlock(deps: Deps, mint: string): Promise<Block<{ timeframe: "day"; currency: "usd"; candles: [number, number, number, number, number, number][]; range: { from: string; to: string } | null; expectedCandles: number; missingCandles: number; incomplete: boolean; source: string }>> {
  try {
    const r = await cached(deps, "ohlcv", { chain: "solana", mint, timeframe: "day", limit: HISTORY_DAYS, currency: "usd" }, async () => {
      const j = await cgJson(deps, `/networks/solana/tokens/${mint}/ohlcv/day?aggregate=1&limit=${HISTORY_DAYS}&currency=usd&include_empty_intervals=false`);
      return (j?.data?.attributes?.ohlcv_list ?? []) as [number, number, number, number, number, number][];
    });
    // Candles stay as provider numbers for charting only; they never feed settlement.
    const list: any = r.value; // a short-lived deploy cached { candles }; read either shape
    const candles = [...(Array.isArray(list) ? list : list?.candles ?? [])].sort((a, b) => a[0] - b[0]);
    const missing = Math.max(0, HISTORY_DAYS - candles.length);
    return {
      status: "ok",
      observedAt: new Date(r.storedAt).toISOString(),
      stale: deps.now() - r.storedAt > STALE_MS.ohlcv || !!r.staleFallback,
      timeframe: "day",
      currency: "usd",
      candles,
      range: candles.length ? { from: new Date(candles[0][0] * 1000).toISOString(), to: new Date(candles[candles.length - 1][0] * 1000).toISOString() } : null,
      expectedCandles: HISTORY_DAYS,
      missingCandles: missing,
      incomplete: missing > 0,
      source: "CoinGecko token OHLCV by token address (most liquid pool)",
    };
  } catch (e) {
    return unavailable(e, deps.now());
  }
}

async function quoteBlock(deps: Deps, mint: string, amount: bigint): Promise<Block<{ provider: string; currency: "USDC"; inputMint: string; outputMint: string; inAmount: string; outAmount: string; outDecimals: 6; outDisplay: string; minOutAmount: string; slippageBps: number; priceImpactPct: string | null; route: string[]; feeBasis: string; contextSlot: number | null; hypothetical: true; note: string }>> {
  if (mint === MAINNET_USDC) return { status: "unavailable", reason: "same_asset", message: "Asset is already USDC", observedAt: new Date(deps.now()).toISOString() };
  if (amount === 0n) return { status: "unavailable", reason: "zero_amount", message: "Enter a quantity to quote", observedAt: new Date(deps.now()).toISOString() };
  try {
    const slippageBps = 50;
    const r = await cached(deps, "quote", { chain: "solana", mint, amount: amount.toString(), out: MAINNET_USDC, slippageBps, mode: "ExactIn" }, async () => {
      const url = `${QUOTE_BASE}/quote?inputMint=${mint}&outputMint=${MAINNET_USDC}&amount=${amount}&slippageBps=${slippageBps}&swapMode=ExactIn&restrictIntermediateTokens=true`;
      const key = deps.secrets.quoteKey();
      let j: any;
      try {
        j = await getJson(deps, url, key ? { "x-api-key": key } : {});
      } catch (e) {
        if (e instanceof UpstreamError && e.reason === "upstream_error") throw new UpstreamError("no_route", "No route for the full quantity");
        throw e;
      }
      if (!j?.outAmount) throw new UpstreamError("no_route", "No route for the full quantity");
      return j;
    });
    const j = r.value;
    return {
      status: "ok",
      observedAt: new Date(r.storedAt).toISOString(),
      stale: deps.now() - r.storedAt > STALE_MS.quote || !!r.staleFallback,
      provider: "Jupiter (indicative)",
      currency: "USDC",
      inputMint: mint,
      outputMint: MAINNET_USDC,
      inAmount: String(j.inAmount),
      outAmount: String(j.outAmount),
      outDecimals: 6,
      outDisplay: formatUnits(BigInt(j.outAmount), 6),
      minOutAmount: String(j.otherAmountThreshold),
      slippageBps: j.slippageBps,
      priceImpactPct: j.priceImpactPct ?? null,
      route: ((j.routePlan ?? []) as any[]).map((s) => s.swapInfo?.label).filter(Boolean),
      feeBasis: j.platformFee ? `platform fee ${j.platformFee.feeBps} bps` : "AMM fees included in route; excludes network fees",
      contextSlot: j.contextSlot ?? null,
      hypothetical: true,
      note: "Whole-quantity mainnet quote for comparison only. Locked or future delivery is hypothetical; settlement uses devnet test assets.",
    };
  } catch (e) {
    return unavailable(e, deps.now());
  }
}

function normalizeDecimal(s: string): string {
  // Provider prices may be in exponent form; convert exactly via string math.
  if (!/[eE]/.test(s)) return s;
  const [m, eRaw] = s.toLowerCase().split("e");
  const e = Number(eRaw);
  const [i, f = ""] = m.split(".");
  const digits = i + f;
  const point = i.length + e;
  if (point <= 0) return "0." + "0".repeat(-point) + digits;
  if (point >= digits.length) return digits + "0".repeat(point - digits.length);
  return digits.slice(0, point) + "." + digits.slice(point);
}
