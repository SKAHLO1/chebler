package app.chebler.data

import androidx.activity.ComponentActivity
import androidx.lifecycle.withResumed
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
    private val challengeLock = Mutex()
    private var ready: app.chebler.wallet.SignInRequest? = null

    private fun usable(r: app.chebler.wallet.SignInRequest) =
        runCatching { java.time.Instant.parse(r.expirationTime).toEpochMilli() }.getOrDefault(0L) > now() + CHALLENGE_MARGIN_MS

    /** Keep one unused sign-in challenge ready. Failures are silent; the real sign-in reports them. */
    suspend fun prefetchChallenge() = challengeLock.withLock {
        if (ready?.let(::usable) != true) ready = try { api.signInChallenge() } catch (e: java.io.IOException) { null }
    }

    /** The prepared challenge (waiting for one already on its way), or a new one. Each is used once. */
    private suspend fun takeChallenge() = challengeLock.withLock {
        val r = ready?.takeIf(::usable)
        ready = null
        r ?: api.signInChallenge()
    }

    fun current(wallet: String?): Session? = wallet?.let { store.load(it) }?.takeIf { it.expiresAtMs > now() + 60_000 }

    /** A usable session without opening the wallet, refreshing if possible. */
    suspend fun silent(wallet: String): Session? = lock.withLock {
        val s = store.load(wallet) ?: return null
        if (s.expiresAtMs > now() + 60_000) return s
        return runCatching { api.refresh(s, now()) }.getOrNull()?.also(store::save)
    }

    /**
     * Sign in with Solana: the wallet approves a fresh connection and signs the server's challenge in
     * the same request, so nothing waits on the network while the wallet is open and no stored
     * authorization has to be reused. [expected] pins the account when re-signing an existing wallet.
     * Only called from an explicit user action.
     */
    suspend fun signIn(host: ComponentActivity, wallet: WalletPort, expected: String?): WalletResult<Session> = lock.withLock {
        val req = takeChallenge()
        when (val r = wallet.signIn(host, req, expected)) {
            is WalletResult.Ok -> {
                // The wallet hands back control before Android treats Chebler as foreground again, and
                // some systems (HyperOS) block a background app's network. Send only once Chebler is
                // in front, and retry a request that never left the phone (it spends no nonce).
                host.lifecycle.withResumed { }
                val s = sendUnsent { api.verify(r.value.address, req.nonce, app.chebler.core.b58(r.value.signature), now(), r.value.signedMessage) }
                store.save(s)
                WalletResult.Ok(s)
            }
            WalletResult.Cancelled -> WalletResult.Cancelled
            is WalletResult.Declined -> r
            is WalletResult.Failed -> r
        }
    }

    /** Connect and sign in with one wallet approval. */
    suspend fun connectAndSignIn(host: ComponentActivity, wallet: WalletPort): WalletResult<Session> = signIn(host, wallet, null)

    fun forgetAll() = store.clearAll()

    private companion object {
        /** Time the user needs in the wallet; a challenge closer to expiry than this is replaced. */
        const val CHALLENGE_MARGIN_MS = 150_000L
    }

    /**
     * Retries [block] while the phone's network is still coming back after the wallet. HyperOS cuts a
     * background app's network, so the first request can fail on DNS, on a refused route, or on a pooled
     * connection that was dropped meanwhile. A timeout is not retried (the server may have the request);
     * if a retried request did reach the server, its one-time nonce is spent and the server says so.
     */
    private suspend fun <T> sendUnsent(block: suspend () -> T): T {
        repeat(5) { attempt ->
            try {
                return block()
            } catch (e: OfflineException) {
                if (e is ServerSlowException) throw e
                android.util.Log.w("CheblerWallet", "sign-in request failed (attempt ${attempt + 1}): ${e.cause}")
                kotlinx.coroutines.delay(1_000L * (attempt + 1))
            }
        }
        return block()
    }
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
