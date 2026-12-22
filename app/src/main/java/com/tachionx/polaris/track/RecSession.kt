package com.tachionx.polaris.track

import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Stato in tempo reale di una registrazione (per la UI). */
data class RecLive(
    val points: Int = 0,
    val distanceM: Double = 0.0,
    val movingS: Double = 0.0,
    val curKmh: Double = 0.0,
    val maxKmh: Double = 0.0,
    val ele: Double? = null,
    val ascent: Double = 0.0,
    val laps: List<Long> = emptyList(),
    val lastAt: Long = 0,
    val paused: Boolean = false,
    val pausedMs: Long = 0,
    val pauseStart: Long = 0,
)

/**
 * Una registrazione: di me stesso (GPS del telefono) o di un amico che mi condivide la posizione in tempo reale.
 * Filtri per attività: precisione minima, salti impossibili, punti fermi ammassati, campionamento adattivo.
 */
class RecSession(
    val id: String,
    /** null = me stesso; altrimenti nome dell'amico registrato. */
    val subject: String?,
    val sport: Sport,
    val startedAt: Long,
    /** Giro automatico al passaggio da questo punto (traguardo). */
    var gate: LL?,
) {
    private val buf = ArrayList<TrackPoint>()
    private val segStarts = ArrayList<Int>()
    /** Punti segnati durante la registrazione (con nota e foto). */
    val waypoints = ArrayList<Waypoint>()
    private val _live = MutableStateFlow(RecLive())
    val live: StateFlow<RecLive> = _live
    private val _line = MutableStateFlow<List<LL>>(emptyList())
    /** Traccia da disegnare (aggiornata a passi per non appesantire la mappa). */
    val line: StateFlow<List<LL>> = _line

    private var rejects = 0
    private var lastEleRef: Double? = null
    private var newSegment = false
    // traguardo
    private var gateArmed = false
    private var gateMin = Double.MAX_VALUE
    private var gateMinT = 0L

    val activity: Activity get() = sport.profile
    /** Contapassi all'inizio (solo per me stesso, se il fitness è attivo). */
    @Volatile var stepBase: Long? = null
    val isMe get() = subject == null
    val size get() = synchronized(buf) { buf.size }

    /** Aggiunge un punto (posizione GPS o ricevuta dall'amico). [accuracy] in metri, se nota. */
    fun add(p: TrackPoint, accuracy: Float?) {
        val s = _live.value
        if (s.paused) return
        val time = p.time ?: System.currentTimeMillis()
        if (time < startedAt - 2_000) return
        if (accuracy != null && accuracy > activity.maxAcc) return
        synchronized(buf) {
            val last = buf.lastOrNull()
            var d = 0.0
            if (last != null && !newSegment) {
                val dt = (time - (last.time ?: time)) / 1000.0
                if (dt <= 0.3) return
                d = Geo.dist(last.ll, p.ll)
                // salto impossibile per l'attività: scarta (ma dopo 5 scarti di fila riallinea)
                val implied = d / dt * 3.6
                if (implied > activity.maxKmh * 1.3 && d > (accuracy ?: 10f) * 2 && rejects < 5) { rejects++; return }
                rejects = 0
                val dop = p.speed?.toDouble()?.times(3.6)
                val kmh = if (dop != null && Analysis.plausible(dop, implied)) dop else implied
                val acc = (accuracy ?: 8f).toDouble()
                // fermi: niente punti ammassati dal rumore GPS (solo un punto ogni 3 intervalli)
                if (kmh < activity.movingKmh && d < maxOf(activity.stepM, acc * 0.6) && dt * 1000 < activity.gapMs * 3) return
                if (d < activity.stepM && dt * 1000 < activity.gapMs) return
            }
            if (newSegment && buf.isNotEmpty()) segStarts.add(buf.size)
            val wasNew = newSegment
            newSegment = false
            val pt = p.copy(time = time)
            buf.add(pt)
            // statistiche in diretta
            var asc = s.ascent
            p.ele?.let { e ->
                val ref = lastEleRef
                if (ref == null) lastEleRef = e else if (e - ref > 4) { asc += e - ref; lastEleRef = e } else if (ref - e > 4) lastEleRef = e
            }
            val dt = if (last != null && !wasNew) (time - (last.time ?: time)) / 1000.0 else 0.0
            val add = if (wasNew) 0.0 else d
            val implied = if (dt > 0) add / dt * 3.6 else 0.0
            val dop = p.speed?.toDouble()?.times(3.6)
            val kmh = if (dop != null && (dt <= 0 || Analysis.plausible(dop, implied))) dop else implied
            val laps = checkGate(pt, s.laps)
            _live.value = s.copy(
                points = buf.size,
                distanceM = s.distanceM + add,
                movingS = s.movingS + if (dt in 0.0..60.0 && kmh >= activity.movingKmh) dt else 0.0,
                curKmh = kmh,
                maxKmh = if (kmh > s.maxKmh && kmh < activity.maxKmh && (accuracy ?: 0f) < 25f) kmh else s.maxKmh,
                ele = p.ele ?: s.ele,
                ascent = asc,
                laps = laps,
                lastAt = time,
            )
            if (buf.size < 60 || buf.size % 3 == 0) _line.value = buf.map { it.ll }
        }
    }

    /** Traguardo automatico: giro quando si ripassa entro il raggio, nel punto di massimo avvicinamento. */
    private fun checkGate(p: TrackPoint, laps: List<Long>): List<Long> {
        val g = gate ?: return laps
        val r = activity.gateM
        val d = Geo.dist(g, p.ll)
        if (!gateArmed) {
            if (d > r * 4) gateArmed = true
            return laps
        }
        if (d <= r) {
            if (d < gateMin) { gateMin = d; gateMinT = p.time ?: System.currentTimeMillis() }
            return laps
        }
        if (gateMin < Double.MAX_VALUE) {
            val t = gateMinT
            gateMin = Double.MAX_VALUE
            gateArmed = d > r * 4
            if (laps.isEmpty() || t - laps.last() > 5_000) return laps + t
        }
        if (d > r * 4) gateArmed = true
        return laps
    }

    /** Giro manuale (es. l'allenatore preme quando il pilota passa sul traguardo). */
    fun lap(at: Long = System.currentTimeMillis()) {
        val s = _live.value
        if (s.laps.isNotEmpty() && at - s.laps.last() < 1_000) return
        _live.value = s.copy(laps = s.laps + at)
    }

    fun togglePause() {
        val s = _live.value
        val now = System.currentTimeMillis()
        _live.value = if (s.paused) {
            newSegment = true
            s.copy(paused = false, pausedMs = s.pausedMs + (now - s.pauseStart), pauseStart = 0)
        } else s.copy(paused = true, pauseStart = now)
    }

    /** Tempo da quando si è premuto Registra, al netto delle pause. */
    fun activeMs(now: Long = System.currentTimeMillis()): Long {
        val s = _live.value
        val paused = s.pausedMs + if (s.paused) now - s.pauseStart else 0
        return (now - startedAt - paused).coerceAtLeast(0)
    }

    fun toTrack(name: String, vehicle: String, ended: Long = System.currentTimeMillis()): Track {
        val s = _live.value
        val pts = synchronized(buf) { ArrayList(buf) }
        val paused = s.pausedMs + if (s.paused) ended - s.pauseStart else 0
        return Track(
            id = id, name = name, kind = TrackKind.RECORDED, vehicle = vehicle, created = startedAt,
            points = pts, waypoints = synchronized(waypoints) { ArrayList(waypoints) }, activity = sport.id, subject = subject,
            laps = s.laps, segStarts = synchronized(buf) { ArrayList(segStarts) },
            startedAt = startedAt, endedAt = ended, pausedMs = paused,
        )
    }
}
