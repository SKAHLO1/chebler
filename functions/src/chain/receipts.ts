import { BorshInstructionCoder } from "@anchor-lang/core";
import bs58 from "bs58";
import type { ParsedTransactionWithMeta } from "@solana/web3.js";
import type { Deps } from "../deps";
import { PROGRAM_ID, explorerTx } from "../config";
import { ApiError } from "../http";
import { idl } from "./program";

const ixCoder = new BorshInstructionCoder(idl);

export interface Receipt {
  signature: string;
  status: "pending" | "confirmed" | "finalized" | "failed" | "not_found";
  slot: number | null;
  blockTime: number | null;
  instruction: string | null;
  agreement: string | null;
  error: string | null;
  /** Net token movements per owner and mint, from pre/post token balances. */
  transfers: { owner: string; mint: string; delta: string; decimals: number }[];
  explorer: string;
  source: "chain";
}

/**
 * Verifies a signature against chain: the transaction must invoke the Chebler
 * program, and its outcome and confirmation level come from RPC, never from a
 * client-declared "paid" flag.
 */
export async function readReceipt(deps: Deps, signature: string): Promise<Receipt> {
  let raw: Uint8Array;
  try {
    raw = bs58.decode(signature);
  } catch {
    throw new ApiError(400, "invalid_signature", "Not a transaction signature");
  }
  if (raw.length !== 64) throw new ApiError(400, "invalid_signature", "Not a transaction signature");
  const base: Receipt = { signature, status: "not_found", slot: null, blockTime: null, instruction: null, agreement: null, error: null, transfers: [], explorer: explorerTx(signature), source: "chain" };

  let st;
  try {
    st = (await deps.connection.getSignatureStatuses([signature], { searchTransactionHistory: true })).value[0];
  } catch {
    throw new ApiError(503, "rpc_unavailable", "Solana RPC unavailable; retry shortly");
  }
  if (!st) return base;
  if (st.err) return { ...base, status: "failed", slot: st.slot, error: JSON.stringify(st.err) };
  const level = st.confirmationStatus === "finalized" ? "finalized" : st.confirmationStatus === "confirmed" ? "confirmed" : "pending";
  if (level === "pending") return { ...base, status: "pending", slot: st.slot };

  let tx: ParsedTransactionWithMeta | null;
  try {
    tx = await deps.connection.getParsedTransaction(signature, { commitment: "confirmed", maxSupportedTransactionVersion: 0 });
  } catch {
    throw new ApiError(503, "rpc_unavailable", "Solana RPC unavailable; retry shortly");
  }
  if (!tx) return { ...base, status: "pending", slot: st.slot }; // RPC delay: status visible before tx body
  if (tx.meta?.err) return { ...base, status: "failed", slot: tx.slot, error: JSON.stringify(tx.meta.err) };

  const ours = tx.transaction.message.instructions.find((i) => i.programId.equals(PROGRAM_ID));
  if (!ours || !("data" in ours)) throw new ApiError(422, "not_chebler", "Transaction does not invoke the Chebler program");
  const decoded = ixCoder.decode(Buffer.from(bs58.decode(ours.data)));
  const name = decoded?.name ?? "unknown";
  // The agreement account is the first account for every agreement instruction except
  // create_and_fund (third) and consent (second, not an agreement).
  const idx = name === "create_and_fund" ? 2 : name === "consent_review" || name === "revoke_consent" ? -1 : 0;
  const agreement = idx >= 0 ? ours.accounts[idx]?.toBase58() ?? null : null;

  const pre = new Map<string, bigint>();
  const decs = new Map<string, number>();
  for (const b of tx.meta?.preTokenBalances ?? []) {
    const k = `${b.owner}|${b.mint}`;
    pre.set(k, (pre.get(k) ?? 0n) + BigInt(b.uiTokenAmount.amount));
    decs.set(b.mint, b.uiTokenAmount.decimals);
  }
  const post = new Map<string, bigint>();
  for (const b of tx.meta?.postTokenBalances ?? []) {
    const k = `${b.owner}|${b.mint}`;
    post.set(k, (post.get(k) ?? 0n) + BigInt(b.uiTokenAmount.amount));
    decs.set(b.mint, b.uiTokenAmount.decimals);
  }
  const transfers: Receipt["transfers"] = [];
  for (const k of new Set([...pre.keys(), ...post.keys()])) {
    const delta = (post.get(k) ?? 0n) - (pre.get(k) ?? 0n);
    if (delta === 0n) continue;
    const [owner, mint] = k.split("|");
    transfers.push({ owner, mint, delta: delta.toString(), decimals: decs.get(mint) ?? 0 });
  }
  return { ...base, status: level, slot: tx.slot, blockTime: tx.blockTime ?? null, instruction: name, agreement, transfers };
}
