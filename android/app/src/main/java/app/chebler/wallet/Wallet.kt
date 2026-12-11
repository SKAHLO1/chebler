package app.chebler.wallet

import androidx.activity.ComponentActivity
import com.solanamobile.seekerconnect.SeekerConnect
import com.solanamobile.seekerconnect.SeekerConnectException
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
    suspend fun signTransaction(host: ComponentActivity, wire: ByteArray): WalletResult<ByteArray>
    suspend fun disconnect()
}

class SeekerWalletPort(private val sc: SeekerConnect<ComponentActivity>) : WalletPort {
    override val address: Flow<String?> = sc.authorization.map { it?.accounts?.firstOrNull()?.address }

    override suspend fun restore(): String? = sc.restore()?.accounts?.firstOrNull()?.address

    override suspend fun connect(host: ComponentActivity) = guard { sc.connect(host).accounts.first().address }

    override suspend fun signMessage(host: ComponentActivity, address: String, message: ByteArray) =
        guard { sc.signMessages(host, listOf(address), listOf(message)).single() }

    /** Sign only. We broadcast ourselves so the signature is known and saved before sending. */
    override suspend fun signTransaction(host: ComponentActivity, wire: ByteArray) =
        guard { sc.signTransactions(host, listOf(wire)).single() }

    override suspend fun disconnect() = sc.disconnect()

    private inline fun <T> guard(block: () -> T): WalletResult<T> = try {
        WalletResult.Ok(block())
    } catch (e: SeekerConnectException) {
        when (e.code) {
            SeekerConnectException.Code.CANCELLED -> WalletResult.Cancelled
            SeekerConnectException.Code.REQUEST_DECLINED, SeekerConnectException.Code.AUTHORIZATION_DECLINED ->
                WalletResult.Declined("The wallet declined the request")
            SeekerConnectException.Code.NO_WALLET_FOUND -> WalletResult.Failed(e.code.name, "No Solana wallet app is installed. Install a wallet that supports devnet, such as Solflare or Phantom, then try again.")
            SeekerConnectException.Code.ASSOCIATION_FAILED -> WalletResult.Failed(e.code.name, "The wallet did not respond in time")
            SeekerConnectException.Code.SESSION_CLOSED -> WalletResult.Failed(e.code.name, "The wallet session closed before signing finished")
            else -> WalletResult.Failed(e.code.name, e.message ?: "Wallet error")
        }
    }
}
