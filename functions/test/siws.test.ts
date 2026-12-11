import { describe, expect, it } from "vitest";
import { siwsFields, siwsMessageOk } from "../src/auth/routes";
import { env } from "../src/config";

const addr = "7T6jtaKdY1UDeUvbkVZubJDuU8BPdwgqutcdqMz7GQKS";
const nonce = "4Xq7mNs2Lk9PqR3tV8wYz1";

function walletMessage(over: Partial<{ domain: string; address: string; nonce: string; chain: string }> = {}): string {
  const f = siwsFields(nonce, new Date(0), new Date(300_000));
  return [
    `${over.domain ?? f.domain} wants you to sign in with your Solana account:`,
    over.address ?? addr,
    "",
    f.statement,
    "",
    `URI: ${f.uri}`,
    `Version: ${f.version}`,
    `Chain ID: ${over.chain ?? f.chainId}`,
    `Nonce: ${over.nonce ?? nonce}`,
    `Issued At: ${f.issuedAt}`,
    `Expiration Time: ${f.expirationTime}`,
  ].join("\n");
}

describe("Sign-In-With-Solana message check", () => {
  it("accepts the message a wallet builds from our fields", () => {
    expect(siwsFields(nonce, new Date(0), new Date(1)).domain).toBe(env.authDomain);
    expect(siwsMessageOk(walletMessage(), addr, nonce)).toBe(true);
    expect(siwsMessageOk(walletMessage({ chain: env.cluster }), addr, nonce)).toBe(true);
  });

  it("rejects another domain, address, nonce or cluster", () => {
    expect(siwsMessageOk(walletMessage({ domain: "evil.example" }), addr, nonce)).toBe(false);
    expect(siwsMessageOk(walletMessage({ address: "So11111111111111111111111111111111111111112" }), addr, nonce)).toBe(false);
    expect(siwsMessageOk(walletMessage({ nonce: "other-nonce-000000000" }), addr, nonce)).toBe(false);
    expect(siwsMessageOk(walletMessage({ chain: "solana:mainnet" }), addr, nonce)).toBe(false);
    expect(siwsMessageOk(walletMessage() + `\nNonce: ${nonce}`, addr, nonce)).toBe(false);
  });
});
