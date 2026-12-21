package com.tachionx.polaris.track

import com.tachionx.polaris.util.Geo
import kotlin.math.max
import kotlin.math.min

/** Parziale (km/split) o giro. */
data class Split(
    val index: Int,
    val distM: Double,
    val timeS: Double,
    val avgKmh: Double,
    val maxKmh: Double,
    val eleDelta: Double?,
)

data class Zone(val fromKmh: Double, val toKmh: Double, val seconds: Double)

/**
 * Analisi tecnica di una traccia: velocità punto per punto (filtrata), parziali, giri, zone di velocità,
 * dislivelli con quota smussata, discese (sci/downhill). Robusta anche per tracce senza tempi (pianificate/importate).
 */
class Analysis(val track: Track) {
    private val pts = track.points
    val n = pts.size
    val activity: Activity = track.act ?: Activity.CAR

    /** Inizio segmento (dopo una pausa) per ogni punto. */
    private val isBreak = BooleanArray(n).also { b -> track.segStarts.forEach { if (it in 0 until n) b[it] = true } }

    /** Distanza cumulata (m), senza contare i salti tra un segmento e l'altro. */
    val cum = DoubleArray(n).also { c ->
        for (i in 1 until n) c[i] = c[i - 1] + if (isBreak[i]) 0.0 else Geo.dist(pts[i - 1].ll, pts[i].ll)
    }

    val hasTime = n >= 2 && pts.all { it.time != null } && (pts.last().time!! - pts.first().time!!) > 0
    private fun t(i: Int) = pts[i].time!!

    /** Velocità filtrata in km/h per punto (null se la traccia non ha tempi). */
    val kmh: DoubleArray? = if (!hasTime) null else computeSpeeds()

    private fun computeSpeeds(): DoubleArray {
        val raw = DoubleArray(n)
        for (i in 0 until n) {
            // velocità media su una finestra di ±2 punti (stesso segmento), almeno ~1 s
            var a = i; var b = i
            while (a > 0 && i - a < 2 && !isBreak[a]) a--
            while (b < n - 1 && b - i < 2 && !isBreak[b + 1]) b++
            val dt = (t(b) - t(a)) / 1000.0
            val derived = if (dt >= 0.8) (cum[b] - cum[a]) / dt * 3.6 else 0.0
            val dop = pts[i].speed?.toDouble()?.times(3.6)
            raw[i] = (if (dop != null && (dt < 0.8 || Analysis.plausible(dop, derived))) dop else derived)
                .coerceIn(0.0, activity.maxKmh * 1.15)
        }
        // mediana a 5 per eliminare i picchi isolati
        val out = DoubleArray(n)
        val w = DoubleArray(5)
        for (i in 0 until n) {
            var k = 0
            for (j in max(0, i - 2)..min(n - 1, i + 2)) w[k++] = raw[j]
            val s = w.copyOf(k).also { it.sort() }
            out[i] = s[k / 2]
        }
        return out
    }

    /** Quota smussata (media mobile ±2) per dislivelli realistici. */
    val ele: DoubleArray? = run {
        if (pts.none { it.ele != null }) return@run null
        val e = DoubleArray(n)
        var last = pts.firstNotNullOf { it.ele }
        for (i in 0 until n) { pts[i].ele?.let { last = it }; e[i] = last }
        DoubleArray(n) { i ->
            var s = 0.0; var c = 0
            for (j in max(0, i - 2)..min(n - 1, i + 2)) { s += e[j]; c++ }
            s / c
        }
    }

    // ------------------------------ STATISTICHE ------------------------------

    val stats: TrackStats = run {
        var asc = 0.0; var desc = 0.0; var descents = 0
        ele?.let { e ->
            var ref = e[0]
            var peak = e[0]
            var valley = e[0]
            var counted = false
            for (i in 1 until n) {
                val d = e[i] - ref
                if (d > 3) { asc += d; ref = e[i] } else if (d < -3) { desc -= d; ref = e[i] }
                // discese: calo ≥ 40 m da un massimo; nuova discesa solo dopo una risalita ≥ 40 m (es. impianto)
                if (!counted) {
                    if (e[i] > peak) peak = e[i]
                    if (peak - e[i] >= 40) { descents++; counted = true; valley = e[i] }
                } else {
                    if (e[i] < valley) valley = e[i]
                    if (e[i] - valley >= 40) { counted = false; peak = e[i] }
                }
            }
        }
        var moving = 0.0
        var maxV = 0.0; var maxI = -1; var minV = Double.MAX_VALUE
        val v = kmh
        if (v != null) {
            for (i in 1 until n) {
                if (isBreak[i]) continue
                val dt = (t(i) - t(i - 1)) / 1000.0
                if (dt <= 0) continue
                val seg = (cum[i] - cum[i - 1]) / dt * 3.6
                if (seg >= activity.movingKmh || v[i] >= activity.movingKmh) moving += dt
            }
            for (i in 0 until n) {
                if (v[i] > maxV) { maxV = v[i]; maxI = i }
                if (v[i] >= activity.movingKmh && v[i] < minV) minV = v[i]
            }
        }
        val span = if (hasTime) (t(n - 1) - t(0)) / 1000.0 else 0.0
        val elapsed = if (track.startedAt != null && track.endedAt != null) (track.endedAt - track.startedAt) / 1000.0 else span
        val paused = track.pausedMs / 1000.0
        val active = (elapsed - paused).coerceAtLeast(span.coerceAtMost(elapsed))
        val dist = if (n > 0) cum[n - 1] else 0.0
        val e = ele
        TrackStats(
            distanceM = dist,
            durationS = active,
            movingS = moving.coerceAtMost(active.takeIf { it > 0 } ?: moving),
            maxKmh = maxV,
            minKmh = if (minV == Double.MAX_VALUE) 0.0 else minV,
            avgKmh = if (active > 0) dist / active * 3.6 else 0.0,
            avgMovingKmh = if (moving > 0) dist / moving * 3.6 else 0.0,
            eleMax = e?.maxOrNull(),
            eleMin = e?.minOrNull(),
            eleAvg = e?.average(),
            ascent = asc,
            descent = desc,
            elapsedS = elapsed,
            pausedS = paused,
            maxIndex = maxI,
            descents = descents,
            hasTime = hasTime,
        )
    }

    // ------------------------------ PARZIALI ------------------------------

    /** Indice dell'ultimo punto con tempo ≤ [time] (ricerca binaria). */
    private fun idxAt(time: Long): Int {
        var lo = 0; var hi = n - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (t(m) <= time) lo = m else hi = m - 1 }
        return lo
    }

    private fun distAtTime(time: Long): Double {
        if (time <= t(0)) return 0.0
        if (time >= t(n - 1)) return cum[n - 1]
        val i = idxAt(time)
        val j = min(i + 1, n - 1)
        val dt = (t(j) - t(i)).toDouble()
        return if (dt <= 0) cum[i] else cum[i] + (cum[j] - cum[i]) * (time - t(i)) / dt
    }

    private fun timeAtDist(d: Double): Double {
        var lo = 0; var hi = n - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (cum[m] <= d) lo = m else hi = m - 1 }
        val j = min(lo + 1, n - 1)
        val dd = cum[j] - cum[lo]
        return if (dd <= 0) t(lo).toDouble() else t(lo) + (t(j) - t(lo)) * (d - cum[lo]) / dd
    }

    private fun eleAtDist(d: Double): Double? {
        val e = ele ?: return null
        var lo = 0; var hi = n - 1
        while (lo < hi) { val m = (lo + hi + 1) / 2; if (cum[m] <= d) lo = m else hi = m - 1 }
        return e[lo]
    }

    private fun maxBetween(t0: Long, t1: Long): Double {
        val v = kmh ?: return 0.0
        var m = 0.0
        for (i in idxAt(t0)..idxAt(t1)) if (v[i] > m) m = v[i]
        return m
    }

    /** Parziali ogni [Activity.splitM] metri (es. km per la corsa). */
    val splits: List<Split> = run {
        if (!hasTime || n < 2) return@run emptyList()
        val L = activity.splitM
        val total = cum[n - 1]
        val out = ArrayList<Split>()
        var d0 = 0.0
        var k = 1
        while (d0 < total - 1) {
            val d1 = min(k * L, total)
            if (d1 - d0 < L * 0.15 && out.isNotEmpty()) break
            val ta = timeAtDist(d0); val tb = timeAtDist(d1)
            val dt = (tb - ta) / 1000.0
            if (dt > 0) out.add(Split(k, d1 - d0, dt, (d1 - d0) / dt * 3.6, maxBetween(ta.toLong(), tb.toLong()),
                eleAtDist(d1)?.let { b -> eleAtDist(d0)?.let { a -> b - a } }))
            d0 = d1; k++
            if (out.size > 500) break
        }
        out
    }

    /** Giri: tra i passaggi al traguardo (inizio registrazione → giro 1 → … → stop). */
    val laps: List<Split> = run {
        if (!hasTime || track.laps.isEmpty()) return@run emptyList()
        val marks = (listOf(t(0)) + track.laps.filter { it > t(0) && it < t(n - 1) }.sorted() + listOf(t(n - 1))).distinct()
        (1 until marks.size).mapNotNull { i ->
            val a = marks[i - 1]; val b = marks[i]
            val dt = (b - a) / 1000.0
            if (dt <= 0.5) null else {
                val d = distAtTime(b) - distAtTime(a)
                Split(i, d, dt, d / dt * 3.6, maxBetween(a, b),
                    ele?.let { e -> e[idxAt(b)] - e[idxAt(a)] })
            }
        }
    }

    /** Il giro migliore (escluso l'ultimo tratto se molto più corto: tipico rientro dopo il traguardo). */
    val bestLap: Int? = run {
        if (laps.size < 2) return@run laps.firstOrNull()?.index
        val med = laps.map { it.distM }.sorted()[laps.size / 2]
        laps.filter { it.distM > med * 0.6 }.minByOrNull { it.timeS }?.index
    }

    /** Tempo trascorso in 5 fasce di velocità (relative al massimo). */
    val zones: List<Zone> = run {
        val v = kmh ?: return@run emptyList()
        val top = stats.maxKmh
        if (top < 1) return@run emptyList()
        val edges = doubleArrayOf(activity.movingKmh, top * 0.4, top * 0.6, top * 0.8, top * 0.9, top + 0.01)
        val secs = DoubleArray(5)
        for (i in 1 until n) {
            if (isBreak[i]) continue
            val dt = (t(i) - t(i - 1)) / 1000.0
            if (dt <= 0 || dt > 120) continue
            val s = (v[i] + v[i - 1]) / 2
            for (z in 0 until 5) if (s >= edges[z] && s < edges[z + 1]) { secs[z] += dt; break }
        }
        (0 until 5).map { Zone(edges[it], edges[it + 1], secs[it]) }
    }

    /** Colore per tratto: 0 = lento … 1 = veloce (tra il 5° e il 95° percentile). */
    fun speedBuckets(buckets: Int = 10): IntArray? {
        val v = kmh ?: return null
        val sorted = v.copyOf().also { it.sort() }
        val lo = sorted[(n * 0.05).toInt().coerceIn(0, n - 1)]
        val hi = max(sorted[(n * 0.95).toInt().coerceIn(0, n - 1)], lo + 1)
        return IntArray(n) { i -> (((v[i] - lo) / (hi - lo)).coerceIn(0.0, 1.0) * (buckets - 1)).toInt() }
    }

    /** Velocità campionata per il grafico: (distanza, km/h). */
    fun speedProfile(maxPts: Int = 400): List<Pair<Double, Double>> {
        val v = kmh ?: return emptyList()
        val step = max(1, n / maxPts)
        return (0 until n step step).map { cum[it] to v[it] }
    }

    fun eleProfile(maxPts: Int = 400): List<Pair<Double, Double>> {
        val e = ele ?: return emptyList()
        val step = max(1, n / maxPts)
        return (0 until n step step).map { cum[it] to e[it] }
    }

    companion object {
        private val cache = object : LinkedHashMap<String, Analysis>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Analysis>?) = size > 24
        }

        /** Analisi in cache (chiave: id + numero punti + giri). */
        @Synchronized
        fun of(t: Track): Analysis {
            val k = "${t.id}:${t.points.size}:${t.laps.size}:${t.activity}"
            return cache.getOrPut(k) { Analysis(t) }
        }

        fun statsOf(t: Track): TrackStats = of(t).stats

        /** Velocità Doppler del GPS credibile rispetto a quella calcolata dagli spostamenti? (alcuni GPS danno 0 in movimento) */
        fun plausible(doppler: Double, derived: Double): Boolean = doppler <= derived * 3 + 10 && doppler >= derived * 0.4 - 4

        fun fmtLap(s: Double): String {
            val tenths = Math.round(s * 10)
            val m = tenths / 600; val sec = (tenths / 10) % 60; val d = tenths % 10
            return if (m >= 60) "%d:%02d:%02d".format(m / 60, m % 60, sec) else "%d:%02d.%d".format(m, sec, d)
        }
    }
}
