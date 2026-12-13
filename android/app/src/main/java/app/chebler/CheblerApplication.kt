package app.chebler

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import app.chebler.data.AccountApi
import app.chebler.data.AccountStore
import app.chebler.data.Api
import app.chebler.data.GoogleSignIn
import app.chebler.data.AppConfig
import app.chebler.data.MarketRepo
import app.chebler.data.Nonces
import app.chebler.data.PendingStore
import app.chebler.data.PrefsKeyValue
import app.chebler.data.Rpc
import app.chebler.data.SessionManager
import app.chebler.data.SessionStore
import app.chebler.data.SnapshotCache
import app.chebler.data.TxEngine
import app.chebler.wallet.SeekerWalletPort
import app.chebler.wallet.WalletPort
import com.solanamobile.seekerconnect.DappIdentity
import com.solanamobile.seekerconnect.SeekerConnect
import com.solanamobile.seekerconnect.SeekerConnectConfig
import com.solanamobile.seekerconnect.android.MwaSeekerLink
import com.solanamobile.seekerconnect.android.SharedPreferencesAuthorizationCache
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogState

/** Manual dependency graph; one instance per process. */
class Graph(app: Application) {
    val config: AppConfig = AppConfig.parse(app.assets.open("devnet.json").bufferedReader().use { it.readText() }, BuildConfig.SOLANA_RPC_URL)
    val rpc = Rpc(config.rpcUrl)
    val api = Api(BuildConfig.API_BASE_URL, BuildConfig.FIREBASE_WEB_API_KEY)
    val snapshots = SnapshotCache(PrefsKeyValue(app, "chebler.snapshots"))
    val pending = PendingStore(PrefsKeyValue(app, "chebler.pending"))
    val sessions = SessionManager(api, SessionStore(PrefsKeyValue(app, "chebler.session")))
    val markets = MarketRepo(api, snapshots)
    val nonces = Nonces(rpc, api, PrefsKeyValue(app, "chebler.nonce"))
    val tx = TxEngine(config, rpc, api, pending, snapshots, nonces = nonces)
    val prefs = PrefsKeyValue(app, "chebler.prefs")
    val accountApi = AccountApi(BuildConfig.FIREBASE_WEB_API_KEY)
    val accounts = AccountStore(PrefsKeyValue(app, "chebler.account"))
    val google = GoogleSignIn(BuildConfig.GOOGLE_WEB_CLIENT_ID)

    val walletDialogs = SeekerConnectDialogState()
    val wallet: WalletPort = SeekerWalletPort(
        SeekerConnect(
            SeekerConnectConfig(
                identity = DappIdentity("Chebler", "https://${config.authDomain}", "favicon.ico"),
                chain = "solana:${config.cluster}",
            ),
            MwaSeekerLink(app),
            SharedPreferencesAuthorizationCache(app),
            walletDialogs,
        ),
        app.getSharedPreferences("chebler.wallet", android.content.Context.MODE_PRIVATE),
    )
}

class CheblerApplication : Application() {
    lateinit var graph: Graph
        private set

    override fun onCreate() {
        super.onCreate()
        graph = Graph(this)
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel("deadlines", getString(R.string.notif_channel), NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = getString(R.string.notif_channel_desc)
            },
        )
    }
}
