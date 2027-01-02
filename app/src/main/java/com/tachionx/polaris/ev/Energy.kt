package com.tachionx.polaris.ev

import com.tachionx.polaris.net.Route
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min

/** Meteo usato per il consumo: temperatura, vento (km/h) e direzione DA cui soffia (gradi). */
data class EvWeather(val tempC: Double, val windKmh: Double, val windFrom: Double)

/** Energia consumata lungo un percorso: kWh cumulati alla distanza (metri) dall'inizio. */
class Profile(val dist: DoubleArray, val kwh: DoubleArray) {
    val total get() = kwh.lastOrNull() ?: 0.0
    val length get() = dist.lastOrNull() ?: 0.0

    fun at(d: Double): Double {
        if (dist.isEmpty()) return 0.0
        if (d <= dist[0]) return kwh[0]
        if (d >= dist[dist.lastIndex]) return kwh[kwh.lastIndex]
        var lo = 0
        var hi = dist.lastIndex
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (dist[m] <= d) lo = m else hi = m }
        val span = dist[hi] - dist[lo]
        return if (span <= 0) kwh[lo] else kwh[lo] + (kwh[hi] - kwh[lo]) * (d - dist[lo]) / span
    }

    /** Distanza (m) alla quale si sono consumati [e] kWh partendo dalla distanza [from]; oltre la fine: lunghezza totale. */
    fun reach(from: Double, e: Double): Double {
        val target = at(from) + e
        if (target >= total) return length
        var lo = 0
        var hi = dist.lastIndex
        while (hi - lo > 1) { val m = (lo + hi) ushr 1; if (kwh[m] <= target) lo = m else hi = m }
        val span = kwh[hi] - kwh[lo]
        return if (span <= 0) dist[lo] else dist[lo] + (dist[hi] - dist[lo]) * (target - kwh[lo]) / span
    }
}

/**
 * Stima dei consumi di un'auto elettrica.
 * Forma della curva da un'auto tipo (attrito, aria, servizi di bordo), scalata sul consumo medio dichiarato dall'utente;
 * poi salite e discese (con recupero in frenata), temperatura e vento.
 */
object Energy {
    /** Wh/km dell'auto tipo a 90 km/h costanti, 20 °C, senza vento. */
    private const val REF = 140.0
    private const val DRIVE = 0.88   // rendimento dalla batteria alle ruote
    private const val REGEN = 0.72   // quota recuperata in discesa

    /** Wh/km dell'auto tipo in piano a [vKmh], con [headKmh] di vento contrario. */
    fun generic(vKmh: Double, headKmh: Double = 0.0): Double {
        val v = max(vKmh, 8.0)
        val air = max(0.0, (v + headKmh) / 3.6)
        val force = 186.0 + 0.5 * 1.2 * 0.62 * air * air          // rotolamento + aria, newton
        var wh = force / DRIVE / 3.6 + 700.0 / v                   // + servizi di bordo (700 W)
        if (v < 60) wh *= 1.0 + 0.25 * (60 - v) / 60               // città: ripartenze e frenate
        return wh
    }

    /** Il freddo costa (riscaldamento, batteria): circa +1% per grado sotto i 20 °C; un po' anche il gran caldo. */
    fun tempFactor(t: Double): Double = when {
        t < 20 -> 1.0 + 0.01 * min(45.0, 20 - t)
        t > 28 -> 1.0 + 0.006 * min(20.0, t - 28)
        else -> 1.0
    }

    /** Wh/km stimati per quest'auto in piano. Il consumo dichiarato vale come media di un anno (circa 8 °C). */
    fun whPerKm(car: EvCar, vKmh: Double, headKmh: Double = 0.0, tempC: Double? = null): Double =
        generic(vKmh, headKmh) * (car.whKm * 0.89 / REF) * tempFactor(tempC ?: 8.0)

    /** kWh per [meters] di dislivello: positivi in salita, negativi (recupero) in discesa. */
    fun climbKwh(car: EvCar, meters: Double): Double {
        val j = car.massKg * 9.81 * meters / 3.6e6
        return if (meters >= 0) j / DRIVE else j * REGEN
    }

    /** Punti del percorso a passo regolare (al massimo [max] tratti): distanze dall'inizio e coordinate. */
    fun sample(r: Route, max: Int = 280): Pair<DoubleArray, List<LL>> {
        val len = r.cum.lastOrNull() ?: 0.0
        if (r.points.size < 2 || len <= 0) return DoubleArray(0) to emptyList()
        val n = (len / 500.0).toInt().coerceIn(2, max)
        val d = DoubleArray(n + 1) { it * len / n }
        val pts = ArrayList<LL>(n + 1)
        var i = 0
        for (k in 0..n) {
            while (i < r.points.size - 2 && r.cum[i + 1] < d[k]) i++
            val span = r.cum[i + 1] - r.cum[i]
            pts.add(if (span <= 0) r.points[i] else Geo.interpolate(r.points[i], r.points[i + 1], ((d[k] - r.cum[i]) / span).coerceIn(0.0, 1.0)))
        }
        return d to pts
    }

    /**
     * Profilo dei consumi. [dist]/[pts] da [sample]; [ele] = quote dei punti (null = percorso considerato piano);
     * la velocità di ogni tratto viene dai tempi delle manovre del percorso.
     */
    fun profile(r: Route, car: EvCar, dist: DoubleArray, pts: List<LL>, ele: List<Double>?, w: EvWeather?): Profile {
        if (dist.size < 2) return Profile(doubleArrayOf(0.0), doubleArrayOf(0.0))
        // velocità media (km/h) per ogni manovra, lungo la distanza
        val mb = ArrayList<Double>(); val me = ArrayList<Double>(); val mv = ArrayList<Double>()
        val last = r.points.lastIndex
        for (m in r.maneuvers) {
            val b = r.cum[m.begin.coerceIn(0, last)]
            val e = r.cum[m.end.coerceIn(0, last)]
            if (e > b && m.timeS > 0) { mb.add(b); me.add(e); mv.add((e - b) / m.timeS * 3.6) }
        }
        val avg = if (r.timeS > 0) r.lengthM / r.timeS * 3.6 else 60.0
        // quote: si smussano i salti del modello del terreno (ponti, gallerie)
        val h = ele?.takeIf { it.size == dist.size }?.let { e ->
            DoubleArray(e.size) { i -> (e[(i - 1).coerceAtLeast(0)] + 2 * e[i] + e[(i + 1).coerceAtMost(e.lastIndex)]) / 4 }
        }
        val out = DoubleArray(dist.size)
        var k = 0
        for (i in 1 until dist.size) {
            val len = dist[i] - dist[i - 1]
            val mid = (dist[i] + dist[i - 1]) / 2
            while (k < mb.size - 1 && me[k] < mid) k++
            val v = (if (mb.isNotEmpty() && mid >= mb[k] && mid <= me[k]) mv[k] else avg).coerceIn(10.0, 150.0)
            val head = if (w != null && w.windKmh > 3) 0.6 * w.windKmh * cos(Math.toRadians(Geo.bearing(pts[i - 1], pts[i]) - w.windFrom)) else 0.0
            var e = whPerKm(car, v, head, w?.tempC) * len / 1e6
            if (h != null) e += climbKwh(car, h[i] - h[i - 1])
            // in discesa ripida il recupero può superare il consumo: la batteria si ricarica un po'
            out[i] = out[i - 1] + e
        }
        return Profile(dist, out)
    }

    /** Potenza (kW) che l'auto accetta da una colonnina rapida di [stationKw] quando è carica al [soc] (0..1). */
    fun dcPower(car: EvCar, stationKw: Double, soc: Double): Double {
        val f = when {
            soc <= 0.30 -> 1.0
            soc <= 0.80 -> 1.0 - (soc - 0.30) / 0.50 * 0.65
            else -> 0.35 - (soc - 0.80) / 0.20 * 0.29
        }
        // limite fisico della batteria: da circa 3,4 volte la capacità (a batteria scarica) a 1,1 volte all'80%
        val c = when {
            soc <= 0.20 -> 3.4
            soc <= 0.80 -> 3.4 - (soc - 0.20) / 0.60 * 2.3
            else -> 1.1 - (soc - 0.80) / 0.20 * 0.85
        }
        return max(1.0, min(stationKw, min(car.dcKw * f, car.kwh * c)))
    }

    /** Minuti per passare da [from] a [to] (0..1) a una colonnina di [kw]; [dc] = rapida. Comprende collegamento e avvio. */
    fun chargeMinutes(car: EvCar, kw: Double, dc: Boolean, from: Double, to: Double): Double {
        if (to <= from) return 0.0
        var h = 0.0
        var s = from
        while (s < to - 1e-9) {
            val step = min(0.01, to - s)
            val p = if (dc) dcPower(car, kw, s + step / 2) else max(1.0, min(kw, car.acKw)) * (if (s > 0.95) 0.5 else 1.0)
            h += car.kwh * step / (p * 0.93)
            s += step
        }
        return h * 60 * 1.05 + 2.0
    }

    /** Autonomia stimata (km) con la carica [soc] (0..1) a consumo medio. */
    fun rangeKm(car: EvCar, soc: Double, tempC: Double? = null): Double =
        (soc.coerceAtLeast(0.0) * car.kwh * 1000.0) / (car.whKm * tempFactor(tempC ?: 8.0) / tempFactor(8.0))
}
