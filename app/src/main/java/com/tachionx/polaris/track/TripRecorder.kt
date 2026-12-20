package com.tachionx.polaris.track

import com.tachionx.polaris.util.Geo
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
    private val _recording = MutableStateFlow(false)
    val recording: StateFlow<Boolean> = _recording
    private val _points = MutableStateFlow<List<TrackPoint>>(emptyList())
    val points: StateFlow<List<TrackPoint>> = _points
    private val _paused = MutableStateFlow(false)
    val paused: StateFlow<Boolean> = _paused
    var recordStart = 0L
        private set

    private var last: Fix? = null
    private var lastEleRef: Double? = null
    private var stoppedSince = 0L

    fun reset() {
        _live.value = LiveStats()
        last = null
        lastEleRef = null
    }

    private val buf = ArrayList<TrackPoint>()

    fun startRecording() {
        buf.clear()
        _points.value = emptyList()
        recordStart = System.currentTimeMillis()
        _paused.value = false
        _recording.value = true
    }

    fun togglePause() { _paused.value = !_paused.value }

    fun stopRecording(): List<TrackPoint> {
        _recording.value = false
        val p = ArrayList(buf)
        buf.clear()
        _points.value = emptyList()
        return p
    }

    fun onFix(f: Fix) {
        val prev = last
        last = f
        if (f.accuracy > 60) return
        if (_recording.value && !_paused.value) {
            val lp = buf.lastOrNull()
            // registra se ci si è mossi abbastanza (risparmia spazio senza perdere dettaglio)
            if (lp == null || Geo.dist(lp.ll, f.ll) >= 4.0 || (f.time - (lp.time ?: 0)) > 30_000) {
                buf.add(TrackPoint(f.ll.lat, f.ll.lon, f.altitude, f.time, f.speed))
                if (buf.size < 50 || buf.size % 3 == 0) _points.value = ArrayList(buf)
            }
        }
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
