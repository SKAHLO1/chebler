package app.chebler.wallet

import androidx.activity.ComponentActivity
import com.solanamobile.seekerconnect.SeekerConnect
import com.solanamobile.seekerconnect.SeekerConnectException
import com.solanamobile.seekerconnect.SeekerWallet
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
     * Connect and sign one message in a single wallet visit. [message] receives the connected address
     * and returns the bytes to sign (for example a server challenge for that address).
     */
    suspend fun connectAndSign(host: ComponentActivity, message: suspend (String) -> ByteArray): WalletResult<Pair<String, ByteArray>>
    suspend fun signTransaction(host: ComponentActivity, wire: ByteArray): WalletResult<ByteArray>
    suspend fun disconnect()
}

class SeekerWalletPort(private val sc: SeekerConnect<ComponentActivity>) : WalletPort {
    override val address: Flow<String?> = sc.authorization.map { it?.accounts?.firstOrNull()?.address }

    override suspend fun restore(): String? = sc.restore()?.accounts?.firstOrNull()?.address

    override suspend fun connect(host: ComponentActivity) = guard { sc.connect(host).accounts.first().address }

    override suspend fun signMessage(host: ComponentActivity, address: String, message: ByteArray) =
        guard { retryFresh(host, address) { signMessages(listOf(address), listOf(message)).single() } }

    // The authorization and the signature come from the same session. Some wallets (Phantom with an
    // unverified app identity) silently refuse to reuse a token in a second session, so signing in
    // right after connecting must not depend on reauthorization.
    override suspend fun connectAndSign(host: ComponentActivity, message: suspend (String) -> ByteArray) = guard {
        sc.transact(host) { auth ->
            val addr = auth.accounts.first().address
            addr to signMessages(listOf(addr), listOf(message(addr))).single()
        }
    }

    /** Sign only. We broadcast ourselves so the signature is known and saved before sending. */
    override suspend fun signTransaction(host: ComponentActivity, wire: ByteArray) =
        guard { retryFresh(host, sc.authorization.value?.accounts?.firstOrNull()?.address) { signTransactions(listOf(wire)).single() } }

    /**
     * Runs [op] in one wallet session. If the wallet refuses to reuse the stored authorization, Seeker
     * Connect discards it; one fresh attempt then asks the user to approve the connection and the
     * request together. The fresh authorization must be for the same account.
     */
    private suspend fun <T> retryFresh(host: ComponentActivity, expected: String?, op: suspend SeekerWallet.() -> T): T {
        val run: suspend () -> T = {
            sc.transact(host) { auth ->
                val addr = auth.accounts.firstOrNull()?.address
                if (expected != null && addr != expected) throw WrongAccountException(expected)
                op()
            }
        }
        return try {
            run()
        } catch (e: SeekerConnectException) {
            if (e.code != SeekerConnectException.Code.AUTHORIZATION_DECLINED || sc.authorization.value != null) throw e
            run()
        }
    }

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
