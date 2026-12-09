import type { getStorage } from "firebase-admin/storage";

type Bucket = ReturnType<ReturnType<typeof getStorage>["bucket"]>;

/**
 * Private evidence storage. Clients never get list or write access: the API
 * hands out one short-lived signed PUT for a staging key, verifies the bytes,
 * then copies them to a final key only the server writes. Reads are signed
 * GETs of the final key.
 */
export interface EvidenceStore {
  /** Signed single-object upload. The client must send exactly `headers`. */
  signedPut(path: string, contentType: string, expiresAt: number): Promise<{ url: string; headers: Record<string, string> }>;
  signedGet(path: string, expiresAt: number): Promise<string>;
  stat(path: string): Promise<{ size: string; contentType: string } | null>;
  download(path: string): Promise<Buffer>;
  put(path: string, bytes: Buffer, contentType: string): Promise<void>;
  /** Idempotent: deleting a missing object succeeds. */
  delete(path: string): Promise<void>;
}

/** Firebase / Google Cloud Storage (Blaze deployments and the emulator). */
export function gcsStore(bucket: Bucket): EvidenceStore {
  return {
    async signedPut(path, contentType, expires) {
      const headers = { "content-type": contentType, "x-goog-if-generation-match": "0" };
      const [url] = await bucket.file(path).getSignedUrl({ version: "v4", action: "write", expires, contentType, extensionHeaders: { "x-goog-if-generation-match": "0" } });
      return { url, headers };
    },
    async signedGet(path, expires) {
      const [url] = await bucket.file(path).getSignedUrl({ version: "v4", action: "read", expires });
      return url;
    },
    async stat(path) {
      const f = bucket.file(path);
      const [exists] = await f.exists();
      if (!exists) return null;
      const [meta] = await f.getMetadata();
      return { size: String(meta.size), contentType: String(meta.contentType ?? "") };
    },
    async download(path) {
      const [buf] = await bucket.file(path).download();
      return buf;
    },
    async put(path, bytes, contentType) {
      await bucket.file(path).save(bytes, { contentType, resumable: false });
    },
    async delete(path) {
      await bucket.file(path).delete({ ignoreNotFound: true });
    },
  };
}

/** Staging key the client uploads to, and the final key only the server writes. */
export const evidencePaths = (pda: string, evidenceId: string) => ({
  staging: `agreements/${pda}/staging/${evidenceId}`,
  final: `agreements/${pda}/evidence/${evidenceId}`,
});
