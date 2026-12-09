import { describe, expect, it } from "vitest";
import { evidencePaths, s3ConfigFromEnv, s3Store } from "../src/storage";

const cfg = { endpoint: "https://s3.us-west-004.backblazeb2.com", region: "us-west-004", bucket: "chebler-evidence", accessKeyId: "AKIDEXAMPLE", secretAccessKey: "test-secret-not-real" };

describe("S3-compatible evidence store", () => {
  it("signs a short-lived PUT for the staging key bound to the content type", async () => {
    const { staging } = evidencePaths("Pda1111", "ab".repeat(16));
    const { url, headers } = await s3Store(cfg).signedPut(staging, "application/pdf", Date.now() + 15 * 60_000);
    const u = new URL(url);
    expect(u.host).toBe("s3.us-west-004.backblazeb2.com");
    expect(u.pathname).toBe(`/chebler-evidence/${staging}`);
    expect(u.searchParams.get("X-Amz-Expires")).toBe("900");
    expect(u.searchParams.get("X-Amz-SignedHeaders")).toContain("content-type");
    expect(url).not.toMatch(/x-amz-checksum|x-amz-sdk-checksum/i);
    expect(headers).toEqual({ "content-type": "application/pdf" });
  });

  it("signs reads of the final key only", async () => {
    const { final } = evidencePaths("Pda1111", "cd".repeat(16));
    const url = await s3Store(cfg).signedGet(final, Date.now() + 10 * 60_000);
    expect(new URL(url).pathname).toBe(`/chebler-evidence/${final}`);
    expect(final).not.toContain("staging");
  });

  it("needs every EVIDENCE_S3_ setting", () => {
    const env = { EVIDENCE_S3_ENDPOINT: cfg.endpoint, EVIDENCE_S3_REGION: cfg.region, EVIDENCE_S3_BUCKET: cfg.bucket, EVIDENCE_S3_ACCESS_KEY_ID: "a", EVIDENCE_S3_SECRET_ACCESS_KEY: "b" };
    expect(s3ConfigFromEnv(env)).toMatchObject({ bucket: "chebler-evidence" });
    expect(s3ConfigFromEnv({ ...env, EVIDENCE_S3_SECRET_ACCESS_KEY: "" })).toBeUndefined();
  });
});
