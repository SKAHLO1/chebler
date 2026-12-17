package app.chebler.ui

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.withResumed
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import app.chebler.CheblerApplication
import app.chebler.Graph
import app.chebler.core.Pda
import app.chebler.core.Pubkey
import app.chebler.data.Account
import app.chebler.data.MintMapping
import app.chebler.data.AccountException
import app.chebler.data.PendingTx
import app.chebler.data.Session
import app.chebler.data.TxPhase
import app.chebler.wallet.WalletResult
import app.chebler.wallet.WalletVisitService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import java.math.BigInteger
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class AppState(
    val account: Account? = null,
    val wallet: String? = null,
    val session: Session? = null,
    val busy: Boolean = false,
    val message: String? = null,
    val pending: List<PendingTx> = emptyList(),
    val lastPhases: Map<String, TxPhase> = emptyMap(),
    val notificationsOptIn: Boolean = false,
    /** What the wallet connection or sign-in is doing right now, for the progress line; null when idle. */
    val connectStep: String? = null,
    /** Live devnet balances of the connected wallet; null until first read. */
    val balances: WalletBalances? = null,
)

/** SOL for fees plus each configured test token. A null amount means no token account yet (zero). */
data class WalletBalances(
    val owner: String,
    val lamports: Long?,
    val tokens: List<Pair<MintMapping, BigInteger?>>,
    val atMs: Long,
    val loading: Boolean = false,
    val error: String? = null,
)

/** Wallet connection, wallet-bound session and recovery of signatures saved before process death. */
class AppViewModel(app: Application) : AndroidViewModel(app) {
    val graph: Graph = (app as CheblerApplication).graph
    private val _s = MutableStateFlow(AppState(account = graph.accounts.load(), notificationsOptIn = graph.prefs.get("notifications") == "on"))
    val state: StateFlow<AppState> = _s.asStateFlow()

    init {
        viewModelScope.launch {
            graph.wallet.address.collect { addr ->
                val prev = _s.value.wallet
                // Wallet switch: drop the old session; the next protected action reauthenticates.
                _s.update { it.copy(wallet = addr, session = addr?.let { a -> graph.sessions.current(a) }.takeIf { addr == prev || prev == null }) }
                if (addr != null && _s.value.session == null) refreshSessionSilently(addr)
                if (addr != prev) _s.update { it.copy(balances = null) }
            }
        }
        viewModelScope.launch { graph.wallet.restore() }
        resumePending()
    }

    private fun refreshSessionSilently(addr: String) = viewModelScope.launch {
        if (!graph.api.configured) return@launch
        val s = runCatching { graph.sessions.silent(addr) }.getOrNull()
        if (_s.value.wallet == addr) _s.update { it.copy(session = s) }
    }

    /** Re-follow every signature that was saved but not yet confirmed (process death, offline). */
    fun resumePending() {
        val list = graph.pending.all()
        _s.update { it.copy(pending = list) }
        list.forEach { p ->
            viewModelScope.launch {
                try {
                    graph.tx.track(p).collect { ph -> _s.update { it.copy(lastPhases = it.lastPhases + (p.signature to ph), pending = graph.pending.all()) } }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    // Kept on the device; it is checked again next launch.
                    android.util.Log.w("CheblerTx", "re-check of ${p.signature} failed", e)
                }
            }
        }
    }

    /**
     * Called when Chebler comes to the front. Without a session: wakes the API and fetches the sign-in
     * challenge ahead of time, so tapping Connect opens the wallet at once instead of after a round trip.
     * With a session, makes sure the wallet has a nonce account, so its transactions do not expire.
     */
    fun prepareSignIn() {
        if (!graph.api.configured || _s.value.busy) return
        _s.value.session?.let { s -> viewModelScope.launch { graph.nonces.ensure(s) }; return }
        viewModelScope.launch { graph.sessions.prefetchChallenge() }
    }

    fun connect(host: ComponentActivity) = host.lifecycleScope.launch {
        _s.update { it.copy(busy = true, message = null, connectStep = if (graph.api.configured) "Approve the connection and sign in, in your wallet" else "Approve the connection in your wallet") }
        if (graph.api.configured) {
            // Connecting is the explicit moment to sign in too. The wallet approves the connection and
            // signs the API's one-time challenge in the same visit, so the app is fully ready and no
            // second wallet launch has to reuse the new authorization.
            try {
                when (val r = WalletVisitService.during(host) { graph.sessions.connectAndSignIn(host, graph.wallet) }) {
                    is WalletResult.Ok -> _s.update { it.copy(wallet = r.value.wallet, session = r.value, message = null) }
                    WalletResult.Cancelled -> Unit
                    is WalletResult.Declined -> _s.update { it.copy(message = r.message) }
                    is WalletResult.Failed -> _s.update { it.copy(message = r.message) }
                }
            } catch (e: Exception) {
                android.util.Log.w("CheblerWallet", "connect and sign-in failed", e)
                // The wallet may be connected even though the API sign-in failed; later actions ask again.
                val addr = graph.wallet.restore()
                _s.update { it.copy(wallet = addr, message = "Sign-in didn't finish. ${e.message}") }
            }
        } else {
            when (val r = WalletVisitService.during(host) { graph.wallet.connect(host) }) {
                is WalletResult.Ok -> _s.update { it.copy(wallet = r.value, message = null) }
                WalletResult.Cancelled -> Unit
                is WalletResult.Declined -> _s.update { it.copy(message = r.message) }
                is WalletResult.Failed -> _s.update { it.copy(message = r.message) }
            }
        }
        _s.update { it.copy(busy = false, connectStep = null) }
    }

    /** Explicit sign-in: the wallet signs a one-time server challenge for this address only. */
    suspend fun ensureSession(host: ComponentActivity): Session? {
        val addr = _s.value.wallet ?: return null
        _s.value.session?.takeIf { it.wallet == addr && it.expiresAtMs > System.currentTimeMillis() + 60_000 }?.let { return it }
        graph.sessions.silent(addr)?.let { s -> _s.update { it.copy(session = s) }; return s }
        if (!graph.api.configured) return null
        return try {
            // The wallet can only be opened from the foreground. Right after a connect the wallet app is
            // often still on screen; asking it to sign then would hang, so wait until Chebler is back.
            if (!host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) {
                _s.update { it.copy(connectStep = "Return to Chebler to finish signing in") }
                host.lifecycle.withResumed { }
                delay(400)
            }
            _s.update { it.copy(connectStep = "Approve the connection and sign in, in your wallet") }
            when (val r = WalletVisitService.during(host) { graph.sessions.signIn(host, graph.wallet, addr) }) {
                is WalletResult.Ok -> r.value.also { s -> _s.update { it.copy(session = s, message = null) } }
                WalletResult.Cancelled -> null
                is WalletResult.Declined -> { _s.update { it.copy(message = r.message) }; null }
                is WalletResult.Failed -> { _s.update { it.copy(message = r.message) }; null }
            }
        } catch (e: Exception) {
            android.util.Log.w("CheblerWallet", "sign-in failed", e)
            _s.update { it.copy(message = "Sign-in didn't finish. ${e.message}") }
            null
        } finally {
            _s.update { it.copy(connectStep = null) }
        }
    }

    private var balanceJob: Job? = null

    /** One request for SOL and every token account. Retries while the network returns after a wallet visit. */
    private suspend fun readBalances(owner: String): WalletBalances {
        val key = Pubkey.of(owner)
        val mints = graph.config.mints.filter { it.devnetMint.isNotEmpty() }
        val keys = listOf(key) + mints.map { Pda.ata(key, Pubkey.of(it.devnetMint)) }
        var attempt = 0
        while (true) {
            try {
                val acc = graph.rpc.getAccounts(keys)
                // SPL token account layout: mint (32), owner (32), then the amount as a little-endian u64.
                val tokens = mints.mapIndexed { i, m ->
                    m to acc[i + 1]?.data?.takeIf { it.size >= 72 }?.let { BigInteger(1, it.copyOfRange(64, 72).reversedArray()) }
                }
                return WalletBalances(owner, acc[0]?.lamports ?: 0L, tokens, System.currentTimeMillis())
            } catch (e: app.chebler.data.OfflineException) {
                if (++attempt >= 4) throw e
                delay(1_000L * attempt)
            }
        }
    }

    /** Re-read the wallet's SOL and test-token balances from chain (not from the index). */
    fun refreshBalances() {
        val owner = _s.value.wallet ?: return
        if (balanceJob?.isActive == true) return
        balanceJob = viewModelScope.launch {
            _s.update { s -> s.copy(balances = (s.balances?.takeIf { it.owner == owner } ?: WalletBalances(owner, null, emptyList(), 0)).copy(loading = true, error = null)) }
            val next = try {
                readBalances(owner)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                (_s.value.balances ?: WalletBalances(owner, null, emptyList(), 0)).copy(loading = false, error = SignController.describe(e))
            }
            if (_s.value.wallet == owner) _s.update { it.copy(balances = next) }
        }
    }

    fun disconnect() = viewModelScope.launch {
        graph.wallet.disconnect()
        graph.sessions.forgetAll()
        _s.update { it.copy(wallet = null, session = null) }
    }

    /** Opt in or out of reminders; the token is registered only for the signed-in wallet. */
    fun setNotifications(on: Boolean, host: ComponentActivity) = host.lifecycleScope.launch {
        graph.prefs.put("notifications", if (on) "on" else "off")
        _s.update { it.copy(notificationsOptIn = on) }
        if (!graph.api.configured) return@launch
        val session = if (on) ensureSession(host) else _s.value.session
        if (session != null) app.chebler.push.Push.sync(host, graph.api, session, graph.prefs, on)?.let { m -> _s.update { it.copy(message = m) } }
    }

    // ------------------------------------------------------------ account

    /** The home screen gates the app only when this build can reach Firebase Authentication. */
    val accountRequired: Boolean get() = graph.accountApi.configured

    fun signInWithGoogle(host: ComponentActivity) = accountAction(host.lifecycleScope) {
        graph.google.idToken(host)?.let { graph.accountApi.signInWithGoogle(it) }
    }

    fun signInWithEmail(email: String, password: String) = accountAction { graph.accountApi.signIn(email, password) }

    fun createAccount(email: String, password: String) = accountAction { graph.accountApi.signUp(email, password) }

    /** Returns true when Firebase accepted the request; it never reveals whether the email has an account. */
    suspend fun sendPasswordReset(email: String): Boolean = try {
        graph.accountApi.sendPasswordReset(email); true
    } catch (e: AccountException) {
        _s.update { it.copy(message = e.message) }; false
    }

    private fun accountAction(scope: CoroutineScope = viewModelScope, block: suspend () -> Account?) = scope.launch {
        _s.update { it.copy(busy = true, message = null) }
        try {
            block()?.let { a -> graph.accounts.save(a); _s.update { it.copy(account = a) } }
        } catch (e: AccountException) {
            _s.update { it.copy(message = e.message) }
        } finally {
            _s.update { it.copy(busy = false) }
        }
    }

    /** Signing out also disconnects the wallet and forgets wallet sessions, so the next person starts clean. */
    fun signOut(host: ComponentActivity) = host.lifecycleScope.launch {
        graph.google.clear(host)
        graph.accounts.clear()
        graph.wallet.disconnect()
        graph.sessions.forgetAll()
        _s.update { it.copy(account = null, wallet = null, session = null, message = null) }
    }

    fun dismissMessage() = _s.update { it.copy(message = null) }
}
