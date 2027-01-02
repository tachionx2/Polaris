package com.tachionx.polaris.ev

import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.Route
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlin.math.max
import kotlin.math.min

/** Tipi di viaggio proposti. */
enum class PlanKind(private val it: String, private val en: String, val emoji: String) {
    FAST("Più veloce", "Fastest", "⚡"), FEW("Meno soste", "Fewest stops", "🎯"), SAFE("Più prudente", "Safest", "🛡️");
    val label get() = tr(it, en)

    companion object { fun of(s: String) = entries.firstOrNull { it.name == s } ?: FAST }
}

/** Colonnina candidata: distanza lungo il percorso [d] (m), scostamento dal tracciato [off] (m), uso possibile. */
class Cand(val ch: Charger, val d: Double, val off: Double, val use: Use)

/** Sosta di ricarica: cariche all'arrivo e alla ripartenza (0..1), minuti di ricarica. */
data class PlanStop(val ch: Charger, val d: Double, val use: Use, val arrive: Double, val depart: Double, val minutes: Double)

/**
 * Viaggio proposto. [arrive] = carica a destinazione; [over] = in almeno una sosta serve ricaricare oltre il limite scelto;
 * [ok] = false se nemmeno così si arriva (mancano colonnine adatte).
 */
data class Plan(val kind: PlanKind, val stops: List<PlanStop>, val arrive: Double, val chargeMin: Double, val ok: Boolean, val over: Boolean) {
    val key get() = stops.joinToString("|") { it.ch.id }
}

/** Una tappa del viaggio valutata: carica all'arrivo e, se è una ricarica, alla ripartenza con i minuti necessari. */
data class LegSoc(val arrive: Double, val depart: Double, val minutes: Double, val charge: Boolean)

object Planner {
    /** Strada in più per uscire dal percorso e tornarci, rispetto alla distanza in linea d'aria. */
    private const val WIND = 1.4

    /** Candidate: compatibili con l'auto, proiettate sul percorso; per ogni tratto di 8 km restano le 3 migliori. */
    fun candidates(r: Route, chargers: List<Charger>, car: EvCar, exclude: Set<String> = emptySet(), maxOffM: Double = 3000.0): List<Cand> {
        val pts = r.points
        if (pts.size < 2) return emptyList()
        // griglia dei segmenti del percorso per trovare in fretta il punto più vicino a ogni colonnina
        val cell = 0.03
        val grid = HashMap<Long, MutableList<Int>>()
        fun key(la: Double, lo: Double) = Math.floor(la / cell).toLong() * 100_000L + Math.floor(lo / cell).toLong()
        for (i in 0 until pts.size - 1) grid.getOrPut(key(pts[i].lat, pts[i].lon)) { ArrayList() }.add(i)
        val out = ArrayList<Cand>()
        for (c in chargers) {
            if (c.id in exclude) continue
            val use = c.usable(car) ?: continue
            var best = Double.MAX_VALUE; var bi = -1; var bt = 0.0
            for (dy in -1..1) for (dx in -1..1) grid[key(c.ll.lat + dy * cell, c.ll.lon + dx * cell)]?.forEach { i ->
                val (d, t) = Geo.pointSegment(c.ll, pts[i], pts[i + 1])
                if (d < best) { best = d; bi = i; bt = t }
            }
            if (bi < 0 || best > maxOffM) continue
            out.add(Cand(c, r.cum[bi] + (r.cum[bi + 1] - r.cum[bi]) * bt, best, use))
        }
        fun score(c: Cand) = c.use.kw + 6.0 * min(c.ch.points ?: 1, 8) - c.off / 60.0 + (if (c.use.known) 10 else 0)
        return out.groupBy { (it.d / 8000).toInt() }.values.flatMap { g -> g.sortedByDescending { score(it) }.take(3) }.sortedBy { it.d }
    }

    private fun detourKwh(car: EvCar, c: Cand) = c.off * WIND / 1000.0 * car.whKm / 1000.0
    private fun detourMin(c: Cand) = 2 * c.off * WIND / 1000.0 / 35.0 * 60.0

    /** Piccola penalità (minuti) per le stazioni meno affidabili: pochi punti di ricarica, potenza non dichiarata. */
    private fun risk(c: Cand, kind: PlanKind): Double {
        val n = c.ch.points ?: 0
        val few = when { n >= 4 -> 0.0; n >= 2 -> 2.0; else -> 4.0 }
        val unknown = if (c.use.known) 0.0 else 3.0
        return (few + unknown) * (if (kind == PlanKind.SAFE) 3.0 else 1.0)
    }

    /**
     * Sceglie le soste. [profile] = consumi lungo il percorso; [soc0] carica alla partenza, [reserve] carica minima
     * all'arrivo a colonnine e destinazione, [cap] fino a quanto si ricarica (tutti 0..1).
     * Regola: a ogni sosta si ricarica quanto basta per arrivare alla successiva con la riserva (più un piccolo margine);
     * tra tutte le combinazioni possibili si prende quella col minor tempo totale (ricariche + soste + deviazioni).
     */
    fun plan(profile: Profile, car: EvCar, soc0: Double, reserve: Double, cap: Double, cands: List<Cand>, kind: PlanKind): Plan {
        val b = car.kwh
        val res = (reserve + (if (kind == PlanKind.SAFE) 0.10 else 0.0)).coerceAtMost(0.5)
        val infl = if (kind == PlanKind.SAFE) 1.08 else 1.0
        val total = profile.total * infl
        if (soc0 - total / b >= res - 1e-6) return Plan(kind, emptyList(), soc0 - profile.total / b, 0.0, true, false)
        val perStop = when (kind) { PlanKind.FAST -> 5.0; PlanKind.FEW -> 45.0; PlanKind.SAFE -> 7.0 }
        for (limit in listOf(max(cap, res + 0.2), 1.0).distinct()) {
            solve(profile, car, soc0, res, limit, cands, kind, perStop, infl)?.let { idx ->
                return simulate(profile, car, soc0, res, limit, idx.map { cands[it] }, kind, infl, over = limit > cap + 1e-6)
            }
        }
        // non si arriva: si mostra fin dove porta la carica, senza soste
        return Plan(kind, emptyList(), soc0 - profile.total / b, 0.0, false, false)
    }

    private fun solve(profile: Profile, car: EvCar, soc0: Double, res: Double, cap: Double, cands: List<Cand>, kind: PlanKind, perStop: Double, infl: Double): List<Int>? {
        val n = cands.size
        if (n == 0) return null
        val b = car.kwh
        val eAt = DoubleArray(n) { profile.at(cands[it].d) * infl }
        val det = DoubleArray(n) { detourKwh(car, cands[it]) }
        val total = profile.total * infl
        val inf = Double.MAX_VALUE
        // stato 0: arrivato direttamente dalla partenza (carica nota); stato 1: arrivato da un'altra colonnina (carica = riserva)
        val cost = Array(n) { doubleArrayOf(inf, inf) }
        val prev = Array(n) { intArrayOf(-1, -1) }      // indice*2+stato della sosta precedente
        val arr0 = DoubleArray(n) { soc0 - (eAt[it] + det[it]) / b }
        for (j in 0 until n) if (arr0[j] >= res - 1e-6) cost[j][0] = 0.0
        var bestEnd = inf; var endPrev = -1
        for (i in 0 until n) for (s in 0..1) {
            val ci = cost[i][s]
            if (ci == inf) continue
            val arrI = if (s == 0) arr0[i] else res
            val c = cands[i]
            val fixed = perStop + detourMin(c) + risk(c, kind)
            // verso la destinazione
            val needEnd = (total - eAt[i] + det[i]) / b
            val depEnd = res + needEnd
            if (depEnd <= cap + 1e-6 && depEnd > arrI) {
                val t = ci + fixed + Energy.chargeMinutes(car, c.use.kw, c.use.dc, arrI, depEnd)
                if (t < bestEnd) { bestEnd = t; endPrev = i * 2 + s }
            }
            // verso le colonnine successive raggiungibili
            for (j in i + 1 until n) {
                val need = (eAt[j] - eAt[i] + det[i] + det[j]) / b
                if (need <= 0) continue
                val dep = res + need
                if (dep > cap + 1e-6) { if (eAt[j] - eAt[i] > (cap - res) * b) break else continue }
                if (dep <= arrI) continue
                val t = ci + fixed + Energy.chargeMinutes(car, c.use.kw, c.use.dc, arrI, dep)
                if (t < cost[j][1]) { cost[j][1] = t; prev[j][1] = i * 2 + s }
            }
        }
        if (endPrev < 0) return null
        val out = ArrayList<Int>()
        var p = endPrev
        while (p >= 0) { out.add(p / 2); p = prev[p / 2][p % 2] }
        return out.reversed()
    }

    /** Valori veri delle soste scelte, in ordine: si parte con [soc0] e a ogni sosta si ricarica quanto serve per la successiva (+3%). */
    private fun simulate(profile: Profile, car: EvCar, soc0: Double, res: Double, cap: Double, stops: List<Cand>, kind: PlanKind, infl: Double, over: Boolean): Plan {
        val b = car.kwh
        val out = ArrayList<PlanStop>()
        var soc = soc0
        var lastD = 0.0
        var lastDet = 0.0
        var mins = 0.0
        for ((k, c) in stops.withIndex()) {
            val arr = soc - ((profile.at(c.d) - profile.at(lastD)) + lastDet + detourKwh(car, c)) / b
            val nextE = if (k < stops.lastIndex) (profile.at(stops[k + 1].d) - profile.at(c.d)) * infl + detourKwh(car, c) + detourKwh(car, stops[k + 1])
            else (profile.total - profile.at(c.d)) * infl + detourKwh(car, c)
            val dep = max(arr, min(cap, res + nextE / b + 0.03)).coerceAtMost(1.0)
            val m = Energy.chargeMinutes(car, c.use.kw, c.use.dc, arr, dep)
            out.add(PlanStop(c.ch, c.d, c.use, arr, dep, m))
            mins += m
            soc = dep; lastD = c.d; lastDet = detourKwh(car, c)
        }
        val end = soc - ((profile.total - profile.at(lastD)) + lastDet) / b
        return Plan(kind, out, end, mins, true, over)
    }

    /**
     * Valuta un viaggio già deciso, tappa per tappa. [legKwh] = consumo di ogni tappa; [charge] = per ogni tappa (tranne
     * l'ultima, la destinazione) la colonnina in cui si ricarica, o null se è una tappa normale.
     */
    fun evaluate(car: EvCar, soc0: Double, reserve: Double, cap: Double, legKwh: List<Double>, charge: List<Use?>): List<LegSoc> {
        val b = car.kwh
        val out = ArrayList<LegSoc>()
        var soc = soc0
        for (i in legKwh.indices) {
            val arr = soc - legKwh[i] / b
            val use = charge.getOrNull(i)
            if (use == null || i == legKwh.lastIndex) { out.add(LegSoc(arr, arr, 0.0, false)); soc = arr; continue }
            // energia fino alla prossima ricarica (o alla destinazione)
            var need = 0.0
            var k = i + 1
            while (k < legKwh.size) { need += legKwh[k]; if (charge.getOrNull(k) != null && k < legKwh.lastIndex) break; k++ }
            val want = reserve + need / b + 0.03
            val dep = max(arr, if (want <= cap) want else min(1.0, want))
            out.add(LegSoc(arr, dep, Energy.chargeMinutes(car, use.kw, use.dc, max(arr, 0.0), dep), true))
            soc = dep
        }
        return out
    }

    /** Consumo (kWh) di ogni tappa di un percorso, dal suo profilo. */
    fun legKwh(r: Route, profile: Profile): List<Double> {
        var prev = 0.0
        return r.legEnds.map { e -> val d = r.cum[e.coerceIn(0, r.cum.lastIndex)]; (profile.at(d) - profile.at(prev)).also { prev = d } }
    }

    /** Prova interna su dati inventati: restituisce un testo con i risultati (per i controlli automatici). */
    fun selfTest(): String {
        val car = EvCar(77.0, 171.0, 175.0, 11.0, setOf(Plug.CCS, Plug.TYPE2), false)
        val n = 800
        val dist = DoubleArray(n + 1) { it * 1000.0 }
        val kwh = DoubleArray(n + 1) { it * 0.19 }           // 800 km a 190 Wh/km = 152 kWh
        val prof = Profile(dist, kwh)
        fun ch(i: Int, km: Int, kw: Double, pts: Int) = Cand(Charger("t$i", LL(45.0, 7.0 + km / 100.0), "C$km", null, mapOf(Plug.CCS to kw), mapOf(Plug.CCS to pts), pts, false, null, "T"),
            km * 1000.0, 300.0, Use(Plug.CCS, min(kw, car.dcKw), kw, true))
        val cands = (1..39).map { i -> ch(i, i * 20, if (i % 3 == 0) 300.0 else if (i % 3 == 1) 50.0 else 150.0, if (i % 2 == 0) 6 else 2) }
        val sb = StringBuilder()
        for (k in PlanKind.entries) {
            val p = plan(prof, car, 0.8, 0.15, 0.8, cands, k)
            val legal = p.ok && p.stops.all { it.arrive >= 0.149 && it.depart <= 1.0 && it.depart >= it.arrive } && p.arrive >= 0.149
            sb.append("${k.name}: ok=${p.ok} legal=$legal stops=${p.stops.size} min=${p.chargeMin.toInt()} arr=${(p.arrive * 100).toInt()} ")
            sb.append(p.stops.joinToString(",") { "${(it.d / 1000).toInt()}km@${it.use.kw.toInt()}:${(it.arrive * 100).toInt()}>${(it.depart * 100).toInt()}" }).append(" ; ")
        }
        val none = plan(prof, car, 0.8, 0.15, 0.8, emptyList(), PlanKind.FAST)
        val short = plan(Profile(doubleArrayOf(0.0, 100000.0), doubleArrayOf(0.0, 19.0)), car, 0.8, 0.15, 0.8, cands, PlanKind.FAST)
        val ev = evaluate(car, 0.8, 0.15, 0.8, listOf(40.0, 40.0, 30.0), listOf(Use(Plug.CCS, 150.0, 150.0, true), null, null))
        sb.append("none.ok=${none.ok} short.stops=${short.stops.size} short.arr=${(short.arrive * 100).toInt()} ")
        sb.append("eval=" + ev.joinToString(",") { "${(it.arrive * 100).toInt()}>${(it.depart * 100).toInt()}" })
        sb.append(" t10-80=" + Energy.chargeMinutes(car, 300.0, true, 0.1, 0.8).toInt() + " wh110=" + Energy.whPerKm(car, 110.0, 0.0, 20.0).toInt() + " enc=" + Chargers.encode5(listOf(LL(38.5, -120.2), LL(40.7, -120.95), LL(43.252, -126.453))))
        return sb.toString()
    }
}
