package com.tachionx.polaris.offline

import com.tachionx.polaris.data.Prefs
import com.tachionx.polaris.data.RouteMode
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.Maneuver
import com.tachionx.polaris.net.Route
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import java.io.File
import kotlin.math.abs

/**
 * Calcolo percorso sul telefono (A*) sulle strade scaricate con le mappe offline:
 * sensi unici, divieti, limiti di velocità, pedaggi, sterrati; istruzioni svolta per svolta e rotonde.
 * Usato automaticamente quando il server non risponde (senza rete), anche per i ricalcoli in navigazione.
 */
object OfflineRouter {
    private var loadedId: String? = null
    private var graph: Graph? = null

    @Synchronized fun forget(pack: String) { if (loadedId == pack) { loadedId = null; graph = null } }

    @Synchronized private fun graphOf(p: OfflineData.Pack): Graph? {
        if (loadedId == p.id) return graph
        graph = null
        val g = runCatching { Graph.load(File(p.dir, "graph.bin.gz")) }.getOrNull() ?: return null
        loadedId = p.id; graph = g
        return g
    }

    /** C'è una mappa offline che copre tutti i punti? */
    fun available(stops: List<LL>): Boolean = OfflineData.readyPacks().any { p -> stops.all { OfflineData.covers(p, it) } }

    private enum class Mode { CAR, BIKE, FOOT }

    private fun modeOf(v: Vehicle) = when (v) {
        Vehicle.CAR, Vehicle.ECAR, Vehicle.MOTO, Vehicle.OFFROAD -> Mode.CAR
        Vehicle.BIKE, Vehicle.MTB, Vehicle.SCOOTER -> Mode.BIKE
        Vehicle.FOOT -> Mode.FOOT
        Vehicle.BOAT -> Mode.CAR
    }

    // velocità tipiche km/h per classe (auto)
    private val CAR_KMH = intArrayOf(120, 95, 75, 65, 55, 45, 32, 15, 18, 65, 55, 45, 40, 35, 18, 0, 0, 0, 0, 0, 0)

    /** Percorre l'arco? Restituisce la velocità (km/h) o 0 se vietato. */
    private fun speedOn(g: Graph, w: Int, forward: Boolean, m: Mode, v: Vehicle): Double {
        val c = g.cls[w].toInt(); val f = g.flags[w].toInt()
        val one = g.one[w].toInt()
        when (m) {
            Mode.CAR -> {
                if (f and Hw.NO_CAR != 0) return 0.0
                if (c >= 15) return 0.0
                if (c == Hw.TRACK && v != Vehicle.OFFROAD) return 6.0 // ammesso ma molto sfavorito
                if (one == 1 && !forward || one == -1 && forward) return 0.0
                val base = CAR_KMH[c].toDouble()
                val lim = g.speed[w].toInt()
                val s = if (lim > 0) minOf(lim * 0.92, base * 1.25) else base
                return if (v == Vehicle.MOTO) s * 1.02 else s
            }
            Mode.BIKE -> {
                if (f and Hw.NO_BIKE != 0) return 0.0
                if (Hw.isMotorwayLike(c)) return 0.0
                if (one == 1 && !forward || one == -1 && forward) return if (c == 17) 16.0 else 0.0
                return when (c) {
                    17 -> 18.0; Hw.STEPS -> 2.0; 16, 18 -> 8.0; 15 -> if (v == Vehicle.MTB) 12.0 else 7.0
                    Hw.TRACK -> if (v == Vehicle.MTB) 14.0 else 9.0; Hw.TRUNK, 10 -> 12.0
                    else -> 17.0
                } * if (f and Hw.UNPAVED != 0 && v != Vehicle.MTB) 0.7 else 1.0
            }
            Mode.FOOT -> {
                if (f and Hw.NO_FOOT != 0) return 0.0
                if (Hw.isMotorwayLike(c)) return 0.0
                return when (c) { Hw.TRUNK, 10 -> 3.0; Hw.STEPS -> 3.0; else -> 4.8 }
            }
        }
    }

    /** Peso dell'arco (secondi equivalenti) secondo preferenze ed evitamenti. */
    private fun weight(g: Graph, e: Int, w: Int, kmh: Double, p: Prefs, m: Mode): Double {
        var t = g.len[e] / (kmh / 3.6)
        val c = g.cls[w].toInt(); val f = g.flags[w].toInt()
        if (m == Mode.CAR) {
            if (p.avoidHighways && Hw.isMotorwayLike(c)) t *= 5
            if (p.avoidTolls && f and Hw.TOLL != 0) t *= 8
            if (p.avoidUnpaved && f and Hw.UNPAVED != 0 && p.vehicle != Vehicle.OFFROAD) t *= 4
            when (p.routeMode) {
                RouteMode.SHORT -> t = t * 0.5 + g.len[e] / 13.9 * 0.5
                RouteMode.SCENIC -> if (Hw.isMotorwayLike(c)) t *= 2.2 else if (c == Hw.TRUNK) t *= 1.5
                else -> {}
            }
        }
        return t
    }

    private fun nearestNode(g: Graph, ll: LL, m: Mode, v: Vehicle): Int {
        val la = (ll.lat * 1e6).toInt(); val lo = (ll.lon * 1e6).toInt()
        val k = Math.cos(Math.toRadians(ll.lat))
        var best = -1; var bd = Long.MAX_VALUE
        for (i in 0 until g.n) {
            val dy = (g.lat[i] - la).toLong(); val dx = ((g.lon[i] - lo) * k).toLong()
            val d = dx * dx + dy * dy
            if (d >= bd) continue
            var ok = false
            for (e in g.off[i] until g.off[i + 1]) if (speedOn(g, g.way[e], g.fwd(e), m, v) > 0 || speedOn(g, g.way[e], !g.fwd(e), m, v) > 0) { ok = true; break }
            if (ok) { bd = d; best = i }
        }
        // entro ~3 km
        return if (best >= 0 && Geo.dist(ll, g.ll(best)) < 3000) best else -1
    }

    private fun Graph.fwd(e: Int) = forward[e]

    /** Nome della strada più vicina (per "Dove sono" senza rete). */
    fun nearestRoad(p: OfflineData.Pack, ll: LL): String? {
        val g = graphOf(p) ?: return null
        // nodo più vicino che appartiene a una strada con nome (entro ~300 m)
        val la = (ll.lat * 1e6).toInt(); val lo = (ll.lon * 1e6).toInt()
        val k = Math.cos(Math.toRadians(ll.lat))
        var best = -1; var bd = Long.MAX_VALUE; var bestName = -1
        for (i in 0 until g.n) {
            val dy = (g.lat[i] - la).toLong(); val dx = ((g.lon[i] - lo) * k).toLong()
            val d = dx * dx + dy * dy
            if (d >= bd) continue
            for (e in g.off[i] until g.off[i + 1]) { val nm = g.name[g.way[e]]; if (nm >= 0) { bd = d; best = i; bestName = nm; break } }
        }
        return if (best >= 0 && Geo.dist(ll, g.ll(best)) < 300) g.names[bestName] else null
    }

    /** Percorso tra più punti (tappe), o null se nessuna mappa offline li copre o non sono collegati. */
    fun route(stops: List<LL>, p: Prefs, vehicle: Vehicle): Route? {
        if (stops.size < 2) return null
        val pack = OfflineData.readyPacks().firstOrNull { pk -> stops.all { OfflineData.covers(pk, it) } } ?: return null
        val g = graphOf(pack) ?: return null
        val m = modeOf(vehicle)
        val nodes = stops.map { nearestNode(g, it, m, vehicle) }
        if (nodes.any { it < 0 }) return null
        val pts = ArrayList<LL>(); val mans = ArrayList<Maneuver>(); val legEnds = ArrayList<Int>()
        var totalT = 0.0
        var tollM = 0.0; var hw = false; var toll = false
        for (leg in 0 until stops.size - 1) {
            val path = astar(g, nodes[leg], nodes[leg + 1], p, m, vehicle) ?: return null
            val base = pts.size
            // punto reale di partenza (fuori strada) solo all'inizio
            if (leg == 0) pts.add(stops[0])
            val segStart = pts.size
            path.nodes.forEach { pts.add(g.ll(it)) }
            pts.add(stops[leg + 1])
            legEnds.add(pts.lastIndex)
            val legMans = maneuvers(g, path, pts, segStart, leg, leg == stops.size - 2, p, m, vehicle, isFirst = leg == 0, startIdx = base)
            mans.addAll(legMans)
            totalT += path.time
            path.ways.forEachIndexed { k, w ->
                val f = g.flags[w].toInt()
                if (f and Hw.TOLL != 0) { toll = true; tollM += g.len[path.edges[k]] }
                if (Hw.isMotorwayLike(g.cls[w].toInt())) hw = true
            }
        }
        // rimuove punti consecutivi identici (indici delle manovre restano validi perché solo rari e in coda)
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + Geo.dist(pts[i - 1], pts[i])
        return Route(pts, cum, mans, cum.last(), totalT, legEnds, toll, hw, false, tollM, tr("Offline", "Offline"))
    }

    private class Path(val nodes: IntArray, val edges: IntArray, val ways: IntArray, val time: Double)

    private fun astar(g: Graph, s: Int, t: Int, p: Prefs, m: Mode, v: Vehicle): Path? {
        if (s == t) return Path(intArrayOf(s), IntArray(0), IntArray(0), 0.0)
        val n = g.n
        val dist = DoubleArray(n) { Double.MAX_VALUE }
        val prevE = IntArray(n) { -1 }
        val closed = BooleanArray(n)
        val vmax = when (m) { Mode.CAR -> 130.0; Mode.BIKE -> 20.0; Mode.FOOT -> 5.0 } / 3.6
        val tLL = g.ll(t)
        fun h(i: Int) = Geo.dist(g.ll(i), tLL) / vmax
        // heap binario su array (nodo, priorità)
        var hn = IntArray(1024); var hp = DoubleArray(1024); var size = 0
        fun push(i: Int, pr: Double) {
            if (size == hn.size) { hn = hn.copyOf(size * 2); hp = hp.copyOf(size * 2) }
            var k = size++
            while (k > 0) { val par = (k - 1) / 2; if (hp[par] <= pr) break; hn[k] = hn[par]; hp[k] = hp[par]; k = par }
            hn[k] = i; hp[k] = pr
        }
        fun pop(): Int {
            val top = hn[0]; size--
            if (size > 0) {
                val li = hn[size]; val lp = hp[size]; var k = 0
                while (true) {
                    var c = 2 * k + 1; if (c >= size) break
                    if (c + 1 < size && hp[c + 1] < hp[c]) c++
                    if (hp[c] >= lp) break
                    hn[k] = hn[c]; hp[k] = hp[c]; k = c
                }
                hn[k] = li; hp[k] = lp
            }
            return top
        }
        dist[s] = 0.0; push(s, h(s))
        var iter = 0
        while (size > 0) {
            val u = pop()
            if (closed[u]) continue
            if (u == t) break
            closed[u] = true
            if (++iter > 4_000_000) return null
            for (e in g.off[u] until g.off[u + 1]) {
                val w = g.way[e]
                val kmh = speedOn(g, w, g.forward[e], m, v)
                if (kmh <= 0) continue
                val vtx = g.to[e]
                if (closed[vtx]) continue
                var nd = dist[u] + weight(g, e, w, kmh, p, m)
                // piccola penalità di svolta agli incroci per percorsi più lineari
                val pe = prevE[u]
                if (pe >= 0 && g.way[pe] != w && m == Mode.CAR) nd += 4.0
                if (nd < dist[vtx]) { dist[vtx] = nd; prevE[vtx] = e; push(vtx, nd + h(vtx)) }
            }
        }
        if (prevE[t] < 0) return null
        val ns = ArrayList<Int>(); val es = ArrayList<Int>()
        var c = t
        while (c != s) { val e = prevE[c]; es.add(e); ns.add(c); c = from(g, e) }
        ns.add(s); ns.reverse(); es.reverse()
        var time = 0.0
        val ws = IntArray(es.size) { k -> g.way[es[k]] }
        for (k in es.indices) time += g.len[es[k]] / (speedOn(g, ws[k], g.forward[es[k]], m, v).coerceAtLeast(1.0) / 3.6)
        return Path(ns.toIntArray(), es.toIntArray(), ws, time)
    }

    /** Nodo di partenza dell'arco (gli archi sono memorizzati nel blocco del nodo di origine). */
    private fun from(g: Graph, e: Int): Int {
        var lo = 0; var hi = g.n - 1
        while (lo < hi) { val mid = (lo + hi + 1) / 2; if (g.off[mid] <= e) lo = mid else hi = mid - 1 }
        return lo
    }

    // ------------------------------------------------------------------ istruzioni

    private fun wayName(g: Graph, w: Int) = g.name[w].let { if (it >= 0) g.names[it] else "" }

    /** Direzioni distinte (vie) che toccano il nodo: > 2 = incrocio vero. */
    private fun branches(g: Graph, i: Int): Int {
        val s = HashSet<Int>()
        for (e in g.off[i] until g.off[i + 1]) s.add(g.to[e])
        return s.size
    }

    private fun bearingAround(pts: List<LL>, i: Int, back: Boolean): Double {
        var j = i; var d = 0.0
        while (d < 25) {
            val nj = if (back) j - 1 else j + 1
            if (nj < 0 || nj >= pts.size) break
            d += Geo.dist(pts[j], pts[nj]); j = nj
        }
        return if (back) Geo.bearing(pts[j], pts[i]) else Geo.bearing(pts[i], pts[j])
    }

    private fun maneuvers(
        g: Graph, path: Path, pts: List<LL>, off: Int, leg: Int, last: Boolean, p: Prefs, m: Mode, v: Vehicle,
        isFirst: Boolean, startIdx: Int,
    ): List<Maneuver> {
        val out = ArrayList<Maneuver>()
        val cum = DoubleArray(pts.size); for (i in 1 until pts.size) cum[i] = cum[i - 1] + Geo.dist(pts[i - 1], pts[i])
        fun add(type: Int, idx: Int, text: String, street: String, exit: Int = 0) {
            if (out.isNotEmpty() && cum[idx] - cum[out.last().begin] < 8 && type != 4) return
            out.add(Maneuver(type, text, text, "$text.", street, 0.0, 0.0, idx, idx, false, exit, leg))
        }
        val first = path.ways.firstOrNull()
        if (isFirst) {
            val b = if (pts.size > startIdx + 1) bearingAround(pts, startIdx, false) else 0.0
            val street = first?.let { wayName(g, it) } ?: ""
            add(1, startIdx, tr("Parti verso ", "Head ") + Geo.cardinalName(b) + if (street.isNotBlank()) tr(" su ", " on ") + street else "", street)
        }
        var k = 1
        while (k < path.nodes.size - 1) {
            val node = path.nodes[k]
            val wIn = path.ways[k - 1]; val wOut = path.ways[k]
            val idx = off + k
            val nameOut = wayName(g, wOut); val nameIn = wayName(g, wIn)
            val inRound = g.flags[wIn].toInt() and Hw.ROUNDABOUT != 0
            val outRound = g.flags[wOut].toInt() and Hw.ROUNDABOUT != 0
            if (!inRound && outRound) {
                // rotonda: conta le uscite fino a quella da prendere
                var j = k; var exits = 0
                while (j < path.nodes.size - 1 && g.flags[path.ways[j]].toInt() and Hw.ROUNDABOUT != 0) {
                    j++
                    val nj = path.nodes[j]
                    if (branches(g, nj) > 2) exits++
                }
                val exitName = if (j < path.ways.size) wayName(g, path.ways[j]) else ""
                val ord = tr("${exits.coerceAtLeast(1)}ª", ordinalEn(exits.coerceAtLeast(1)))
                add(26, idx, tr("Alla rotonda prendi la $ord uscita", "At the roundabout take the $ord exit") +
                    if (exitName.isNotBlank()) tr(" su ", " onto ") + exitName else "", exitName, exits.coerceAtLeast(1))
                k = j + 1
                continue
            }
            if (inRound) { k++; continue }
            val deg = branches(g, node)
            val delta = ((bearingAround(pts, idx, false) - bearingAround(pts, idx, true) + 540) % 360) - 180
            val ad = abs(delta)
            val right = delta > 0
            val cIn = g.cls[wIn].toInt(); val cOut = g.cls[wOut].toInt()
            val street = nameOut
            val onto = if (street.isNotBlank()) tr(" su ", " onto ") + street else ""
            when {
                deg <= 2 && (nameOut == nameIn || ad < 60) -> {}
                Hw.isLink(cOut) && !Hw.isLink(cIn) && cIn <= 1 ->
                    add(if (right) 20 else 21, idx, tr("Prendi l'uscita", "Take the exit") + if (street.isNotBlank()) tr(" verso ", " towards ") + street else "", street)
                Hw.isLink(cIn) && cOut <= 1 && ad < 50 -> add(if (right) 37 else 38, idx, tr("Immettiti", "Merge") + onto, street)
                ad >= 160 -> add(if (right) 12 else 13, idx, tr("Fai inversione", "Make a U-turn") + onto, street)
                ad >= 120 -> add(if (right) 11 else 14, idx, tr(if (right) "Svolta decisamente a destra" else "Svolta decisamente a sinistra", if (right) "Turn sharp right" else "Turn sharp left") + onto, street)
                ad >= 50 -> add(if (right) 10 else 15, idx, tr(if (right) "Svolta a destra" else "Svolta a sinistra", if (right) "Turn right" else "Turn left") + onto, street)
                ad >= 22 && deg > 2 -> add(if (right) 9 else 16, idx, tr(if (right) "Tieni la destra" else "Tieni la sinistra", if (right) "Keep right" else "Keep left") + onto, street)
                deg > 2 && nameOut != nameIn && nameOut.isNotBlank() -> add(8, idx, tr("Continua su ", "Continue onto ") + nameOut, nameOut)
            }
            k++
        }
        val endIdx = pts.lastIndex
        add(4, endIdx, if (last) tr("Sei arrivato a destinazione", "You have arrived") else tr("Hai raggiunto la tappa", "You have reached the stop"), "")
        // lunghezze e tempi tra una manovra e la successiva
        // il tempo della tappa (dal calcolo) ripartito in proporzione alla lunghezza: ETA coerente in navigazione
        val res = ArrayList<Maneuver>()
        val legLen = (cum[endIdx] - cum[out.first().begin]).coerceAtLeast(1.0)
        for (i in out.indices) {
            val b = out[i].begin
            val e = if (i + 1 < out.size) out[i + 1].begin else endIdx
            val len = cum[e] - cum[b]
            res.add(out[i].copy(end = e, lengthM = len, timeS = path.time * len / legLen))
        }
        return res
    }

    private fun ordinalEn(n: Int) = when (n) { 1 -> "1st"; 2 -> "2nd"; 3 -> "3rd"; else -> "${n}th" }
}
