import { afterAll, beforeAll, beforeEach, describe, it } from "vitest";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { assertFails, assertSucceeds, initializeTestEnvironment, type RulesTestEnvironment } from "@firebase/rules-unit-testing";
import { doc, getDoc, setDoc, updateDoc, collection, getDocs } from "firebase/firestore";
import { ref, getBytes, listAll, uploadBytes } from "firebase/storage";

/** Client SDK rules: role isolation for drafts, versions, evidence and files. */
let env: RulesTestEnvironment;
const S = "Sponsor1111111111111111111111111111111111111";
const C = "Contrib1111111111111111111111111111111111111";
const R = "Review11111111111111111111111111111111111111";
const X = "Stranger111111111111111111111111111111111111";
const PDA = "Agreement11111111111111111111111111111111111";
const OTHER = "OtherAgreement1111111111111111111111111111111";

const as = (uid: string) => env.authenticatedContext(uid, { wallet: uid });

beforeAll(async () => {
  env = await initializeTestEnvironment({
    projectId: "demo-chebler",
    firestore: { rules: readFileSync(join(__dirname, "../../../firebase/firestore.rules"), "utf8") },
    storage: { rules: readFileSync(join(__dirname, "../../../firebase/storage.rules"), "utf8") },
  });
});
afterAll(async () => env?.cleanup());

beforeEach(async () => {
  await env.clearFirestore();
  await env.clearStorage();
  await env.withSecurityRulesDisabled(async (ctx) => {
    const db = ctx.firestore();
    await setDoc(doc(db, "offers/shared"), { members: [S, C, R], sponsor: S });
    await setDoc(doc(db, "offers/shared/versions/1"), { version: 1, termsHash: "aa" });
    await setDoc(doc(db, "offers/draft"), { members: [S], sponsor: S, shared: false });
    await setDoc(doc(db, "offers/draft/versions/1"), { version: 1 });
    await setDoc(doc(db, `agreements/${PDA}`), { members: [S, C, R] });
    await setDoc(doc(db, `agreements/${PDA}/evidence/e1`), { sha256: "bb", uploader: C });
    await setDoc(doc(db, `agreements/${OTHER}`), { members: [S, X, R] });
    await setDoc(doc(db, "authNonces/n1"), { address: C });
    await setDoc(doc(db, `users/${C}/devices/d1`), { token: "t" });
    const st = ctx.storage();
    await uploadBytes(ref(st, `agreements/${PDA}/evidence/e1`), new Uint8Array([1, 2, 3]));
    await uploadBytes(ref(st, `agreements/${OTHER}/evidence/e9`), new Uint8Array([9]));
  });
});

describe("drafts and offer versions", () => {
  it("private drafts are visible only to their creator", async () => {
    await assertSucceeds(getDoc(doc(as(S).firestore(), "offers/draft")));
    await assertFails(getDoc(doc(as(C).firestore(), "offers/draft")));
    await assertFails(getDoc(doc(as(C).firestore(), "offers/draft/versions/1")));
  });
  it("members read shared offers and versions; strangers cannot", async () => {
    for (const w of [S, C, R]) await assertSucceeds(getDoc(doc(as(w).firestore(), "offers/shared/versions/1")));
    await assertFails(getDoc(doc(as(X).firestore(), "offers/shared")));
    await assertFails(getDoc(doc(env.unauthenticatedContext().firestore(), "offers/shared")));
  });
  it("signed terms cannot be edited from any client", async () => {
    for (const w of [S, C, R]) {
      await assertFails(updateDoc(doc(as(w).firestore(), "offers/shared/versions/1"), { termsHash: "evil" }));
      await assertFails(setDoc(doc(as(w).firestore(), "offers/shared/versions/2"), { version: 2 }));
      await assertFails(updateDoc(doc(as(w).firestore(), "offers/shared"), { members: [w] }));
    }
  });
  it("a token not bound to its wallet is rejected", async () => {
    await assertFails(getDoc(doc(env.authenticatedContext(S, { wallet: X }).firestore(), "offers/shared")));
  });
});

describe("agreements and evidence metadata", () => {
  it("only members read the projection and evidence metadata", async () => {
    await assertSucceeds(getDoc(doc(as(R).firestore(), `agreements/${PDA}/evidence/e1`)));
    await assertFails(getDoc(doc(as(X).firestore(), `agreements/${PDA}/evidence/e1`)));
    await assertFails(getDoc(doc(as(C).firestore(), `agreements/${OTHER}`)));
  });
  it("no client can write chain projections (no client-declared paid flag)", async () => {
    await assertFails(updateDoc(doc(as(C).firestore(), `agreements/${PDA}`), { state: "Closed", paid: true }));
    await assertFails(setDoc(doc(as(C).firestore(), `agreements/${PDA}/evidence/e2`), { sha256: "cc" }));
  });
  it("server-only collections are closed", async () => {
    await assertFails(getDoc(doc(as(C).firestore(), "authNonces/n1")));
    await assertFails(getDocs(collection(as(C).firestore(), "notifications")));
  });
  it("device tokens are private to their owner", async () => {
    await assertSucceeds(getDoc(doc(as(C).firestore(), `users/${C}/devices/d1`)));
    await assertFails(getDoc(doc(as(S).firestore(), `users/${C}/devices/d1`)));
    await assertFails(setDoc(doc(as(C).firestore(), `users/${C}/devices/d2`), { token: "x" }));
  });
});

describe("evidence files (Storage)", () => {
  it("members can read; others cannot; nobody can list or write", async () => {
    await assertSucceeds(getBytes(ref(as(R).storage(), `agreements/${PDA}/evidence/e1`)));
    await assertFails(getBytes(ref(as(X).storage(), `agreements/${PDA}/evidence/e1`)));
    // cross-job: a member of PDA cannot read OTHER's evidence
    await assertFails(getBytes(ref(as(C).storage(), `agreements/${OTHER}/evidence/e9`)));
    await assertFails(listAll(ref(as(C).storage(), `agreements/${PDA}/evidence`)));
    await assertFails(uploadBytes(ref(as(C).storage(), `agreements/${PDA}/evidence/new`), new Uint8Array([1])));
  });
});
