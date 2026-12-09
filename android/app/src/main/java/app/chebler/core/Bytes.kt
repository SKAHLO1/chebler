package app.chebler.core

import com.funkatronics.encoders.Base58
import java.io.ByteArrayOutputStream
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest

fun sha256(vararg parts: ByteArray): ByteArray {
    val md = MessageDigest.getInstance("SHA-256")
    parts.forEach { md.update(it) }
    return md.digest()
}

fun ByteArray.toHex(): String = joinToString("") { "%02x".format(it) }

fun String.hexToBytes(): ByteArray {
    require(length % 2 == 0 && all { it in '0'..'9' || it in 'a'..'f' }) { "not lowercase hex" }
    return chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

fun b58(bytes: ByteArray): String = Base58.encodeToString(bytes)
fun unb58(s: String): ByteArray = Base58.decode(s)

/** A 32-byte Solana address. */
@JvmInline
value class Pubkey(val bytes: ByteArray) {
    init {
        require(bytes.size == 32) { "public key must be 32 bytes" }
    }
    val base58: String get() = b58(bytes)
    override fun toString(): String = base58
    fun same(other: Pubkey) = bytes.contentEquals(other.bytes)

    companion object {
        fun of(s: String): Pubkey = Pubkey(unb58(s))
        fun parseOrNull(s: String): Pubkey? = runCatching { of(s.trim()) }.getOrNull()
        val SYSTEM = of("11111111111111111111111111111111")
        val TOKEN = of("TokenkegQfeZyiNwAJbNbGKPFXCWuBvf9Ss623VQ5DA")
        val ASSOCIATED_TOKEN = of("ATokenGPvbdGVxr1b2hvZbsiqW5xWH25efTNsLJA8knL")
    }
}

fun shortAddress(s: String): String = if (s.length > 10) "${s.take(4)}…${s.takeLast(4)}" else s

/** Little-endian writer for Borsh / canonical encodings. */
class LeWriter {
    private val out = ByteArrayOutputStream()
    fun bytes(b: ByteArray) = apply { out.write(b) }
    fun u8(v: Int) = apply { out.write(v and 0xff) }
    fun u16(v: Int) = apply { bytes(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()) }
    fun u32(v: Long) = apply { bytes(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v.toInt()).array()) }
    fun i64(v: Long) = apply { bytes(ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()) }
    fun u64(v: BigInteger) = apply {
        require(v.signum() >= 0 && v.bitLength() <= 64) { "u64 out of range" }
        i64(v.toLong())
    }
    fun toByteArray(): ByteArray = out.toByteArray()
}

/** Little-endian reader for Borsh account data. */
class LeReader(private val b: ByteArray, var pos: Int = 0) {
    private fun buf(n: Int): ByteBuffer {
        require(pos + n <= b.size) { "account data too short" }
        return ByteBuffer.wrap(b, pos, n).order(ByteOrder.LITTLE_ENDIAN).also { pos += n }
    }
    fun u8(): Int = buf(1).get().toInt() and 0xff
    fun u32(): Long = buf(4).int.toLong() and 0xffffffffL
    fun i64(): Long = buf(8).long
    fun u64(): BigInteger {
        val v = i64()
        return if (v >= 0) BigInteger.valueOf(v) else BigInteger.valueOf(v).add(BigInteger.ONE.shiftLeft(64))
    }
    fun bytes(n: Int): ByteArray = ByteArray(n).also { buf(n).get(it) }
    fun pubkey(): Pubkey = Pubkey(bytes(32))
}
