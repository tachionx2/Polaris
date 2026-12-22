package com.tachionx.polaris.track

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tachionx.polaris.Core
import com.tachionx.polaris.MainActivity
import com.tachionx.polaris.R
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.util.Geo
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/** Servizio in primo piano: tiene vivo GPS, navigazione e registrazione a schermo spento. */
class TripService : Service() {
    private var job: Job? = null
    private var wake: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel(this)
        val n = build(tr("Polaris attivo", "Polaris active"))
        try {
            if (Build.VERSION.SDK_INT >= 29) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(ID, n)
        } catch (e: Exception) {
            // es. permesso posizione revocato: non far chiudere l'app
            stopSelf()
            return START_NOT_STICKY
        }
        Core.location.start()
        if (wake == null) {
            wake = (getSystemService(Context.POWER_SERVICE) as PowerManager)
                .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "polaris:trip").apply { acquire(12 * 3600_000L) }
        }
        job?.cancel()
        job = Core.scope.launch {
            while (isActive) {
                val nav = Core.nav.state.value
                val text = when {
                    nav.active && nav.next != null -> "${Geo.formatDist(nav.distToNext)} · ${nav.next.instruction}"
                    Core.recorder.anyActive -> listOfNotNull(Core.recorder.self.value, Core.recorder.friend.value).joinToString("  ·  ") { r ->
                        "⏺ " + (r.subject ?: tr("Tu", "You")) + " " + com.tachionx.polaris.ui.chrono(r.activeMs(), tenths = false) + " · " + Geo.formatDist(r.live.value.distanceM)
                    }
                    com.tachionx.polaris.net.LiveShare.session.value != null -> tr("📡 Posizione condivisa in tempo reale", "📡 Sharing live location")
                    Core.anchor.value != null -> tr("Allarme ancora attivo", "Anchor alarm on")
                    Core.follow.value != null -> tr("Segui traccia: mancano ", "Following track: ") + Geo.formatDist(Core.follow.value?.remainingM ?: 0.0)
                    else -> tr("GPS attivo", "GPS on")
                }
                (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(ID, build(text))
                delay(3000)
            }
        }
        return START_STICKY
    }

    private fun build(text: String): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_polaris)
            .setContentTitle("Polaris")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setContentIntent(open)
            .setCategory(NotificationCompat.CATEGORY_NAVIGATION)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .build()
    }

    override fun onDestroy() {
        job?.cancel()
        wake?.let { if (it.isHeld) it.release() }
        wake = null
        super.onDestroy()
    }

    companion object {
        const val CHANNEL = "trip"
        const val ID = 42
        const val ACTION_STOP = "stop"

        fun createChannel(ctx: Context) {
            if (Build.VERSION.SDK_INT >= 26) {
                val nm = ctx.getSystemService(NOTIFICATION_SERVICE) as NotificationManager
                nm.createNotificationChannel(NotificationChannel(CHANNEL, "Navigazione", NotificationManager.IMPORTANCE_LOW))
            }
        }

        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, TripService::class.java)) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, TripService::class.java)) }
        }
    }
}
