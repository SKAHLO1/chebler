// Replayable devnet scenarios with three independent role wallets.
//   npm run scenario -- approved-claim | silent-sponsor | disputed-job | reviewer-timeout | cancel
//   npm run scenario -- judge --contributor <wallet>   (funds an offer the judge accepts in the app)
// Windows are time-compressed by agreeing short durations at creation; the
// program clock is never bypassed. Every run uses a fresh offer ID.
import { mkdirSync, writeFileSync } from "node:fs";
import { join } from "node:path";
import { Keypair, PublicKey, TransactionInstruction } from "@solana/web3.js";
import { getAccount, getAssociatedTokenAddressSync } from "@solana/spl-token";
import { agreementPda, buildInstruction, decodeAgreement, readProgram, type Action } from "../../functions/src/chain/program";
import { evidencePolicyHash, termsHash, type Terms } from "../../functions/src/domain/canonical";
import { admin, arg, cfg, chainTime, connection, ensureSol, explorerAddr, explorerTx, randomOfferId, REPO, role, send, sha256Hex, waitForChainTime } from "./common";
import { faucet } from "./faucet";

type Step = { step: string; signer: string; signature: string; explorer: string };

const c = cfg();
const pm = c.mints.find((m: any) => m.role === "project");
const sm = c.mints.find((m: any) => m.role === "stable");
const program = readProgram(connection);

async function balances(owner: PublicKey) {
  const read = async (mint: string) => {
    try { return (await getAccount(connection, getAssociatedTokenAddressSync(new PublicKey(mint), owner, true))).amount.toString(); } catch { return "0"; }
  };
  return { [pm.symbol]: await read(pm.devnetMint), [sm.symbol]: await read(sm.devnetMint) };
}

async function view(pda: PublicKey) {
  const info = await connection.getAccountInfo(pda, "confirmed");
  if (!info || info.owner.toBase58() !== c.programId) throw new Error("agreement missing");
  return decodeAgreement(pda.toBase58(), info.data);
}

async function main() {
  const name = process.argv[2];
  const scenarios = ["approved-claim", "silent-sponsor", "disputed-job", "reviewer-timeout", "cancel", "judge"];
  if (!scenarios.includes(name)) throw new Error(`usage: scenario <${scenarios.join("|")}>`);
  const op = admin();
  const sponsor = role("sponsor");
  const contributor = name === "judge" ? null : role("contributor");
  const contributorKey = contributor?.publicKey ?? new PublicKey(arg("contributor") ?? "");
  const reviewer = role("reviewer");
  const anyone = role("anyone");
  for (const k of [sponsor, reviewer, anyone, ...(contributor ? [contributor] : [])]) await ensureSol(op, k.publicKey);
  await ensureSol(op, role("mint-authority").publicKey, 0.05, 0.3);

  const project = 10_000n * 10n ** BigInt(pm.decimals); // illustrative quantities on TEST assets
  const stable = 600n * 10n ** BigInt(sm.decimals);
  const fallback = 250n * 10n ** BigInt(sm.decimals);
  const bal = await balances(sponsor.publicKey);
  if (BigInt(bal[pm.symbol]) < project || BigInt(bal[sm.symbol]) < stable) await faucet(sponsor.publicKey, 20_000, 1_500);

  const now = await chainTime();
  const review = Number(arg("review", "60"));
  const dispute = Number(arg("dispute", "60"));
  const policy = { retentionDays: c.evidencePolicy.retentionDays, maxBytes: c.evidencePolicy.maxBytes, mimeTypes: c.evidencePolicy.mimeTypes, briefDigest: "0".repeat(64) };
  const terms: Terms = {
    programId: c.programId, offerId: randomOfferId(), sponsor: sponsor.publicKey.toBase58(), contributor: contributorKey.toBase58(),
    reviewer: reviewer.publicKey.toBase58(), projectMint: pm.devnetMint, stableMint: sm.devnetMint, projectAmount: project.toString(),
    stableAmount: stable.toString(), fallbackStableAmount: fallback.toString(),
    acceptDeadline: String(now + (name === "judge" ? 86_400 : 600)), deliverDeadline: String(now + (name === "judge" ? 7 * 86_400 : 1_800)),
    reviewDuration: String(review), disputeDuration: String(dispute), evidencePolicyHash: evidencePolicyHash(policy),
  };
  const pda = agreementPda(sponsor.publicKey, Buffer.from(terms.offerId, "hex"));
  const steps: Step[] = [];
  const parties = { sponsor: sponsor.publicKey, contributor: contributorKey, reviewer: reviewer.publicKey };
  const before = { sponsor: await balances(sponsor.publicKey), contributor: await balances(contributorKey) };

  const run = async (step: string, signer: Keypair, action: Action) => {
    const a = action.kind === "consent" || action.kind === "create_and_fund" ? undefined : await view(pda);
    const ix: TransactionInstruction = await buildInstruction(program, action, signer.publicKey, a);
    const sig = await send([ix], signer);
    steps.push({ step, signer: signer.publicKey.toBase58(), signature: sig, explorer: explorerTx(sig) });
    console.log(`✓ ${step.padEnd(28)} ${explorerTx(sig)}`);
  };
  const evidence = (label: string) => {
    const bytes = Buffer.from(`Chebler devnet scenario ${name} ${label} ${terms.offerId}`);
    return { digest: sha256Hex(bytes), id: randomOfferId() };
  };

  console.log(`scenario ${name}: agreement ${pda.toBase58()} (terms ${termsHash(terms).slice(0, 16)}…)`);
  await run("reviewer consents", reviewer, { kind: "consent", terms, expiresAt: now + 3_600 });
  await run("sponsor funds both reserves", sponsor, { kind: "create_and_fund", terms });
  if (name === "judge") {
    console.log(`\nFunded and awaiting acceptance by ${contributorKey.toBase58()}. In the app: Open agreement by address → ${pda.toBase58()}`);
  } else {
    const ck = contributor!;
    await run("contributor accepts", ck, { kind: "accept" });
    if (name === "cancel") {
      await run("sponsor approves cancel", sponsor, { kind: "approve_cancel" });
      await run("contributor approves cancel", ck, { kind: "approve_cancel" });
    } else {
      const ev = evidence("delivery");
      await run("contributor submits delivery", ck, { kind: "submit", evidenceDigest: ev.digest, evidenceId: ev.id });
      if (name === "approved-claim") {
        await run("sponsor approves", sponsor, { kind: "approve" });
        await run("contributor claims stablecoin", ck, { kind: "claim", choice: "stable" });
      } else if (name === "silent-sponsor") {
        await waitForChainTime((await view(pda)).reviewDue, "review window");
        await run("contributor claims project (silent)", ck, { kind: "claim", choice: "project" });
      } else {
        const d = evidence("dispute");
        await run("sponsor opens dispute", sponsor, { kind: "dispute", disputeDigest: d.digest });
        if (name === "disputed-job") {
          await run("reviewer rules for contributor", reviewer, { kind: "rule", award: "contributor" });
          await run("contributor claims project", ck, { kind: "claim", choice: "project" });
        } else {
          await waitForChainTime((await view(pda)).disputeDue, "dispute window");
          await run("anyone executes fallback", anyone, { kind: "fallback" });
        }
      }
    }
  }
  const final = await view(pda);
  const after = { sponsor: await balances(sponsor.publicKey), contributor: await balances(contributorKey) };
  const record = {
    scenario: name, cluster: "devnet", programId: c.programId, agreement: pda.toBase58(), agreementExplorer: explorerAddr(pda.toBase58()),
    parties: Object.fromEntries(Object.entries(parties).map(([k, v]) => [k, v.toBase58()])), terms, termsHash: termsHash(terms),
    steps, finalState: final.state, outcome: final.outcome, paid: final.paid, settledSlot: final.settledSlot,
    balances: { before, after }, note: "Test assets on devnet; no monetary value.", recordedAt: new Date().toISOString(),
  };
  const dir = join(REPO, "scenarios", "runs");
  mkdirSync(dir, { recursive: true });
  const file = join(dir, `${name}.json`);
  writeFileSync(file, JSON.stringify(record, null, 2) + "\n");
  console.log(`\nstate ${final.state} · outcome ${final.outcome} · paid ${JSON.stringify(final.paid)}\nrecorded ${file}`);
}

main().catch((e) => { console.error(e?.logs ?? "", e?.message ?? e); process.exit(1); });
