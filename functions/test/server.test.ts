import { describe, expect, it } from "vitest";
import request from "supertest";
import { createServer, serviceAccountFromEnv } from "../src/server";
import { fakeDeps } from "./fakes";

describe("standalone server", () => {
  it("accepts a raw or base64 service account and rejects anything else", () => {
    const sa = { type: "service_account", project_id: "p", private_key: "k", client_email: "e@p.iam.gserviceaccount.com" };
    expect(serviceAccountFromEnv(JSON.stringify(sa)).project_id).toBe("p");
    expect(serviceAccountFromEnv(Buffer.from(JSON.stringify(sa)).toString("base64")).project_id).toBe("p");
    expect(() => serviceAccountFromEnv(JSON.stringify({ type: "authorized_user" }))).toThrow(/not a service account/);
    expect(() => serviceAccountFromEnv(undefined)).toThrow(/not set/);
  });

  it("hides the cron endpoint without the exact bearer secret", async () => {
    const secret = "s".repeat(40);
    const app = createServer(fakeDeps(), secret, ((_req: unknown, res: { status: (n: number) => { end: () => void } }) => res.status(418).end()) as never);
    await request(app).post("/internal/cron").expect(404);
    await request(app).post("/internal/cron").set("authorization", `Bearer ${"s".repeat(39)}`).expect(404);
    await request(app).post("/internal/cron").set("authorization", `Bearer ${secret}x`).expect(404);
    const off = createServer(fakeDeps(), undefined, ((_req: unknown, res: { status: (n: number) => { end: () => void } }) => res.status(418).end()) as never);
    await request(off).post("/internal/cron").set("authorization", "Bearer undefined").expect(404);
    // everything else goes to the API
    await request(app).get("/health").expect(418);
  });
});

describe("digital asset links", () => {
  it("vouches for the configured Android app so wallets can verify Chebler's identity", async () => {
    const { createApp } = await import("../src/app");
    const { env } = await import("../src/config");
    const res = await request(createApp(fakeDeps(), {} as never)).get("/.well-known/assetlinks.json").expect(200).expect("content-type", /application\/json/);
    expect(res.body).toHaveLength(1);
    expect(res.body[0].target).toEqual({
      namespace: "android_app",
      package_name: "app.chebler1.devnet",
      sha256_cert_fingerprints: env.androidApp.sha256CertFingerprints,
    });
    expect(res.body[0].relation).toContain("delegate_permission/common.handle_all_urls");
    expect(env.androidApp.sha256CertFingerprints.every((f) => /^([0-9A-F]{2}:){31}[0-9A-F]{2}$/.test(f))).toBe(true);
  });
});
