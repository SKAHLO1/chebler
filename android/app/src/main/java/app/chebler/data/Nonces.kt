package app.chebler.data

import app.chebler.core.DurableNonce
import app.chebler.core.Pubkey
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.IOException

/**
 * Remembers each wallet's durable-nonce account. It only ever improves delivery: whenever it is missing,
 * unreadable or not controlled by the wallet, callers use an ordinary blockhash instead, so payment
 * rights never depend on it or on the server that created it.
 */
open class Nonces(private val rpc: Rpc, private val api: Api, private val kv: KeyValue) {
    private val lock = Mutex()

    /** Ask the API once per wallet to create the account (or name the existing one). Failures are retried later. */
    suspend fun ensure(s: Session) = lock.withLock {
        if (kv.get(key(s.wallet)) != null) return@withLock
        try {
            val address = Pubkey.of(api.createNonce(s))
            val n = read(address)
            if (n != null && n.authority.base58 == s.wallet) kv.put(key(s.wallet), address.base58)
            else android.util.Log.w("CheblerTx", "nonce account refused: not controlled by this wallet")
        } catch (e: IOException) {
            android.util.Log.w("CheblerTx", "nonce setup postponed: ${e.message}")
        } catch (e: IllegalArgumentException) {
            android.util.Log.w("CheblerTx", "nonce setup returned a bad address")
        }
    }

    /** The current nonce for [wallet], or null to use a blockhash. */
    open suspend fun current(wallet: Pubkey): DurableNonce? {
        val address = kv.get(key(wallet.base58))?.let(Pubkey::parseOrNull) ?: return null
        return try {
            repeat(3) {
                val n = read(address)
                if (n == null || !n.authority.same(wallet)) { kv.put(key(wallet.base58), null); return null }
                // A lagging RPC node can still show the value the last transaction spent.
                if (n.value != kv.get(spentKey(address))) return n
                delay(700)
            }
            null
        } catch (e: IOException) { null }
    }

    /** The value held by [account] now, or null if it cannot be read. */
    suspend fun valueOf(account: Pubkey): String? = try { read(account)?.value } catch (e: IOException) { null }

    fun markSpent(account: Pubkey, value: String) = kv.put(spentKey(account), value)

    private suspend fun read(address: Pubkey) = rpc.getAccount(address)?.let { DurableNonce.decode(address, it.owner, it.data) }
    private fun key(wallet: String) = "nonce:$wallet"
    private fun spentKey(account: Pubkey) = "nonce-spent:${account.base58}"
}
