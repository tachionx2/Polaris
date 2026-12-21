package com.tachionx.polaris.fitness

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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tachionx.polaris.Core
import com.tachionx.polaris.MainActivity
import com.tachionx.polaris.R
import com.tachionx.polaris.data.tr
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/**
 * Monitoraggio continuo (facoltativo): passi, km, calorie e obiettivo di oggi in una notifica
 * aggiornata in tempo reale, anche ad app chiusa. Il conteggio lo fa il sensore dedicato del telefono
 * (consumo minimo, niente GPS né blocco della CPU): a schermo spento i passi si accumulano nel sensore
 * e la notifica si aggiorna appena si riaccende lo schermo. Si spegne da Fitness → "Monitoraggio continuo".
 */
class FitnessService : Service() {
    private var job: Job? = null
    private var lastText = ""

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val p = Core.settings.value
        if (!p.fitnessOn || !p.fitnessLive || !Steps.permitted(this)) { stopSelf(); return START_NOT_STICKY }
        val n = build(Steps.todaySummary())
        try {
            if (Build.VERSION.SDK_INT >= 34) startForeground(ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_HEALTH)
            else startForeground(ID, n)
        } catch (e: Exception) {
            stopSelf(); return START_NOT_STICKY
        }
        Steps.acquire(this, "svc")
        job?.cancel()
        job = Core.scope.launch {
            Steps.version.collectLatest {
                val t = Steps.todaySummary()
                if (t != lastText) {
                    lastText = t
                    (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).notify(ID, build(t))
                }
                kotlinx.coroutines.delay(1_500) // al massimo un aggiornamento ogni 1,5 s
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        job?.cancel()
        Steps.release(this, "svc")
        super.onDestroy()
    }

    private fun build(text: String): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(
            NotificationChannel(CHANNEL, tr("Contapassi in tempo reale", "Live step counter"), NotificationManager.IMPORTANCE_LOW).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 8, Intent(this, MainActivity::class.java).setData(android.net.Uri.parse("polaris://fitness"))
            .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val p = Core.settings.value
        val today = Steps.todaySteps()
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_polaris)
            // i numeri nel titolo: restano visibili anche a notifica chiusa (dove Android mostra la barra al posto del testo)
            .setContentTitle(text)
            .setContentText(if (p.goalSteps > 0) tr("Obiettivo di oggi: ", "Today's goal: ") + "%,d".format(p.goalSteps).replace(',', '.') + tr(" passi", " steps") else tr("Oggi", "Today"))
            .setOngoing(true).setOnlyAlertOnce(true).setSilent(true)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setProgress(if (p.goalSteps > 0) p.goalSteps else 0, today.coerceAtMost(p.goalSteps.toLong()).toInt(), false)
            .setContentIntent(open)
            .build()
    }

    companion object {
        private const val ID = 4300
        private const val CHANNEL = "fitness_live"

        fun start(ctx: Context) {
            runCatching { ContextCompat.startForegroundService(ctx, Intent(ctx, FitnessService::class.java)) }
        }

        fun stop(ctx: Context) {
            runCatching { ctx.stopService(Intent(ctx, FitnessService::class.java)) }
        }
    }
}
