package app.chebler.push

import android.Manifest
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import app.chebler.BuildConfig
import app.chebler.MainActivity
import app.chebler.R
import app.chebler.core.Pubkey
import app.chebler.data.Api
import app.chebler.data.KeyValue
import app.chebler.data.Session
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.messaging.FirebaseMessaging
import com.google.firebase.messaging.FirebaseMessagingService
import com.google.firebase.messaging.RemoteMessage
import kotlinx.coroutines.tasks.await
import java.util.UUID

/** Opt-in push. Firebase is initialised from public build identifiers only when configured. */
object Push {
    val configured: Boolean get() = BuildConfig.FIREBASE_APP_ID.isNotBlank() && BuildConfig.FIREBASE_PROJECT_ID.isNotBlank()

    private fun init(ctx: Context): Boolean {
        if (!configured) return false
        if (FirebaseApp.getApps(ctx).isEmpty()) {
            FirebaseApp.initializeApp(ctx, FirebaseOptions.Builder()
                .setApplicationId(BuildConfig.FIREBASE_APP_ID).setProjectId(BuildConfig.FIREBASE_PROJECT_ID)
                .setApiKey(BuildConfig.FIREBASE_WEB_API_KEY).setGcmSenderId(BuildConfig.FIREBASE_SENDER_ID).build())
        }
        return true
    }

    fun installationId(prefs: KeyValue): String = prefs.get("installationId") ?: UUID.randomUUID().toString().replace("-", "").also { prefs.put("installationId", it) }

    /** Register (or withdraw) this device's token for the signed-in wallet. */
    suspend fun sync(ctx: Context, api: Api, session: Session, prefs: KeyValue, optedIn: Boolean): String? {
        if (!init(ctx)) return "Push is not configured in this build; deadlines still show in the inbox."
        val fm = FirebaseMessaging.getInstance()
        fm.isAutoInitEnabled = optedIn
        return runCatching {
            if (optedIn) api.registerDevice(session, installationId(prefs), fm.token.await(), true)
            else { fm.deleteToken().await(); api.registerDevice(session, installationId(prefs), "withdrawn-" + "0".repeat(16), false) }
            null
        }.getOrElse { "Couldn't update reminder registration: ${it.message}" }
    }
}

class PushService : FirebaseMessagingService() {
    override fun onNewToken(token: String) {
        // Re-registered on next app start through Push.sync when the user is opted in.
        getSharedPreferences("chebler.prefs", MODE_PRIVATE).edit().putString("tokenRotated", "1").apply()
    }

    /** Payloads carry only an event kind and the public agreement address; text is generic. */
    override fun onMessageReceived(m: RemoteMessage) {
        val agreement = m.data["agreement"]?.takeIf { Pubkey.parseOrNull(it) != null } ?: return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val open = Intent(Intent.ACTION_VIEW, Uri.parse("https://chebler.app/a/$agreement"), this, MainActivity::class.java)
        val pi = PendingIntent.getActivity(this, agreement.hashCode(), open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = NotificationCompat.Builder(this, "deadlines")
            .setSmallIcon(R.drawable.cb_clock)
            .setContentTitle("Agreement update")
            .setContentText("An agreement needs attention. Open Chebler to see the chain state.")
            .setContentIntent(pi).setAutoCancel(true).build()
        // Same agreement + event replaces rather than stacks (client-side dedupe).
        NotificationManagerCompat.from(this).notify("${agreement}:${m.data["event"]}".hashCode(), n)
    }
}
