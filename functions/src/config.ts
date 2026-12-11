import { PublicKey } from "@solana/web3.js";
import devnet from "./env/devnet.json";

export type MintRole = "stable" | "project";

export interface MintMapping {
  role: MintRole;
  label: string;
  symbol: string;
  devnetMint: string;
  decimals: number;
  mainnetReference: { mint: string; symbol: string; decimals: number };
}

export interface EnvConfig {
  schemaVersion: number;
  configVersion: string;
  cluster: "devnet";
  rpcUrl: string;
  explorerBase: string;
  programId: string;
  configAdmin: string;
  configAddress: string;
  authDomain: string;
  /** The Android app whose identity the authDomain vouches for (Digital Asset Links). */
  androidApp: { packageName: string; sha256CertFingerprints: string[] };
  mints: MintMapping[];
  limits: { minWindowSecs: number; maxWindowSecs: number; maxHorizonSecs: number; maxConsentSecs: number };
  evidencePolicy: { retentionDays: number; maxBytes: string; mimeTypes: string[] };
}

export const env = devnet as EnvConfig;
export const PROGRAM_ID = new PublicKey(env.programId);

export function rpcUrl(): string {
  return process.env.SOLANA_RPC_URL || env.rpcUrl;
}

/** Settlement mints only come from the allowlist; a ticker is never identity. */
export function mappingByDevnetMint(mint: string): MintMapping | undefined {
  return env.mints.find((m) => m.devnetMint && m.devnetMint === mint);
}

export function mappingByReferenceMint(mint: string): MintMapping | undefined {
  return env.mints.find((m) => m.mainnetReference.mint === mint);
}

export function explorerTx(sig: string): string {
  return `${env.explorerBase}/tx/${sig}?cluster=devnet`;
}

export function explorerAddress(addr: string): string {
  return `${env.explorerBase}/address/${addr}?cluster=devnet`;
}
