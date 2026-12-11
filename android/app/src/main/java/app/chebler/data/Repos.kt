package app.chebler.data

import androidx.activity.ComponentActivity
import app.chebler.wallet.WalletPort
import app.chebler.wallet.WalletResult
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/**
 * Wallet-bound API session. A different wallet address always means a new
 * challenge signed by that wallet; sessions are never carried across wallets.
 */
class SessionManager(private val api: Api, private val store: SessionStore, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = Mutex()

    fun current(wallet: String?): Session? = wallet?.let { store.load(it) }?.takeIf { it.expiresAtMs > now() + 60_000 }

    /** A usable session without opening the wallet, refreshing if possible. */
    suspend fun silent(wallet: String): Session? = lock.withLock {
        val s = store.load(wallet) ?: return null
        if (s.expiresAtMs > now() + 60_000) return s
        return runCatching { api.refresh(s, now()) }.getOrNull()?.also(store::save)
    }

    /** Sign a server challenge with the wallet. Only called from an explicit user action. */
    suspend fun signIn(host: ComponentActivity, wallet: WalletPort, address: String): WalletResult<Session> = lock.withLock {
        val ch = api.challenge(address)
        when (val r = wallet.signMessage(host, address, ch.message.toByteArray(Charsets.UTF_8))) {
            is WalletResult.Ok -> {
                val s = api.verify(address, ch.nonce, app.chebler.core.b58(r.value), now())
                store.save(s)
                WalletResult.Ok(s)
            }
            WalletResult.Cancelled -> WalletResult.Cancelled
            is WalletResult.Declined -> r
            is WalletResult.Failed -> r
        }
    }

    /**
     * Connect the wallet and sign the server challenge in one wallet visit. The challenge is requested
     * for the address the wallet just approved, inside the same session.
     */
    suspend fun connectAndSignIn(host: ComponentActivity, wallet: WalletPort): WalletResult<Session> = lock.withLock {
        var ch: Api.Challenge? = null
        when (val r = wallet.connectAndSign(host) { addr -> api.challenge(addr).also { ch = it }.message.toByteArray(Charsets.UTF_8) }) {
            is WalletResult.Ok -> {
                val (addr, sig) = r.value
                val s = api.verify(addr, ch!!.nonce, app.chebler.core.b58(sig), now())
                store.save(s)
                WalletResult.Ok(s)
            }
            WalletResult.Cancelled -> WalletResult.Cancelled
            is WalletResult.Declined -> r
            is WalletResult.Failed -> r
        }
    }

    fun forgetAll() = store.clearAll()
}

/** Market view with an offline/stale fallback; never blocks a payment action. */
class MarketRepo(private val api: Api, private val cache: SnapshotCache, private val now: () -> Long = System::currentTimeMillis) {
    data class View(val json: JSONObject?, val fromDeviceCache: Boolean, val observedAtMs: Long?, val error: String?)

    suspend fun load(mint: String, amount: String): View {
        if (!api.configured) return View(null, false, null, "Market data needs the Chebler API, which this build does not configure.")
        return try {
            val j = api.market(mint, amount)
            cache.putMarket(mint, amount, j, now())
            View(j, false, now(), null)
        } catch (e: Exception) {
            val c = cache.getMarket(mint, amount)
            val msg = when (e) {
                is ServerSlowException -> "Server waking up; showing the last saved data"
                is OfflineException -> "Offline"
                is HttpException -> if (e.status == 429) "Market provider rate-limited; retry in ${e.retryAfterSec ?: 60}s" else e.message
                else -> "Market data unavailable"
            }
            if (c != null) View(c.first, true, c.second, "$msg. Showing data saved on this device.") else View(null, false, null, msg)
        }
    }
}
