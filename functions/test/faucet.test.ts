import { describe, expect, it } from "vitest";
import bs58 from "bs58";
import { Keypair } from "@solana/web3.js";
import { faucetFromEnv } from "../src/faucet/routes";

describe("faucet configuration", () => {
  const kp = Keypair.generate();

  it("is off without a key", () => {
    expect(faucetFromEnv({})).toBeUndefined();
    expect(faucetFromEnv({ FAUCET_SECRET_KEY: "  " })).toBeUndefined();
  });

  it("accepts base58 or a JSON byte array, with default amounts", () => {
    for (const key of [bs58.encode(kp.secretKey), JSON.stringify([...kp.secretKey])]) {
      const f = faucetFromEnv({ FAUCET_SECRET_KEY: key })!;
      expect(f.signer.publicKey.toBase58()).toBe(kp.publicKey.toBase58());
      expect(f.amounts).toEqual({ project: 20_000n, stable: 1_500n });
      expect(f.cooldownMs).toBe(24 * 60 * 60 * 1000);
    }
  });

  it("reads bounded whole-token amounts", () => {
    const f = faucetFromEnv({ FAUCET_SECRET_KEY: bs58.encode(kp.secretKey), FAUCET_PROJECT_AMOUNT: "500", FAUCET_STABLE_AMOUNT: "25" })!;
    expect(f.amounts).toEqual({ project: 500n, stable: 25n });
    expect(() => faucetFromEnv({ FAUCET_SECRET_KEY: bs58.encode(kp.secretKey), FAUCET_STABLE_AMOUNT: "1.5" })).toThrow();
    expect(() => faucetFromEnv({ FAUCET_SECRET_KEY: bs58.encode(kp.secretKey), FAUCET_PROJECT_AMOUNT: "1000000" })).toThrow();
  });

  it("rejects malformed keys", () => {
    expect(() => faucetFromEnv({ FAUCET_SECRET_KEY: "not-a-key" })).toThrow();
    expect(() => faucetFromEnv({ FAUCET_SECRET_KEY: bs58.encode(kp.publicKey.toBytes()) })).toThrow();
  });
});
