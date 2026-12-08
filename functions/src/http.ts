import type { NextFunction, Request, Response } from "express";
import { z } from "zod";
import { PublicKey } from "@solana/web3.js";
import type { Deps } from "./deps";
import { isBaseUnits } from "./domain/units";

export class ApiError extends Error {
  constructor(public status: number, public code: string, message: string, public details?: unknown) {
    super(message);
  }
}

export const zAddress = z.string().refine((s) => {
  try {
    return new PublicKey(s).toBase58() === s;
  } catch {
    return false;
  }
}, "must be a base58 public key");
export const zBaseUnits = z.string().refine(isBaseUnits, "must be a base-unit integer string (no decimals, no exponent)");
export const zHex = (bytes: number) => z.string().regex(new RegExp(`^[0-9a-f]{${bytes * 2}}$`), `must be ${bytes} lowercase hex bytes`);
export const zUnix = z.string().regex(/^[0-9]{1,12}$/, "must be unix seconds as a string");

export function parse<T extends z.ZodTypeAny>(schema: T, data: unknown): z.infer<T> {
  const r = schema.safeParse(data);
  if (!r.success) throw new ApiError(400, "invalid_request", "Request failed validation", z.treeifyError(r.error));
  return r.data;
}

export type Handler = (req: Request, res: Response) => Promise<unknown>;
export const wrap = (h: Handler) => (req: Request, res: Response, next: NextFunction) => h(req, res).catch(next);

export function errorHandler(err: unknown, _req: Request, res: Response, _next: NextFunction) {
  if (err instanceof ApiError) {
    res.status(err.status).json({ error: { code: err.code, message: err.message, details: err.details } });
    return;
  }
  // Never echo internals (which may include RPC URLs or keys) to clients.
  console.error("unhandled", err instanceof Error ? err.message : err);
  res.status(500).json({ error: { code: "internal", message: "Internal error" } });
}

declare module "express-serve-static-core" {
  interface Request {
    wallet?: string;
  }
}

/** Requires a Firebase ID token whose uid is the wallet address (set at sign-in). */
export function requireWallet(deps: Deps) {
  return (req: Request, _res: Response, next: NextFunction) => {
    const m = /^Bearer (.+)$/.exec(req.header("authorization") ?? "");
    if (!m) return next(new ApiError(401, "unauthenticated", "Sign in with your wallet first"));
    deps.auth
      .verifyIdToken(m[1], true)
      .then((decoded) => {
        if (decoded.wallet !== decoded.uid) throw new Error("token not wallet-bound");
        req.wallet = decoded.uid;
        next();
      })
      .catch(() => next(new ApiError(401, "unauthenticated", "Session expired or invalid; sign in again")));
  };
}

export function walletOf(req: Request): string {
  if (!req.wallet) throw new ApiError(401, "unauthenticated", "Sign in with your wallet first");
  return req.wallet;
}
