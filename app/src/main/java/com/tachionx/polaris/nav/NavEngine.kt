package com.tachionx.polaris.nav

import com.tachionx.polaris.data.Prefs
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.Maneuver
import com.tachionx.polaris.net.Route
import com.tachionx.polaris.net.Router
import com.tachionx.polaris.net.Traffic
import com.tachionx.polaris.track.Fix
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

data class Stop(val ll: LL, val name: String, val emoji: String = "📍")

data class NavState(
    val active: Boolean = false,
    val route: Route? = null,
    val alternatives: List<Route> = emptyList(),
    /** Tappe ancora da raggiungere (l'ultima è la destinazione). */
    val stops: List<Stop> = emptyList(),
    val legIndex: Int = 0,
    val progressM: Double = 0.0,
    val segIndex: Int = 0,
    val snapped: LL? = null,
    val snappedBearing: Double? = null,
    val next: Maneuver? = null,
    val nextIndex: Int = -1,
    val after: Maneuver? = null,
    val distToNext: Double = 0.0,
    val remainingM: Double = 0.0,
    val remainingS: Double = 0.0,
    val legRemainingM: Double = 0.0,
    val legRemainingS: Double = 0.0,
    val trafficDelayS: Double? = null,
    val trafficFactor: Double = 1.0,
    val offRoute: Boolean = false,
    val rerouting: Boolean = false,
    val arrived: Boolean = false,
    val message: String? = null,
    val startedAt: Long = 0L,
    /** Senza rete e fuori percorso: punto dove rientrare sul percorso memorizzato. */
    val rejoin: LL? = null,
) {
    val etaMillis get() = System.currentTimeMillis() + (remainingS * trafficFactor * 1000).toLong()
    val legEtaMillis get() = System.currentTimeMillis() + (legRemainingS * trafficFactor * 1000).toLong()
}

/** Guida svolta per svolta: aggancio al percorso, istruzioni vocali, ricalcolo, tappe. */
class NavEngine(
    private val scope: CoroutineScope,
    private val prefs: () -> Prefs,
    private val voice: Voice,
) {
    private val _state = MutableStateFlow(NavState())
    val state: StateFlow<NavState> = _state
    private var offCount = 0
    private val spoken = HashSet<String>()
    private var lastReroute = 0L
    private var trafficJob: Job? = null
    private var lastFix: Fix? = null

    private var offlineSince = 0L
    private var lastRejoinSpoken = 0L

    /** Memorizza il percorso: si riprende anche senza rete se l'app si chiude. */
    private fun persist(route: Route, stops: List<Stop>) {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            RouteStore.saveActive(SavedRoute(route, stops, System.currentTimeMillis(), stops.lastOrNull()?.name ?: ""))
        }
    }

    fun start(route: Route, stops: List<Stop>, alternatives: List<Route> = emptyList()) {
        spoken.clear()
        offCount = 0
        offlineSince = 0L
        persist(route, stops)
        _state.value = NavState(
            active = true, route = route, stops = stops, alternatives = alternatives,
            remainingM = route.lengthM, remainingS = route.timeS, startedAt = System.currentTimeMillis(),
        )
        val first = route.maneuvers.firstOrNull()
        voice.say(first?.pre ?: tr("Partenza", "Starting"), urgent = true)
        startTrafficWatch()
        lastFix?.let { onFix(it) }
    }

    fun stop() {
        trafficJob?.cancel()
        _state.value = NavState()
        spoken.clear()
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { RouteStore.clearActive() }
    }

    private fun startTrafficWatch() {
        trafficJob?.cancel()
        if (prefs().tomtomKey.isBlank()) return
        trafficJob = scope.launch {
            while (isActive && _state.value.active) {
                val s = _state.value
                val pos = lastFix?.ll ?: s.route?.points?.firstOrNull()
                if (pos != null && s.stops.isNotEmpty() && prefs().vehicle in listOf(Vehicle.CAR, Vehicle.ECAR, Vehicle.MOTO)) {
                    runCatching { Traffic.check(listOf(pos) + s.stops.map { it.ll }, prefs()) }.getOrNull()?.let { t ->
                        val base = (t.travelS - t.delayS).coerceAtLeast(1.0)
                        val factor = (t.travelS / base).coerceIn(1.0, 4.0)
                        val prev = _state.value.trafficDelayS ?: 0.0
                        _state.value = _state.value.copy(trafficDelayS = t.delayS, trafficFactor = factor)
                        if (t.delayS - prev > 300) {
                            voice.say(tr(
                                "Traffico sul percorso, ritardo di circa ${(t.delayS / 60).toInt()} minuti. Cerco un'alternativa.",
                                "Traffic ahead, about ${(t.delayS / 60).toInt()} minutes delay. Looking for an alternative."
                            ))
                            reroute(lastFix?.ll ?: pos, force = true)
                        }
                    }
                }
                delay(4 * 60_000L)
            }
        }
    }

    fun onFix(f: Fix) {
        lastFix = f
        val s = _state.value
        val r = s.route ?: return
        if (!s.active || s.rerouting || s.arrived) return
        val pts = r.points
        if (pts.size < 2) return

        // 1) aggancio al percorso in una finestra attorno all'ultimo segmento
        var best = Double.MAX_VALUE
        var bestI = s.segIndex
        var bestT = 0.0
        val from = (s.segIndex - 5).coerceAtLeast(0)
        val to = (s.segIndex + 400).coerceAtMost(pts.size - 2)
        for (i in from..to) {
            val (d, t) = Geo.pointSegment(f.ll, pts[i], pts[i + 1])
            if (d < best - 0.5) { best = d; bestI = i; bestT = t }
        }
        // fuori dalla finestra: cerca su tutto il percorso (rientro più avanti o più indietro, anche senza rete)
        if (best > 25 + f.accuracy) {
            var gb = Double.MAX_VALUE; var gi = bestI; var gt = 0.0
            for (i in 0 until pts.size - 1) {
                val (d, t) = Geo.pointSegment(f.ll, pts[i], pts[i + 1])
                if (d < gb) { gb = d; gi = i; gt = t }
            }
            if (gb < best - 5) { best = gb; bestI = gi; bestT = gt }
        }
        val progress = r.cum[bestI] + (r.cum[bestI + 1] - r.cum[bestI]) * bestT
        val snapped = Geo.interpolate(pts[bestI], pts[bestI + 1], bestT)
        val segB = Geo.bearing(pts[bestI], pts[bestI + 1])

        // 2) fuori percorso?
        val v = prefs().vehicle
        val tol = when (v) {
            Vehicle.FOOT, Vehicle.MTB, Vehicle.BIKE, Vehicle.SCOOTER -> 30.0
            Vehicle.BOAT -> 150.0
            else -> 45.0
        } + f.accuracy.coerceAtMost(40f)
        if (best > tol) offCount++ else offCount = 0
        if (offCount >= 3) {
            val now = System.currentTimeMillis()
            if (offlineSince > 0) {
                // senza rete: guida verso il punto più vicino del percorso memorizzato
                val target = Geo.interpolate(pts[bestI], pts[bestI + 1], bestT)
                val d = Geo.dist(f.ll, target)
                val dir = Geo.cardinalName(Geo.bearing(f.ll, target))
                _state.value = s.copy(offRoute = true, rejoin = target,
                    message = tr("Senza rete · rientra sul percorso: ", "Offline · rejoin the route: ") + Geo.formatDist(d) + " " + tr("verso ", "to the ") + dir)
                if (now - lastRejoinSpoken > 90_000) {
                    lastRejoinSpoken = now
                    voice.say(tr("Senza rete. Rientra sul percorso, a ${Geo.spokenDist(d)} verso $dir", "No network. Rejoin the route, ${spokenEn(d)} to the $dir"), urgent = true)
                }
                // riprova la rete ogni 30 s
                if (now - lastReroute > 30_000) reroute(f.ll, force = true)
                return
            }
            if (now - lastReroute > 8000) {
                _state.value = s.copy(offRoute = true)
                reroute(f.ll)
                return
            }
        }

        // 3) prossima manovra
        val mans = r.maneuvers
        var ni = -1
        for (k in mans.indices) {
            if (r.cum[mans[k].begin.coerceIn(0, pts.lastIndex)] > progress + 2) { ni = k; break }
        }
        val next = if (ni >= 0) mans[ni] else mans.lastOrNull()
        val distNext = if (next != null) (r.cum[next.begin.coerceIn(0, pts.lastIndex)] - progress).coerceAtLeast(0.0) else 0.0
        val after = if (ni >= 0 && ni + 1 < mans.size) mans[ni + 1] else null

        // 4) tempo rimanente (proporzionale alle manovre)
        var remS = 0.0
        val curK = (if (ni > 0) ni - 1 else 0)
        for (k in mans.indices) {
            val m = mans[k]
            val b = r.cum[m.begin.coerceIn(0, pts.lastIndex)]
            val e = r.cum[m.end.coerceIn(0, pts.lastIndex)]
            if (k < curK) continue
            if (k == curK && e > b) {
                val frac = ((progress - b) / (e - b)).coerceIn(0.0, 1.0)
                remS += m.timeS * (1 - frac)
            } else if (k > curK) remS += m.timeS
        }
        val remM = (r.cum.last() - progress).coerceAtLeast(0.0)
        val legEndIdx = r.legEnds.getOrElse(s.legIndex) { pts.lastIndex }
        val legRemM = (r.cum[legEndIdx] - progress).coerceAtLeast(0.0)
        val legRemS = if (remM > 0) remS * (legRemM / remM) else 0.0

        var ns = s.copy(
            progressM = progress, segIndex = bestI, snapped = snapped, snappedBearing = segB,
            next = next, nextIndex = ni, after = after, distToNext = distNext,
            remainingM = remM, remainingS = remS, legRemainingM = legRemM, legRemainingS = legRemS,
            offRoute = false, rejoin = null,
            message = if (s.rejoin != null) null else s.message,
        )

        // 5) arrivo a tappa / destinazione
        if (legRemM < 30 || (s.legIndex < s.stops.size && Geo.dist(f.ll, s.stops[s.legIndex].ll) < 25)) {
            val isLast = s.legIndex >= s.stops.lastIndex
            if (isLast) {
                voice.say(tr("Sei arrivato a destinazione.", "You have arrived at your destination."), urgent = true)
                ns = ns.copy(arrived = true, message = tr("Arrivato", "Arrived"))
                trafficJob?.cancel()
                scope.launch(kotlinx.coroutines.Dispatchers.IO) { RouteStore.clearActive() }
            } else {
                val name = s.stops[s.legIndex].name
                voice.say(tr("Tappa raggiunta: $name. Proseguo verso la prossima.", "Stop reached: $name. Continuing to the next one."), urgent = true)
                ns = ns.copy(legIndex = s.legIndex + 1, message = tr("Tappa raggiunta", "Stop reached"))
            }
        }
        _state.value = ns

        // 6) istruzioni vocali a distanze adattate alla velocità
        if (next != null && ni >= 0) announce(ni, next, distNext, f.speed.toDouble(), after, (System.currentTimeMillis() - f.time) / 1000.0 + 0.3)
    }

    /**
     * Annunci tarati sul tempo, non su distanze fisse: l'avviso finale parte in modo che la frase
     * sia FINITA circa 2 secondi prima della svolta, tenendo conto di velocità, durata della frase,
     * avvio della sintesi, ritardo del GPS e intervallo tra due posizioni (non arriva mai tardi).
     * Ordine: lontano (solo veloci) → medio "Tra 300 metri…" → "Ora svolta…".
     */
    private fun announce(idx: Int, m: Maneuver, dist: Double, speed: Double, after: Maneuver?, fixAgeS: Double) {
        val v = speed.coerceAtLeast(1.4) // a piedi o quasi fermi: come camminando
        // distanza già percorsa dall'ultima posizione GPS
        val d = (dist - v * fixAgeS.coerceIn(0.0, 3.0)).coerceAtLeast(0.0)
        fun once(level: String, text: String, priority: Int = 0) {
            val k = "$idx:$level"
            if (k !in spoken) { spoken.add(k); voice.say(text, priority = priority) }
        }
        // Arrivo: l'annuncio finale ("Tappa raggiunta" / "Sei arrivato") lo dà il controllo di arrivo, una volta sola e al punto giusto;
        // prima si avvisa con la frase adatta: tappa intermedia oppure destinazione.
        val arrival = m.type in 4..6
        val st = _state.value
        val stopName = st.stops.getOrNull(st.legIndex)?.name?.takeIf { arrival && st.legIndex < st.stops.lastIndex }
        val alert = if (stopName != null) tr("raggiungerai la tappa $stopName", "you will reach the stop $stopName") else m.alert
        // il server a volte unisce già la manovra successiva ("… . poi Entra …"): si ripulisce e non si ripete
        var nearText = m.pre.ifBlank { m.alert }
            .replace(Regex("\\.\\s+(poi|then)\\s+(\\p{L})", RegexOption.IGNORE_CASE)) { r -> ", " + r.groupValues[1].lowercase() + " " + r.groupValues[2].lowercase() }
        val chained = Regex("[,.]\\s+(poi|then)\\s", RegexOption.IGNORE_CASE).containsMatchIn(nearText)
        if (!chained && after != null && after.lengthM < 150 && m.lengthM < 150 && after.type !in listOf(4, 5, 6)) {
            nearText = nearText.trimEnd('.') + tr(", poi ", ", then ") + after.alert.replaceFirstChar { it.lowercase() }
        }
        // secondi che servono: avvio sintesi 0,5 + frase + prossima posizione 1,0 + margine per agire 2,0
        val leadS = 0.5 + voice.estimateSeconds(nearText) + 1.0 + 2.0
        val near = (v * leadS + 8).coerceIn(18.0, 320.0)
        val mid = (v * 16 + near).coerceIn(near + 60, 1000.0)
        val far = (v * 40).coerceIn(800.0, 2500.0)
        when {
            d <= near -> if (!arrival) once("near", nearText, priority = 2)
            d <= mid && d > near * 1.25 -> once("mid", tr("Tra ${Geo.spokenDist(d)}, ", "In ${spokenEn(d)}, ") + alert.replaceFirstChar { it.lowercase() })
            v > 15 && d <= far && d > mid * 1.4 && m.lengthM > 0 -> once("far", tr("Tra ${Geo.spokenDist(d)}, ", "In ${spokenEn(d)}, ") + alert.replaceFirstChar { it.lowercase() })
        }
    }

    private fun spokenEn(m: Double): String = if (m < 1000) "${((m / 50).toInt() * 50).coerceAtLeast(50)} meters"
    else String.format(java.util.Locale.UK, "%.1f kilometers", m / 1000)

    fun reroute(from: LL, force: Boolean = false) {
        val s = _state.value
        if (!s.active || (s.rerouting && !force)) return
        lastReroute = System.currentTimeMillis()
        val remaining = s.stops.drop(s.legIndex)
        if (remaining.isEmpty()) return
        _state.value = s.copy(rerouting = true, message = tr("Ricalcolo…", "Rerouting…"))
        if (!force && prefs().vehicle != Vehicle.BOAT) voice.say(tr("Ricalcolo il percorso", "Recalculating"), urgent = true)
        scope.launch {
            val res = runCatching { Router.route(listOf(from) + remaining.map { it.ll }, prefs(), alternates = false) }
            val cur = _state.value
            if (!cur.active) return@launch
            res.onSuccess { routes ->
                spoken.clear()
                offCount = 0
                offlineSince = 0L
                persist(routes.first(), remaining)
                _state.value = cur.copy(
                    route = routes.first(), stops = remaining, legIndex = 0, segIndex = 0, progressM = 0.0,
                    rerouting = false, offRoute = false, message = null, alternatives = emptyList(),
                )
                lastFix?.let { onFix(it) }
            }.onFailure {
                if (offlineSince == 0L) offlineSince = System.currentTimeMillis()
                _state.value = cur.copy(rerouting = false, message = tr("Nessuna rete: proseguo con il percorso memorizzato", "No network: following the stored route"))
            }
        }
    }

    /** Aggiunge una tappa nel punto più comodo del percorso rimanente. */
    fun addStop(stop: Stop, asNext: Boolean = false) {
        val s = _state.value
        val pos = lastFix?.ll ?: s.snapped ?: return
        val remaining = s.stops.drop(s.legIndex).toMutableList()
        if (asNext || remaining.size <= 1) remaining.add(0, stop) else {
            var bestI = 0
            var bestCost = Double.MAX_VALUE
            val chain = listOf(Stop(pos, "")) + remaining
            for (i in 1 until chain.size) {
                val c = Geo.dist(chain[i - 1].ll, stop.ll) + Geo.dist(stop.ll, chain[i].ll) - Geo.dist(chain[i - 1].ll, chain[i].ll)
                if (c < bestCost) { bestCost = c; bestI = i - 1 }
            }
            remaining.add(bestI, stop)
        }
        _state.value = s.copy(stops = s.stops.take(s.legIndex) + remaining)
        voice.say(tr("Tappa aggiunta: ${stop.name}", "Stop added: ${stop.name}"))
        reroute(pos, force = true)
    }

    /** Sostituisce le tappe ancora da raggiungere (soste di ricarica ricalcolate) e ricalcola il percorso. */
    fun setRemainingStops(stops: List<Stop>) {
        val s = _state.value
        if (!s.active || stops.isEmpty()) return
        _state.value = s.copy(stops = s.stops.take(s.legIndex) + stops)
        (lastFix?.ll ?: s.snapped)?.let { reroute(it, force = true) }
    }

    fun removeStop(index: Int) {
        val s = _state.value
        val abs = s.legIndex + index
        if (abs !in s.stops.indices || s.stops.size - s.legIndex <= 1) return
        _state.value = s.copy(stops = s.stops.filterIndexed { i, _ -> i != abs })
        (lastFix?.ll ?: s.snapped)?.let { reroute(it, force = true) }
    }

    fun skipNextStop() {
        val s = _state.value
        if (s.stops.size - s.legIndex <= 1) return
        voice.say(tr("Salto la tappa ${s.stops[s.legIndex].name}", "Skipping ${s.stops[s.legIndex].name}"))
        _state.value = s.copy(stops = s.stops.filterIndexed { i, _ -> i != s.legIndex })
        (lastFix?.ll ?: s.snapped)?.let { reroute(it, force = true) }
    }

    fun clearMessage() { _state.value = _state.value.copy(message = null) }
}
