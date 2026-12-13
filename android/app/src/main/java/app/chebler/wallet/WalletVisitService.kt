package app.chebler.wallet

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import app.chebler.R

/**
 * Runs only while the user is approving a request in their wallet app. Since Android 15 an app behind
 * another one loses its network unless a foreground service is running, and Chebler needs it twice in that
 * moment: to stamp a current blockhash once the wallet has loaded, and to send the signed transaction
 * before that blockhash expires. It holds no keys and starts nothing by itself.
 */
class WalletVisitService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.wallet_channel), NotificationManager.IMPORTANCE_LOW),
        )
        val n = Notification.Builder(this, CHANNEL).setSmallIcon(R.drawable.cb_wallet)
            .setContentTitle(getString(R.string.wallet_visit)).setOngoing(true).build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SHORT_SERVICE else 0
        runCatching { ServiceCompat.startForeground(this, 41, n, type) }
            .onFailure { android.util.Log.w("CheblerWallet", "wallet visit service not started", it); stopSelf() }
        return START_NOT_STICKY
    }

    /** A short service must stop when the system's three-minute limit is reached. */
    override fun onTimeout(startId: Int) = stopSelf()

    companion object {
        private const val CHANNEL = "wallet_visit"

        /** Keeps Chebler's network alive during [block]. Without the service the visit still works, just slower. */
        suspend fun <T> during(context: Context, block: suspend () -> T): T {
            val app = context.applicationContext
            val intent = Intent(app, WalletVisitService::class.java)
            // Chebler is in front here, so a plain start is allowed. startForegroundService would crash the app
            // if the visit ended before the service came up.
            runCatching { app.startService(intent) }
                .onFailure { android.util.Log.w("CheblerWallet", "wallet visit service refused", it) }
            return try { block() } finally { app.stopService(intent) }
        }
    }
}
