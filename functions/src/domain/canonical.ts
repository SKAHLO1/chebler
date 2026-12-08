import { createHash } from "node:crypto";
import { PublicKey } from "@solana/web3.js";
import { parseBaseUnits } from "./units";

/** See spec/canonical-encoding.md. Verified against spec/golden/*.json. */
export const TERMS_DOMAIN = Buffer.from("CHEBLER_TERMS_V1", "ascii");
export const POLICY_DOMAIN = Buffer.from("CHEBLER_EVIDENCE_POLICY_V1", "ascii");
export const TERMS_SCHEMA_VERSION = 1;

export interface Terms {
  programId: string;
  offerId: string; // 32 hex chars
  sponsor: string;
  contributor: string;
  reviewer: string;
  projectMint: string;
  stableMint: string;
  projectAmount: string; // base units
  stableAmount: string;
  fallbackStableAmount: string;
  acceptDeadline: string; // unix seconds
  deliverDeadline: string;
  reviewDuration: string; // seconds
  disputeDuration: string;
  evidencePolicyHash: string; // 64 hex chars
}

export interface EvidencePolicy {
  retentionDays: number;
  maxBytes: string;
  mimeTypes: string[];
  briefDigest: string; // 64 hex chars, zeros if none
}

const I64_MIN = -(1n << 63n);
const I64_MAX = (1n << 63n) - 1n;

function hexBytes(h: string, len: number, name: string): Buffer {
  if (!new RegExp(`^[0-9a-f]{${len * 2}}$`).test(h)) throw new Error(`${name} must be ${len} lowercase hex bytes`);
  return Buffer.from(h, "hex");
}

function key(k: string): Buffer {
  return new PublicKey(k).toBuffer();
}

function u64(v: bigint): Buffer {
  const b = Buffer.alloc(8);
  b.writeBigUInt64LE(v);
  return b;
}

function i64(s: string, name: string): Buffer {
  if (!/^-?[0-9]{1,19}$/.test(s)) throw new Error(`${name} must be an integer string`);
  const v = BigInt(s);
  if (v < I64_MIN || v > I64_MAX) throw new Error(`${name} out of i64 range`);
  const b = Buffer.alloc(8);
  b.writeBigInt64LE(v);
  return b;
}

export function termsPreimage(t: Terms): Buffer {
  const ver = Buffer.alloc(2);
  ver.writeUInt16LE(TERMS_SCHEMA_VERSION);
  const out = Buffer.concat([
    TERMS_DOMAIN,
    ver,
    key(t.programId),
    hexBytes(t.offerId, 16, "offerId"),
    key(t.sponsor),
    key(t.contributor),
    key(t.reviewer),
    key(t.projectMint),
    key(t.stableMint),
    u64(parseBaseUnits(t.projectAmount)),
    u64(parseBaseUnits(t.stableAmount)),
    u64(parseBaseUnits(t.fallbackStableAmount)),
    i64(t.acceptDeadline, "acceptDeadline"),
    i64(t.deliverDeadline, "deliverDeadline"),
    i64(t.reviewDuration, "reviewDuration"),
    i64(t.disputeDuration, "disputeDuration"),
    hexBytes(t.evidencePolicyHash, 32, "evidencePolicyHash"),
  ]);
  if (out.length !== 314) throw new Error("terms preimage length");
  return out;
}

export function termsHash(t: Terms): string {
  return createHash("sha256").update(termsPreimage(t)).digest("hex");
}

export function evidencePolicyPreimage(p: EvidencePolicy): Buffer {
  const head = Buffer.alloc(14);
  head.writeUInt32LE(p.retentionDays, 0);
  head.writeBigUInt64LE(parseBaseUnits(p.maxBytes), 4);
  head.writeUInt16LE(p.mimeTypes.length, 12);
  const mimes = p.mimeTypes.map((m) => {
    const mb = Buffer.from(m, "utf8");
    const l = Buffer.alloc(2);
    l.writeUInt16LE(mb.length);
    return Buffer.concat([l, mb]);
  });
  return Buffer.concat([POLICY_DOMAIN, head, ...mimes, hexBytes(p.briefDigest, 32, "briefDigest")]);
}

export function evidencePolicyHash(p: EvidencePolicy): string {
  return createHash("sha256").update(evidencePolicyPreimage(p)).digest("hex");
}

export function sha256Hex(b: Buffer | string): string {
  return createHash("sha256").update(b).digest("hex");
}
