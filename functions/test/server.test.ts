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
