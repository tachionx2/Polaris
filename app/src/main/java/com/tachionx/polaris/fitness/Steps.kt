package com.tachionx.polaris.fitness

import android.Manifest
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.tachionx.polaris.Core
import com.tachionx.polaris.MainActivity
import com.tachionx.polaris.R
import com.tachionx.polaris.data.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import java.io.File
import java.util.Calendar

/**
 * Storico passi a basso consumo: il contapassi hardware del telefono conta da solo (anche ad app chiusa);
 * Polaris lo legge ogni ~30 minuti (sveglia inesatta di sistema) e ogni minuto quando è aperta.
 * Nessun servizio sempre attivo. Ore con cadenza da corsa (≥ 130 passi/min) contate a parte.
 */
object Steps {
    private lateinit var file: File
    private val lock = Any()
    private var lastCounter = -1L
    private var lastAt = 0L
    private var notifiedDay = ""
    private var bestDay = 0L
    /** ora (epoch/3600000) → [passi, passi di corsa] */
    private val hours = HashMap<Long, LongArray>()
    private val _version = MutableStateFlow(0)
    /** Cambia a ogni nuova lettura (la UI si aggiorna). */
    val version: StateFlow<Int> = _version

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "fitness/steps.json").apply { parentFile?.mkdirs() }
        runCatching {
            val o = JSONObject(file.readText())
            lastCounter = o.optLong("last", -1); lastAt = o.optLong("at"); notifiedDay = o.optString("nd"); bestDay = o.optLong("best")
            val h = o.optJSONObject("h")
            h?.keys()?.forEach { k -> val a = h.getJSONArray(k); hours[k.toLong()] = longArrayOf(a.getLong(0), a.optLong(1)) }
        }
    }

    fun available(ctx: Context) = (ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager).getDefaultSensor(Sensor.TYPE_STEP_COUNTER) != null

    fun permitted(ctx: Context) = Build.VERSION.SDK_INT < 29 ||
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACTIVITY_RECOGNITION) == PackageManager.PERMISSION_GRANTED

    /** Registra una lettura del contapassi (cumulato dall'avvio del telefono). */
    fun onCounter(value: Long, now: Long = System.currentTimeMillis()) {
        synchronized(lock) {
            val bootAt = now - SystemClock.elapsedRealtime()
            if (lastCounter < 0) { lastCounter = value; lastAt = now; save(); return }
            val delta: Long; val from: Long
            if (value >= lastCounter && lastAt > bootAt) { delta = value - lastCounter; from = lastAt }
            else { delta = value; from = maxOf(bootAt, lastAt) } // riavvio: il contatore riparte da zero
            lastCounter = value
            if (delta <= 0 || delta > 100_000) { lastAt = now; save(); return }
            val minutes = ((now - from) / 60_000.0).coerceAtLeast(1.0)
            val running = delta / minutes >= 130
            // distribuisce i passi sulle ore dell'intervallo
            var t = from
            while (t < now) {
                val hk = t / 3_600_000L
                val end = minOf(now, (hk + 1) * 3_600_000L)
                val part = Math.round(delta * (end - t).toDouble() / (now - from).coerceAtLeast(1)).toLong()
                val a = hours.getOrPut(hk) { LongArray(2) }
                a[0] += part; if (running) a[1] += part
                t = end
            }
            lastAt = now
            pendingLive = 0
            prune(now)
            save()
        }
        _version.value++
    }

    private fun prune(now: Long) {
        // ore dettagliate per 2 anni, poi via (un anno di dati: ~70 kB)
        val min = now / 3_600_000L - 24 * 800
        hours.keys.filter { it < min }.forEach { hours.remove(it) }
    }

    private fun save() {
        runCatching {
            val h = JSONObject()
            hours.forEach { (k, v) -> if (v[0] > 0) h.put(k.toString(), org.json.JSONArray().put(v[0]).put(v[1])) }
            val tmp = File(file.parentFile, "steps.tmp")
            tmp.writeText(JSONObject().put("last", lastCounter).put("at", lastAt).put("nd", notifiedDay).put("best", bestDay).put("h", h).toString())
            tmp.renameTo(file)
        }
    }

    /** Passi (totali, di corsa) tra due istanti, compresi quelli in diretta non ancora salvati. */
    fun between(from: Long, to: Long): LongArray = synchronized(lock) {
        val out = LongArray(2)
        val a = from / 3_600_000L; val b = (to - 1) / 3_600_000L
        for (k in a..b) hours[k]?.let { out[0] += it[0]; out[1] += it[1] }
        val now = System.currentTimeMillis()
        if (pendingLive > 0 && now in from until to) out[0] += pendingLive
        out
    }

    // ------------------------------------------------------------------ tempo reale

    /** Passi contati dal sensore dopo l'ultimo salvataggio (mostrati subito, salvati al minuto). */
    @Volatile private var pendingLive = 0L
    private val _counter = MutableStateFlow<Long?>(null)
    /** Ultimo valore del contapassi hardware (mentre qualcuno è in ascolto). */
    val counter: StateFlow<Long?> = _counter
    /** Chiamato a ogni nuovo valore in diretta (es. per fissare l'inizio di una registrazione). */
    @Volatile var onLive: ((Long) -> Unit)? = null
    private val users = HashSet<String>()
    private var liveListener: SensorEventListener? = null
    private var lastPersist = 0L

    /**
     * Ascolto continuo del contapassi (ogni passo, in tempo reale). Usato da: schermata Fitness aperta,
     * registrazioni, monitoraggio continuo. Si spegne da solo quando nessuno lo usa.
     */
    fun acquire(ctx: Context, who: String) {
        synchronized(users) {
            users.add(who)
            if (liveListener != null || !permitted(ctx)) return
            val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
            val s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: return
            val l = object : SensorEventListener {
                override fun onSensorChanged(e: SensorEvent) = onLiveValue(ctx, e.values[0].toLong())
                override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
            }
            liveListener = l
            sm.registerListener(l, s, SensorManager.SENSOR_DELAY_UI)
        }
    }

    fun release(ctx: Context, who: String) {
        synchronized(users) {
            users.remove(who)
            if (users.isNotEmpty()) return
            liveListener?.let { (ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager).unregisterListener(it) }
            liveListener = null
        }
        // salva quanto contato fin qui
        _counter.value?.let { onCounter(it) }
        pendingLive = 0
    }

    private fun onLiveValue(ctx: Context, v: Long) {
        _counter.value = v
        runCatching { onLive?.invoke(v) }
        val now = System.currentTimeMillis()
        if (lastCounter < 0 || now - lastPersist > 60_000 || v < lastCounter) {
            lastPersist = now
            pendingLive = 0
            onCounter(v, now)
            checkGoals(ctx)
        } else {
            pendingLive = (v - lastCounter).coerceIn(0, 50_000)
            _version.value++
        }
    }

    /** Ore con almeno qualche passo tra due istanti (minuti attivi ≈ passi / 100). */
    fun dayKey(t: Long): String { val c = Calendar.getInstance().apply { timeInMillis = t }; return "${c.get(Calendar.YEAR)}-${c.get(Calendar.DAY_OF_YEAR)}" }

    fun startOfDay(t: Long): Long = Calendar.getInstance().apply {
        timeInMillis = t; set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    fun todaySteps() = between(startOfDay(System.currentTimeMillis()), System.currentTimeMillis())[0]

    /** Giorni consecutivi (fino a ieri, più oggi se già raggiunto) con l'obiettivo passi raggiunto. */
    fun streak(goal: Int): Int {
        if (goal <= 0) return 0
        var n = 0
        val now = System.currentTimeMillis()
        var day = startOfDay(now)
        if (todaySteps() >= goal) n++
        for (i in 0 until 730) {
            val prev = startOfDay(day - 12 * 3_600_000L)
            if (between(prev, day)[0] >= goal) n++ else break
            day = prev
        }
        return n
    }

    /** Riepilogo di oggi per la notifica del monitoraggio continuo. */
    fun todaySummary(): String {
        val p = Core.settings.value
        val now = System.currentTimeMillis()
        val s = between(startOfDay(now), now)
        val km = Fitness.kmFromSteps(p, s[0] - s[1], s[1])
        val kcal = Fitness.kcalFromSteps(p, s[0] - s[1], s[1])
        val pct = if (p.goalSteps > 0) " · " + (s[0] * 100 / p.goalSteps) + "%" else ""
        return "👣 " + "%,d".format(s[0]).replace(',', '.') + tr(" passi · ", " steps · ") +
            String.format(java.util.Locale.ITALY, "%.2f km", km) + " · ${kcal.toInt()} kcal" + pct
    }

    /** Dopo ogni lettura: notifica obiettivo raggiunto o nuovo record (una volta al giorno). */
    fun checkGoals(ctx: Context) {
        val p = Core.settings.value
        if (!p.fitnessOn || !p.goalNotify) return
        val today = todaySteps()
        val key = dayKey(System.currentTimeMillis())
        val km = Fitness.kmFromSteps(p, today - between(startOfDay(System.currentTimeMillis()), System.currentTimeMillis())[1], between(startOfDay(System.currentTimeMillis()), System.currentTimeMillis())[1])
        val goalHit = (p.goalSteps > 0 && today >= p.goalSteps) || (p.goalKm > 0 && km >= p.goalKm)
        var msg: String? = null
        synchronized(lock) {
            if (goalHit && notifiedDay != key) {
                notifiedDay = key
                msg = tr("🎯 Obiettivo raggiunto: ", "🎯 Goal reached: ") + "%,d".format(today).replace(',', '.') + tr(" passi oggi. Bravo!", " steps today. Well done!")
            } else if (today > bestDay && bestDay > 2000 && notifiedDay != "$key+r") {
                notifiedDay = "$key+r"
                msg = tr("🏆 Nuovo record: ", "🏆 New record: ") + "%,d".format(today).replace(',', '.') + tr(" passi in un giorno!", " steps in a day!")
            }
            if (today > bestDay) bestDay = today
            save()
        }
        msg?.let { notify(ctx, it) }
    }

    private fun notify(ctx: Context, text: String) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("fitness", tr("Obiettivi fitness", "Fitness goals"), NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(ctx, 7, Intent(ctx, MainActivity::class.java).setData(android.net.Uri.parse("polaris://fitness")),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        nm.notify(4242, NotificationCompat.Builder(ctx, "fitness").setSmallIcon(R.drawable.ic_stat_polaris).setContentTitle("Polaris")
            .setContentText(text).setAutoCancel(true).setContentIntent(open).build())
    }

    // ------------------------------------------------------------------ lettura sensore

    /** Lettura singola del contapassi (registra e rilascia subito il sensore). */
    fun readOnce(ctx: Context, done: () -> Unit = {}) {
        if (!permitted(ctx)) { done(); return }
        val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
        val s = sm.getDefaultSensor(Sensor.TYPE_STEP_COUNTER) ?: run { done(); return }
        val h = android.os.Handler(android.os.Looper.getMainLooper())
        val l = object : SensorEventListener {
            var finished = false
            override fun onSensorChanged(e: SensorEvent) {
                if (finished) return
                finished = true
                sm.unregisterListener(this)
                runCatching { onCounter(e.values[0].toLong()); checkGoals(ctx) }
                done()
            }
            override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
        }
        sm.registerListener(l, s, SensorManager.SENSOR_DELAY_NORMAL)
        h.postDelayed({ if (!l.finished) { l.finished = true; sm.unregisterListener(l); done() } }, 8_000)
    }

    // ------------------------------------------------------------------ pianificazione

    private fun pending(ctx: Context) = PendingIntent.getBroadcast(ctx, 77, Intent(ctx, StepsReceiver::class.java).setAction(ACTION),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    const val ACTION = "com.tachionx.polaris.STEPS"

    /** Attiva/disattiva le letture periodiche (nessun consumo quando spento). */
    fun schedule(ctx: Context, on: Boolean) {
        val am = ctx.getSystemService(Context.ALARM_SERVICE) as AlarmManager
        val pi = pending(ctx)
        am.cancel(pi)
        if (on) {
            am.setInexactRepeating(AlarmManager.ELAPSED_REALTIME, SystemClock.elapsedRealtime() + AlarmManager.INTERVAL_HALF_HOUR,
                AlarmManager.INTERVAL_HALF_HOUR, pi)
            readOnce(ctx)
        }
    }
}

/** Sveglia periodica e riavvio del telefono: una lettura del contapassi e via. */
class StepsReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val on = runCatching { Core.settings.value.fitnessOn }.getOrDefault(false)
        if (!on) { if (intent.action == Steps.ACTION) Steps.schedule(ctx, false); return }
        if (intent.action == Intent.ACTION_BOOT_COMPLETED || intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) {
            Steps.schedule(ctx, true)
            if (Core.settings.value.fitnessLive) FitnessService.start(ctx)
            return
        }
        val res = goAsync()
        Steps.readOnce(ctx) { res.finish() }
    }
}
