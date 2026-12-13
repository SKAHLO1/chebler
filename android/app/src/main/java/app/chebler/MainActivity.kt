package app.chebler

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.NavGraph.Companion.findStartDestination
import app.chebler.ui.BottomBar
import app.chebler.ui.Dest
import app.chebler.ui.ScenariosScreen
import app.chebler.ui.Tab
import app.chebler.ui.LocalReduceMotion
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import app.chebler.ui.AgreementScreen
import app.chebler.ui.AppViewModel
import app.chebler.ui.CheblerTheme
import app.chebler.ui.ImportScreen
import app.chebler.ui.HomeScreen
import app.chebler.ui.InboxScreen
import app.chebler.ui.InspectScreen
import app.chebler.ui.LocalCb
import app.chebler.ui.OfferScreen
import app.chebler.ui.NewOfferScreen
import app.chebler.ui.OpenByAddressScreen
import app.chebler.ui.ReceiptScreen
import app.chebler.ui.SettingsScreen
import com.solanamobile.seekerconnect.compose.SeekerConnectDialogs
import java.net.URLDecoder
import kotlinx.coroutines.flow.first
import java.net.URLEncoder

object Routes {
    const val INBOX = "inbox"
    const val WORKROOM = "workroom"
    const val SCENARIOS = "scenarios"
    const val OPEN = "open"
    const val NEW_OFFER = "offer/new"
    const val SETTINGS = "settings"
    fun offer(id: String) = "offer/$id"
    fun agreement(pda: String) = "agreement/$pda"
    fun receipt(sig: String, pda: String) = "receipt/$sig?pda=$pda"
    fun inspect(mint: String, amount: String) = "inspect/$mint/$amount"
    fun import(text: String) = "import?text=${URLEncoder.encode(text, "UTF-8")}"
}

class MainActivity : ComponentActivity() {
    private val app: AppViewModel by viewModels()
    private val incoming = mutableStateOf<Intent?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) incoming.value = intent
        setContent {
            CheblerTheme {
                val nav = rememberNavController()
                val reduceMotion = remember { animationsDisabled() }
                val pendingIntent by incoming
                LaunchedEffect(pendingIntent) {
                    val i = pendingIntent ?: return@LaunchedEffect
                    // Wait until the graph has its start destination, then route the shared text or link.
                    androidx.compose.runtime.snapshotFlow { nav.currentBackStackEntry }.first { it != null }
                    route(nav, i)
                    incoming.value = null
                }
                val entry by nav.currentBackStackEntryAsState()
                val cb = LocalCb.current
                val s by app.state.collectAsStateWithLifecycle()
                LifecycleResumeEffect(s.account, s.wallet, s.session) {
                    if (!app.accountRequired || s.account != null) app.prepareSignIn()
                    onPauseOrDispose { }
                }
                CompositionLocalProvider(LocalReduceMotion provides reduceMotion) {
                    if (app.accountRequired && s.account == null) {
                        // Signed out: the full-screen home replaces the app, so links and shared text wait until sign-in.
                        HomeScreen(app, s, this@MainActivity)
                    } else Box(Modifier.fillMaxSize().background(Brush.linearGradient(0f to cb.gradientStart, 0.65f to cb.paper, 1f to cb.paper,
                        start = Offset.Zero, end = Offset(900f, 1300f)))) {
                        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Top + WindowInsetsSides.Horizontal)).imePadding()) {
                            AppNav(nav, app, this@MainActivity, reduceMotion)
                        }
                        // Floating dock over content; screens reserve clearance for it.
                        Box(Modifier.align(Alignment.BottomCenter)) {
                            BottomBar(Dest.of(entry?.destination?.route)) { d ->
                                nav.navigate(d.route) {
                                    popUpTo(nav.graph.findStartDestination().id) { saveState = true }
                                    launchSingleTop = true
                                    restoreState = true
                                }
                            }
                        }
                    }
                }
                SeekerConnectDialogs(app.graph.walletDialogs)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incoming.value = intent
    }

    override fun onResume() {
        super.onResume()
        // Returning from the wallet or after process death: re-follow saved signatures.
        app.resumePending()
    }

    private fun animationsDisabled(): Boolean =
        Settings.Global.getFloat(contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f

    private fun route(nav: NavHostController, i: Intent) {
        when (i.action) {
            Intent.ACTION_SEND -> i.getStringExtra(Intent.EXTRA_TEXT)?.take(4000)?.let { nav.navigate(Routes.import(it)) }
            Intent.ACTION_VIEW -> i.data?.let { u ->
                val seg = u.pathSegments
                if (u.host == "chebler.app" && seg.size >= 2) when (seg[0]) {
                    "o" -> nav.navigate(Routes.offer(seg[1]))
                    "a" -> nav.navigate(Routes.agreement(seg[1]))
                }
            }
        }
    }
}

@androidx.compose.runtime.Composable
private fun AppNav(nav: NavHostController, app: AppViewModel, host: ComponentActivity, reduceMotion: Boolean) {
    val s by app.state.collectAsStateWithLifecycle()
    val dur = if (reduceMotion) 0 else 220
    NavHost(
        nav, startDestination = Routes.INBOX,
        enterTransition = { fadeIn(tween(dur)) + slideInVertically(tween(dur)) { if (reduceMotion) 0 else it / 40 } },
        exitTransition = { fadeOut(tween(dur)) },
        popEnterTransition = { fadeIn(tween(dur)) },
        popExitTransition = { fadeOut(tween(dur)) },
    ) {
        composable(Routes.INBOX) { InboxScreen(app, s, host, nav, Tab.Offers) }
        composable(Routes.WORKROOM) { InboxScreen(app, s, host, nav, Tab.Workroom) }
        composable(Routes.SCENARIOS) { ScenariosScreen(app, nav) }
        composable(Routes.OPEN) { OpenByAddressScreen(app, nav) }
        composable(Routes.SETTINGS) { SettingsScreen(app, s, host, nav) }
        composable(Routes.NEW_OFFER) { NewOfferScreen(app, s, host, nav) }
        composable("import?text={text}", listOf(navArgument("text") { type = NavType.StringType; defaultValue = "" })) {
            ImportScreen(app, URLDecoder.decode(it.arguments?.getString("text") ?: "", "UTF-8"), nav)
        }
        composable("inspect/{mint}/{amount}") { InspectScreen(app, it.arguments!!.getString("mint")!!, it.arguments!!.getString("amount")!!, nav) }
        composable("offer/{id}") { OfferScreen(app, s, host, it.arguments!!.getString("id")!!, nav) }
        composable("agreement/{pda}") { AgreementScreen(app, s, host, it.arguments!!.getString("pda")!!, nav) }
        composable("receipt/{sig}?pda={pda}", listOf(navArgument("pda") { type = NavType.StringType; defaultValue = "" })) {
            ReceiptScreen(app, it.arguments!!.getString("sig")!!, it.arguments!!.getString("pda")!!, nav)
        }
    }
}
