package com.tachionx.polaris.track

import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Diagnostica del viaggio in corso (sempre attiva, azzerabile). */
data class LiveStats(
    val startedAt: Long = System.currentTimeMillis(),
    val distanceM: Double = 0.0,
    val movingS: Double = 0.0,
    val maxKmh: Double = 0.0,
    val minMovingKmh: Double = 0.0,
    val eleMin: Double? = null,
    val eleMax: Double? = null,
    val eleSum: Double = 0.0,
    val eleN: Int = 0,
    val ascent: Double = 0.0,
    val descent: Double = 0.0,
    val hardBrakes: Int = 0,
    val hardAccels: Int = 0,
    val continuousDrivingS: Double = 0.0,
) {
    val elapsedS get() = (System.currentTimeMillis() - startedAt) / 1000.0
    val avgKmh get() = if (elapsedS > 0) distanceM / elapsedS * 3.6 else 0.0
    val avgMovingKmh get() = if (movingS > 0) distanceM / movingS * 3.6 else 0.0
    val eleAvg get() = if (eleN > 0) eleSum / eleN else null
}

class TripRecorder {
    private val _live = MutableStateFlow(LiveStats())
    val live: StateFlow<LiveStats> = _live

    /** Registrazione di me stesso (GPS di questo telefono). */
    private val _self = MutableStateFlow<RecSession?>(null)
    val self: StateFlow<RecSession?> = _self
    /** Registrazione dell'amico che mi condivide la posizione in tempo reale. */
    private val _friend = MutableStateFlow<RecSession?>(null)
    val friend: StateFlow<RecSession?> = _friend

    private val _recording = MutableStateFlow(false)
    /** true se sto registrando me stesso. */
    val recording: StateFlow<Boolean> = _recording
    val anyActive: Boolean get() = _self.value != null || _friend.value != null

    private var last: Fix? = null
    private var lastEleRef: Double? = null
    private var stoppedSince = 0L

    fun reset() {
        _live.value = LiveStats()
        last = null
        lastEleRef = null
    }

    fun startSelf(activity: Sport, gate: Boolean, here: LL?): RecSession {
        val now = System.currentTimeMillis()
        val r = RecSession("r$now", null, activity, now, if (gate) here else null)
        // il primo punto subito: parte dal punto in cui si preme Registra
        last?.takeIf { now - it.time < 10_000 }?.let { f -> r.add(TrackPoint(f.ll.lat, f.ll.lon, f.altitude, now, f.speed), f.accuracy) }
        _self.value = r
        _recording.value = true
        return r
    }

    fun startFriend(name: String, activity: Sport, gate: Boolean, at: LivePoint?): RecSession {
        val now = System.currentTimeMillis()
        val r = RecSession("f$now", name, activity, now, if (gate) at?.ll else null)
        at?.let { r.add(TrackPoint(it.ll.lat, it.ll.lon, it.ele, now, it.speedMs), it.accuracy) }
        _friend.value = r
        return r
    }

    /** Ferma e restituisce la registrazione (da salvare). */
    fun stop(r: RecSession): RecSession {
        if (_self.value === r) { _self.value = null; _recording.value = false }
        if (_friend.value === r) _friend.value = null
        return r
    }

    /** Punti ricevuti dall'amico (in ordine, già deduplicati). */
    fun onFriendPoints(pts: List<LivePoint>) {
        val r = _friend.value ?: return
        for (p in pts) r.add(TrackPoint(p.ll.lat, p.ll.lon, p.ele, p.time, p.speedMs), p.accuracy)
    }

    fun onFix(f: Fix) {
        val prev = last
        last = f
        _self.value?.add(TrackPoint(f.ll.lat, f.ll.lon, f.altitude, f.time, f.speed), f.accuracy)
        if (f.accuracy > 60) return
        if (prev == null) return
        val dt = (f.time - prev.time) / 1000.0
        if (dt <= 0 || dt > 60) return
        val d = Geo.dist(prev.ll, f.ll)
        val s = _live.value
        val kmh = f.kmh.toDouble()
        val moving = kmh > 2.5 && d > 1.0
        var asc = s.ascent
        var desc = s.descent
        f.altitude?.let { e ->
            val ref = lastEleRef
            if (ref == null) lastEleRef = e else {
                if (e - ref > 4) { asc += e - ref; lastEleRef = e } else if (ref - e > 4) { desc += ref - e; lastEleRef = e }
            }
        }
        val accel = (f.speed - prev.speed) / dt
        val now = System.currentTimeMillis()
        if (kmh > 10) stoppedSince = 0L else if (stoppedSince == 0L) stoppedSince = now
        val cont = if (stoppedSince != 0L && now - stoppedSince > 15 * 60_000) 0.0
        else s.continuousDrivingS + if (kmh > 10) dt else 0.0
        _live.value = s.copy(
            distanceM = s.distanceM + if (moving) d else 0.0,
            movingS = s.movingS + if (moving) dt else 0.0,
            maxKmh = if (kmh > s.maxKmh && f.accuracy < 25 && kmh < 400) kmh else s.maxKmh,
            minMovingKmh = if (moving && (s.minMovingKmh == 0.0 || kmh < s.minMovingKmh)) kmh else s.minMovingKmh,
            eleMin = f.altitude?.let { e -> s.eleMin?.let { minOf(it, e) } ?: e } ?: s.eleMin,
            eleMax = f.altitude?.let { e -> s.eleMax?.let { maxOf(it, e) } ?: e } ?: s.eleMax,
            eleSum = s.eleSum + (f.altitude ?: 0.0),
            eleN = s.eleN + if (f.altitude != null) 1 else 0,
            ascent = asc,
            descent = desc,
            hardBrakes = s.hardBrakes + if (accel < -3.5 && prev.kmh > 20) 1 else 0,
            hardAccels = s.hardAccels + if (accel > 3.0) 1 else 0,
            continuousDrivingS = cont,
        )
    }
}

/** Posizione puntuale (mia o ricevuta da un amico) da registrare. */
data class LivePoint(val ll: LL, val time: Long, val speedMs: Float?, val ele: Double?, val accuracy: Float?)
