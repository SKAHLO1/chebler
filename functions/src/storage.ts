import { DeleteObjectCommand, GetObjectCommand, HeadObjectCommand, PutObjectCommand, S3Client } from "@aws-sdk/client-s3";
import { getSignedUrl } from "@aws-sdk/s3-request-presigner";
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

export interface S3Config {
  endpoint: string;
  region: string;
  bucket: string;
  accessKeyId: string;
  secretAccessKey: string;
}

/** Reads EVIDENCE_S3_* settings; undefined when any is missing. */
export function s3ConfigFromEnv(e: NodeJS.ProcessEnv = process.env): S3Config | undefined {
  const c = {
    endpoint: e.EVIDENCE_S3_ENDPOINT ?? "",
    region: e.EVIDENCE_S3_REGION ?? "",
    bucket: e.EVIDENCE_S3_BUCKET ?? "",
    accessKeyId: e.EVIDENCE_S3_ACCESS_KEY_ID ?? "",
    secretAccessKey: e.EVIDENCE_S3_SECRET_ACCESS_KEY ?? "",
  };
  return Object.values(c).every(Boolean) ? c : undefined;
}

/**
 * Any S3-compatible private bucket (Backblaze B2, Cloudflare R2, Supabase,
 * MinIO). Checksums are only sent when required, since several providers
 * reject the SDK's default CRC headers on presigned requests.
 */
export function s3Store(cfg: S3Config, client = s3Client(cfg)): EvidenceStore {
  const secs = (expiresAt: number) => Math.max(1, Math.min(7 * 86_400, Math.floor((expiresAt - Date.now()) / 1000)));
  return {
    async signedPut(path, contentType, expiresAt) {
      const url = await getSignedUrl(client, new PutObjectCommand({ Bucket: cfg.bucket, Key: path, ContentType: contentType }), {
        expiresIn: secs(expiresAt),
        signableHeaders: new Set(["content-type"]),
      });
      return { url, headers: { "content-type": contentType } };
    },
    async signedGet(path, expiresAt) {
      return getSignedUrl(client, new GetObjectCommand({ Bucket: cfg.bucket, Key: path }), { expiresIn: secs(expiresAt) });
    },
    async stat(path) {
      try {
        const h = await client.send(new HeadObjectCommand({ Bucket: cfg.bucket, Key: path }));
        return { size: String(h.ContentLength ?? 0), contentType: h.ContentType ?? "" };
      } catch (e) {
        if (isNotFound(e)) return null;
        throw e;
      }
    },
    async download(path) {
      const o = await client.send(new GetObjectCommand({ Bucket: cfg.bucket, Key: path }));
      return Buffer.from(await o.Body!.transformToByteArray());
    },
    async put(path, bytes, contentType) {
      await client.send(new PutObjectCommand({ Bucket: cfg.bucket, Key: path, Body: bytes, ContentType: contentType }));
    },
    async delete(path) {
      try {
        await client.send(new DeleteObjectCommand({ Bucket: cfg.bucket, Key: path }));
      } catch (e) {
        if (!isNotFound(e)) throw e;
      }
    },
  };
}

export function s3Client(cfg: S3Config): S3Client {
  return new S3Client({
    endpoint: cfg.endpoint,
    region: cfg.region,
    forcePathStyle: true,
    credentials: { accessKeyId: cfg.accessKeyId, secretAccessKey: cfg.secretAccessKey },
    requestChecksumCalculation: "WHEN_REQUIRED",
    responseChecksumValidation: "WHEN_REQUIRED",
  });
}

function isNotFound(e: unknown): boolean {
  const x = e as { name?: string; $metadata?: { httpStatusCode?: number } };
  return x?.name === "NotFound" || x?.name === "NoSuchKey" || x?.$metadata?.httpStatusCode === 404;
}

/** Staging key the client uploads to, and the final key only the server writes. */
export const evidencePaths = (pda: string, evidenceId: string) => ({
  staging: `agreements/${pda}/staging/${evidenceId}`,
  final: `agreements/${pda}/evidence/${evidenceId}`,
});
