package app.chebler.data

import app.chebler.core.Units
import app.chebler.core.hexToBytes
import app.chebler.core.sha256
import app.chebler.core.toHex
import org.json.JSONObject

/** Upload states. "Uploaded" is never "delivered": delivery needs the wallet-signed submit. */
sealed interface EvidenceState {
    data object Idle : EvidenceState
    data class Uploading(val progress: Float) : EvidenceState
    data class Uploaded(val evidenceId: String, val sha256: String, val sizeBytes: Long, val mimeType: String) : EvidenceState {
        val digest: ByteArray get() = sha256.hexToBytes()
        val id: ByteArray get() = evidenceId.hexToBytes()
    }
    data class Failed(val message: String, val retryable: Boolean) : EvidenceState
}

class EvidenceService(private val api: Api, private val config: AppConfig) {
    fun check(mimeType: String, size: Long): String? = when {
        mimeType !in config.evidenceMimeTypes -> "This file type isn't allowed. Allowed: ${config.evidenceMimeTypes.joinToString()}"
        size <= 0 -> "The file is empty"
        size.toBigInteger() > Units.parseBase(config.maxEvidenceBytes) -> "The file is larger than ${config.maxEvidenceBytes.toLong() / (1024 * 1024)} MiB"
        else -> null
    }

    /**
     * Stage → PUT → finalize. Each attempt gets a fresh opaque ID, so a failed or
     * corrupted upload never blocks a retry and is never mistaken for delivery.
     */
    suspend fun upload(
        session: Session,
        pda: String,
        purpose: String,
        bytes: ByteArray,
        mimeType: String,
        acknowledgedRetentionDays: Long,
        onState: (EvidenceState) -> Unit,
    ): EvidenceState {
        check(mimeType, bytes.size.toLong())?.let { return EvidenceState.Failed(it, false).also(onState) }
        val digest = sha256(bytes).toHex()
        return try {
            onState(EvidenceState.Uploading(0f))
            val staged = api.stageEvidence(session, pda, JSONObject().put("purpose", purpose).put("mimeType", mimeType)
                .put("sizeBytes", bytes.size.toString()).put("sha256", digest).put("acknowledgedRetentionDays", acknowledgedRetentionDays))
            val hdr = staged.optJSONObject("headers")?.let { h -> h.keys().asSequence().associateWith { h.getString(it) } } ?: emptyMap()
            api.upload(staged.getString("uploadUrl"), hdr, bytes) { onState(EvidenceState.Uploading(it)) }
            val fin = api.finalizeEvidence(session, pda, staged.getString("evidenceId"))
            if (fin.getString("sha256") != digest) return EvidenceState.Failed("Server checksum differs from your file; retry.", true).also(onState)
            EvidenceState.Uploaded(fin.getString("evidenceId"), digest, bytes.size.toLong(), mimeType).also(onState)
        } catch (e: HttpException) {
            EvidenceState.Failed(if (e.code == "checksum_mismatch") "The upload was corrupted in transit. Retry." else e.message, e.status !in listOf(403, 413, 415)).also(onState)
        } catch (e: OfflineException) {
            EvidenceState.Failed("Offline during upload. Retry when connected.", true).also(onState)
        }
    }
}
