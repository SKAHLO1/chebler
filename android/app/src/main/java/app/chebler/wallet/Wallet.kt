package app.chebler.wallet

import androidx.activity.ComponentActivity
import com.solanamobile.seekerconnect.SeekerConnect
import com.solanamobile.seekerconnect.SeekerConnectException
import com.solanamobile.seekerconnect.SeekerSignInPayload
import com.solanamobile.seekerconnect.SeekerWallet
import android.content.SharedPreferences
import androidx.lifecycle.withResumed
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/** Outcome of asking the wallet to do something. Cancellation is not an error. */
sealed interface WalletResult<out T> {
    data class Ok<T>(val value: T) : WalletResult<T>
    data object Cancelled : WalletResult<Nothing>
    data class Declined(val message: String) : WalletResult<Nothing>
    data class Failed(val code: String, val message: String) : WalletResult<Nothing>
}

/** The wallet seam. Production wraps Seeker Connect (MWA); tests use a fake. */
interface WalletPort {
    val address: Flow<String?>
    suspend fun restore(): String?
    suspend fun connect(host: ComponentActivity): WalletResult<String>
    suspend fun signMessage(host: ComponentActivity, address: String, message: ByteArray): WalletResult<ByteArray>
    /**
     * Sign-In-With-Solana: approve a fresh connection and sign the server's sign-in fields in one
     * request. [expected], when set, is the only account accepted.
     */
    suspend fun signIn(host: ComponentActivity, request: SignInRequest, expected: String?): WalletResult<SignedIn>
    /**
     * Sign one transaction. [wire] is called before each wallet launch and again once the wallet has
     * accepted the connection, so the caller can stamp a fresh blockhash after the wallet's slow start. The
     * second call runs in the background and must give up quickly if there is no network.
     */
    suspend fun signTransaction(host: ComponentActivity, wire: suspend () -> ByteArray): WalletResult<ByteArray>
    suspend fun disconnect()
}

/** What the API asks the wallet to sign in with (Sign-In-With-Solana fields). */
data class SignInRequest(
    val domain: String, val uri: String, val statement: String, val version: String,
    val chainId: String, val nonce: String, val issuedAt: String, val expirationTime: String,
)

/** The wallet's answer: the account, the exact bytes it signed, and the signature. */
class SignedIn(val address: String, val signedMessage: ByteArray, val signature: ByteArray)

class SeekerWalletPort(
    private val sc: SeekerConnect<ComponentActivity>,
    private val prefs: SharedPreferences? = null,
) : WalletPort {
    private companion object {
        // Versioned: refusals recorded before the server served assetlinks.json correctly are stale.
        const val REFUSES_REAUTH = "wallet_refuses_reauthorization_at_v2"
        // Kept short: the wallet's identity check gives our server one second, so a refusal is often a
        // slow reply rather than a lasting answer.
        const val REFUSAL_TTL_MS = 10 * 60 * 1000L
    }

    override val address: Flow<String?> = sc.authorization.map { it?.accounts?.firstOrNull()?.address }

    override suspend fun restore(): String? = sc.restore()?.accounts?.firstOrNull()?.address

    override suspend fun connect(host: ComponentActivity) = guard { sc.connect(host).accounts.first().address }

    override suspend fun signMessage(host: ComponentActivity, address: String, message: ByteArray) =
        guard { withAuthorization(host, address) { signMessages(listOf(address), listOf(message)).single() } }

    // Connecting (no expected account) starts fresh so the user can pick any account. Signing in again
    // for a connected wallet reuses its authorization, so a cancelled sign-in does not disconnect it.
    // The wallet signs in the same visit; nothing waits on Chebler's network while the wallet is open.
    override suspend fun signIn(host: ComponentActivity, request: SignInRequest, expected: String?) = guard {
        if (expected == null) sc.disconnect()
        val r = replayingAuthorization(host) {
            sc.signIn(host, SeekerSignInPayload(
                domain = request.domain, statement = request.statement, uri = request.uri, version = request.version,
                chainId = request.chainId, nonce = request.nonce, issuedAt = request.issuedAt, expirationTime = request.expirationTime,
            ))
        }
        if (expected != null && r.address != expected) {
            sc.disconnect()
            throw WrongAccountException(expected)
        }
        SignedIn(r.address, r.signedMessage, r.signature)
    }

    /** Sign only. We broadcast ourselves so the signature is known and saved before sending. */
    override suspend fun signTransaction(host: ComponentActivity, wire: suspend () -> ByteArray) =
        guard {
            var bytes = ByteArray(0)
            withAuthorization(host, sc.authorization.value?.accounts?.firstOrNull()?.address, before = { bytes = wire() }) {
                bytes = wire()
                signTransactions(listOf(bytes)).single()
            }
        }

    /**
     * Runs [op] in one wallet session for the [expected] account.
     *
     * Normally that replays the stored authorization. A wallet that refused a reauthorization once is
     * remembered, and from then on each request starts with a fresh authorization, which the user
     * approves together with the request in a single wallet visit. The first refusal is retried that
     * way after Chebler is back in front.
     */
    private suspend fun <T> withAuthorization(host: ComponentActivity, expected: String?, before: suspend () -> Unit = {}, op: suspend SeekerWallet.() -> T): T =
        replayingAuthorization(host) {
            before()
            sc.transact(host) { auth ->
                val addr = auth.accounts.firstOrNull()?.address
                if (expected != null && addr != expected) throw WrongAccountException(expected)
                op()
            }
        }

    private suspend fun <T> replayingAuthorization(host: ComponentActivity, run: suspend () -> T): T {
        if (refusesReauthorization() && sc.authorization.value != null) sc.disconnect()
        val replayed = sc.authorization.value != null
        return try {
            run()
        } catch (e: SeekerConnectException) {
            if (e.code != SeekerConnectException.Code.AUTHORIZATION_DECLINED || !replayed) throw e
            rememberRefusal()
            // Opening the wallet again while it is still closing makes the next launch time out.
            host.lifecycle.withResumed { }
            delay(800)
            if (sc.authorization.value != null) sc.disconnect()
            run()
        }
    }

    private fun refusesReauthorization(): Boolean {
        val at = prefs?.getLong(REFUSES_REAUTH, 0L) ?: 0L
        return at != 0L && System.currentTimeMillis() - at < REFUSAL_TTL_MS
    }
    private fun rememberRefusal() { prefs?.edit()?.putLong(REFUSES_REAUTH, System.currentTimeMillis())?.apply() }

    class WrongAccountException(val expected: String) :
        IllegalStateException("The wallet approved a different account. Switch to ${expected.take(4)}…${expected.takeLast(4)} in your wallet and try again.")

    override suspend fun disconnect() = sc.disconnect()

    private inline fun <T> guard(block: () -> T): WalletResult<T> = try {
        WalletResult.Ok(block())
    } catch (e: SeekerConnectException) {
        android.util.Log.w("CheblerWallet", "wallet request ended: ${e.code}", e)
        when (e.code) {
            SeekerConnectException.Code.CANCELLED -> WalletResult.Cancelled
            SeekerConnectException.Code.REQUEST_DECLINED, SeekerConnectException.Code.AUTHORIZATION_DECLINED ->
                WalletResult.Declined("The wallet declined the request")
            SeekerConnectException.Code.NO_WALLET_FOUND -> WalletResult.Failed(e.code.name, "No Solana wallet app is installed. Install a wallet that supports devnet, such as Solflare or Phantom, then try again.")
            SeekerConnectException.Code.ASSOCIATION_FAILED -> WalletResult.Failed(e.code.name, "The wallet did not respond in time")
            SeekerConnectException.Code.SESSION_CLOSED -> WalletResult.Failed(e.code.name, "The wallet session closed before signing finished")
            else -> WalletResult.Failed(e.code.name, e.message ?: "Wallet error")
        }
    } catch (e: WrongAccountException) {
        WalletResult.Failed("WRONG_ACCOUNT", e.message!!)
    }
}
