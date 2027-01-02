package com.tachionx.polaris.ui

import androidx.lifecycle.viewModelScope
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.Prefs
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.ev.Charger
import com.tachionx.polaris.ev.Chargers
import com.tachionx.polaris.ev.Energy
import com.tachionx.polaris.ev.EvCar
import com.tachionx.polaris.ev.EvWeather
import com.tachionx.polaris.ev.Live
import com.tachionx.polaris.ev.Plan
import com.tachionx.polaris.ev.PlanKind
import com.tachionx.polaris.ev.Planner
import com.tachionx.polaris.ev.Plug
import com.tachionx.polaris.ev.Profile
import com.tachionx.polaris.ev.Use
import com.tachionx.polaris.nav.NavState
import com.tachionx.polaris.nav.Stop
import com.tachionx.polaris.net.Place
import com.tachionx.polaris.net.Route
import com.tachionx.polaris.net.Router
import com.tachionx.polaris.net.Weather
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import kotlin.math.roundToInt

/** Sosta di ricarica mostrata nell'anteprima: cariche in %, minuti, potenza. */
data class EvStop(val name: String, val ll: LL, val kw: Double, val plug: String, val arrive: Int, val depart: Int, val minutes: Int, val auto: Boolean, val known: Boolean,
                  /** Posti liberi in questo momento, quando una fonte li dà. */
                  val live: String? = null)

/** Riquadro dell'auto elettrica nell'anteprima del percorso. */
data class EvCard(
    /** Lavoro in corso (testo) oppure null. */
    val busy: String? = null,
    val soc: Int,
    /** Carica prevista a destinazione (%). */
    val arrive: Int? = null,
    val stops: List<EvStop> = emptyList(),
    val chargeMin: Int = 0,
    /** Viaggi proposti (solo quelli diversi tra loro) e quello in uso. */
    val options: List<Plan> = emptyList(),
    val chosen: PlanKind? = null,
    /** Le soste sono state cambiate a mano: Polaris non le ricalcola finché non lo chiedi. */
    val manual: Boolean = false,
    /** In qualche punto si scende sotto la carica minima. */
    val low: Boolean = false,
    val note: String? = null,
    val kwh: Double = 0.0,
    val driveS: Double = 0.0,
)

/** Stato in viaggio: carica ora, all'arrivo alla prossima tappa e a destinazione (in %). */
data class EvNav(val soc: Int, val next: Int?, val nextCharge: Boolean, val nextName: String?, val dest: Int?, val low: Boolean, val live: Live? = null, val busy: Boolean = false,
                 /** Minuti di ricarica ancora previsti fino a destinazione. */
                 val chargeMin: Int = 0)

/** Auto elettrica: viaggio con le soste di ricarica, carica stimata in viaggio, colonnine. */
class Ev(private val vm: MainVm) {
    val card = MutableStateFlow<EvCard?>(null)
    val nav = MutableStateFlow<EvNav?>(null)
    /** Finestra "carica attuale". */
    val dialog = MutableStateFlow(false)
    /** Filtro dell'elenco colonnine: all, ok (compatibili), fast (≥ 50 kW), ultra (≥ 150 kW). */
    val filter = MutableStateFlow("all")

    private val prefs: Prefs get() = vm.settings.value
    val on: Boolean get() = prefs.vehicle == Vehicle.ECAR

    private var manual = false
    private val auto = HashSet<String>()
    private val rejected = HashSet<String>()
    /** Carica prevista alla ripartenza da ogni sosta di ricarica (chiave = coordinate). */
    private val plannedDep = HashMap<String, Double>()
    private val plannedMin = HashMap<String, Double>()

    private class Base(val key: String, val routes: List<Route>, val profile: Profile, val chargers: List<Charger>?)
    private var cache: Base? = null
    private var shownRoute: Route? = null
    private var shownProfile: Profile? = null

    private fun key(ll: LL) = String.format(Locale.US, "%.5f,%.5f", ll.lat, ll.lon)
    fun isAuto(s: Stop) = s.emoji == CHARGE && key(s.ll) in auto
    /** Toglie le soste messe da Polaris (quando si cambia mezzo). */
    fun strip(dests: List<Stop>): List<Stop> = if (dests.none { isAuto(it) }) dests else dests.filterNot { isAuto(it) }

    fun reset() { gen++; retries = 0; manual = false; auto.clear(); rejected.clear(); plannedDep.clear(); card.value = null; cache = null; shownRoute = null; shownProfile = null }

    /** Numero dell'ultimo calcolo richiesto: quelli precedenti, ancora in corso, si fermano senza toccare nulla. */
    private var gen = 0
    private fun alive(my: Int) { if (my != gen) throw kotlinx.coroutines.CancellationException("calcolo superato") }
    /** Ferma un eventuale calcolo in corso e toglie il riquadro (si è passati a un altro mezzo). */
    fun cancel() { gen++; card.value = null }

    /** L'utente ha tolto o spostato una tappa: se c'erano soste di Polaris, da ora le gestisce lui. */
    fun userEdited(dests: List<Stop>) { if (on && dests.any { isAuto(it) }) manual = true }

    fun choose(kind: PlanKind) { vm.settings.update { it.copy(evPlan = kind.name) }; manual = false; vm.planRoute() }
    fun recompute() { manual = false; rejected.clear(); retries = 0; vm.planRoute() }

    /** Imposta la carica attuale (in %): in anteprima ricalcola il viaggio, in navigazione aggiorna le previsioni. */
    fun setSoc(pct: Int) {
        val v = pct.coerceIn(1, 100)
        vm.settings.update { it.copy(evSoc = v) }
        if (Core.nav.state.value.active) { baseSoc = v / 100.0; baseAt = navProfile?.at(lastProgress) ?: 0.0; warned = false; lastCalc = 0; onNav(Core.nav.state.value) }
        else if (vm.mode.value == Mode.PREVIEW && vm.destinations.value.isNotEmpty()) vm.planRoute()
    }

    // ------------------------------ consumi ------------------------------

    private suspend fun weatherFor(r: Route): EvWeather? {
        val a = Core.weather.value ?: withTimeoutOrNull(5000) { runCatching { Weather.now(r.points.first()) }.getOrNull() }
        val b = if (r.lengthM > 80_000) withTimeoutOrNull(5000) { runCatching { Weather.now(r.points.last()) }.getOrNull() } else null
        val first = a ?: b ?: return null
        val t = listOfNotNull(a?.tempC, b?.tempC).average()
        return EvWeather(t, first.windKmh, first.windDir)
    }

    /** Profilo dei consumi del percorso, con quote del terreno e meteo quando la rete li dà (altrimenti in piano, 8 °C). */
    private suspend fun profileOf(r: Route, car: EvCar): Profile {
        val (d, pts) = Energy.sample(r)
        if (pts.size < 2) return Profile(doubleArrayOf(0.0), doubleArrayOf(0.0))
        val ele = withTimeoutOrNull(12_000) { runCatching { Weather.elevations(pts) }.getOrNull() }
        val w = weatherFor(r)
        return withContext(Dispatchers.Default) { Energy.profile(r, car, d, pts, ele, w) }
    }

    private fun quickProfile(r: Route, car: EvCar): Profile {
        val (d, pts) = Energy.sample(r)
        val w = Core.weather.value?.let { EvWeather(it.tempC, it.windKmh, it.windDir) }
        return Energy.profile(r, car, d, pts, null, w)
    }

    private fun defaultUse(car: EvCar): Use =
        if (car.hasDc) Use(car.plugs.first { it.dc }, minOf(50.0, car.dcKw), 50.0, false) else Use(Plug.TYPE2, minOf(11.0, car.acKw.coerceAtLeast(2.0)), 11.0, false)

    private fun useAt(s: Stop, car: EvCar): Use? = if (s.emoji != CHARGE) null else (Chargers.near(s.ll)?.usable(car) ?: defaultUse(car))

    // ------------------------------ viaggio con le soste ------------------------------

    /**
     * Calcola il percorso per l'auto elettrica. Se la carica non basta, cerca le colonnine lungo il percorso,
     * propone fino a tre viaggi e applica quello scelto inserendo le soste tra le tappe.
     * Restituisce i percorsi da mostrare e le tappe (con le soste di ricarica).
     */
    suspend fun route(start: LL, dests: List<Stop>): Pair<List<Route>, List<Stop>> {
        val my = ++gen
        val p = prefs
        val car = EvCar.of(p)
        val soc0 = p.evSoc / 100.0
        val res = p.evMinPct / 100.0
        val cap = p.evMaxPct.coerceAtLeast(p.evMinPct + 20) / 100.0
        // una colonnina scelta dall'utente come tappa: le soste le decide lui
        if (dests.any { it.emoji == CHARGE && !isAuto(it) }) manual = true
        val base = if (manual) dests else dests.filterNot { isAuto(it) }
        card.value = EvCard(busy = tr("Calcolo i consumi…", "Estimating consumption…"), soc = p.evSoc)
        val bkey = listOf(String.format(Locale.US, "%.4f,%.4f", start.lat, start.lon), base.joinToString(";") { key(it.ll) }, p.routeMode, p.avoidHighways, p.avoidTolls,
            p.avoidFerries, p.avoidUnpaved, p.evKwh, p.evWhKm, p.evPlugs, p.evDcKw, p.evAcKw, p.evTesla, p.ocmKey, manual).joinToString("|")
        val b = cache?.takeIf { it.key == bkey } ?: run {
            val rs = Router.route(listOf(start) + base.map { it.ll }, p)
            val prof = profileOf(rs.first(), car)
            alive(my)
            Base(bkey, rs, prof, null).also { cache = it }
        }
        alive(my)
        val r0 = b.routes.first()
        val ev0 = evaluate(r0, b.profile, base, car, soc0, res, cap)
        val fine = ev0.all { it.arrive >= res - 0.005 }
        if (manual || fine) {
            if (!manual) auto.clear()
            publish(r0, b.profile, base, car, emptyList(), null)
            return b.routes to base
        }
        card.value = EvCard(busy = tr("Cerco le colonnine lungo il percorso…", "Looking for chargers along the route…"), soc = p.evSoc)
        val chargers = b.chargers ?: runCatching { Chargers.along(r0.points, car, p.ocmKey) }.onFailure { android.util.Log.i("POLAPP", "ev chargers error $it") }.getOrNull()
        alive(my)
        if (chargers == null) {
            auto.clear()
            val again = retries < 4
            publish(r0, b.profile, base, car, emptyList(), null,
                note = if (again) tr("La carica non basta e l'elenco delle colonnine non risponde in questo momento: riprovo da solo tra poco.",
                    "The charge isn't enough and the charger list isn't responding right now: retrying automatically shortly.")
                else tr("La carica non basta e l'elenco delle colonnine non risponde: tocca \"Ricalcola soste\" più tardi.",
                    "The charge isn't enough and the charger list isn't responding: tap \"Recompute stops\" later."))
            if (again) {
                retries++
                vm.viewModelScope.launch {
                    kotlinx.coroutines.delay(15_000L * retries)
                    // solo se nel frattempo non è cambiato niente e l'anteprima è ancora aperta
                    if (my == gen && on && vm.mode.value == Mode.PREVIEW && !Core.nav.state.value.active) vm.planRoute()
                }
            }
            return b.routes to base
        }
        retries = 0
        cache = Base(bkey, b.routes, b.profile, chargers)
        val (options, cands) = withContext(Dispatchers.Default) {
            val cs = Planner.candidates(r0, chargers, car, rejected)
            PlanKind.entries.map { Planner.plan(b.profile, car, soc0, res, cap, cs, it) }.filter { it.ok && it.stops.isNotEmpty() }.distinctBy { it.key } to cs
        }
        alive(my)
        android.util.Log.i("POLAPP", "ev plan: chargers=${chargers.size} cands=${cands.size} options=" + options.joinToString { "${it.kind}:${it.stops.size}st/${it.chargeMin.toInt()}min" })
        if (options.isEmpty()) {
            auto.clear()
            publish(r0, b.profile, base, car, emptyList(), null,
                note = if (cands.isEmpty()) tr("Nessuna colonnina adatta alle prese dell'auto lungo questo percorso.", "No charger matching the car's plugs along this route.")
                else tr("Le colonnine adatte sono troppo distanti tra loro per l'autonomia dell'auto.", "Suitable chargers are too far apart for the car's range."))
            return b.routes to base
        }
        val chosen = options.firstOrNull { it.kind == PlanKind.of(p.evPlan) } ?: options.first()
        // soste e tappe dell'utente nell'ordine in cui si incontrano lungo il percorso
        val marks = ArrayList<Pair<Double, Stop>>()
        base.forEachIndexed { i, s -> marks.add(r0.cum[r0.legEnds.getOrElse(i) { r0.points.lastIndex }.coerceIn(0, r0.cum.lastIndex)] + 0.5 to s) }
        if (marks.isNotEmpty()) marks[marks.lastIndex] = Double.MAX_VALUE to base.last()
        chosen.stops.forEach { marks.add(it.d to Stop(it.ch.ll, it.ch.name, CHARGE)) }
        val merged = marks.sortedBy { it.first }.map { it.second }
        val fr = Router.route(listOf(start) + merged.map { it.ll }, p, alternates = false).first()
        val fp = profileOf(fr, car)
        alive(my)
        auto.clear(); chosen.stops.forEach { auto.add(key(it.ch.ll)) }
        publish(fr, fp, merged, car, options, chosen.kind, note = if (chosen.over) tr("In almeno una sosta serve ricaricare oltre il ${p.evMaxPct}%: le colonnine adatte sono distanti.",
            "At least one stop needs charging above ${p.evMaxPct}%: suitable chargers are far apart.") else null)
        return listOf(fr) to merged
    }

    private fun evaluate(r: Route, profile: Profile, stops: List<Stop>, car: EvCar, soc0: Double, res: Double, cap: Double) =
        if (r.legEnds.size == stops.size) Planner.evaluate(car, soc0, res, cap, Planner.legKwh(r, profile), stops.map { useAt(it, car) })
        else Planner.evaluate(car, soc0, res, cap, listOf(profile.total), listOf(null))

    private fun publish(r: Route, profile: Profile, stops: List<Stop>, car: EvCar, options: List<Plan>, chosen: PlanKind?, note: String? = null) {
        val p = prefs
        val res = p.evMinPct / 100.0
        val ev = evaluate(r, profile, stops, car, p.evSoc / 100.0, res, p.evMaxPct.coerceAtLeast(p.evMinPct + 20) / 100.0)
        val list = ArrayList<EvStop>()
        plannedDep.clear()
        if (ev.size == stops.size) stops.forEachIndexed { i, s ->
            val e = ev[i]
            if (!e.charge) return@forEachIndexed
            val use = useAt(s, car) ?: return@forEachIndexed
            plannedDep[key(s.ll)] = e.depart
            list.add(EvStop(s.name, s.ll, use.kw, use.plug.label, pct(e.arrive), pct(e.depart), e.minutes.roundToInt(), isAuto(s), use.known))
        }
        val low = ev.any { it.arrive < res - 0.005 }
        // prima tappa a cui non si arriva proprio (carica finita per strada)
        val short = if (ev.size == stops.size) ev.indexOfFirst { it.arrive <= 0.0 }.takeIf { it >= 0 }?.let { stops[it].name } else null
        shownRoute = r; shownProfile = profile
        card.value = EvCard(soc = p.evSoc, arrive = pct(ev.last().arrive), stops = list, chargeMin = list.sumOf { it.minutes }, options = options, chosen = chosen,
            manual = manual, low = low, kwh = profile.total, driveS = r.timeS,
            note = note ?: if (short != null) tr("La carica finisce prima di arrivare a $short: aggiungi una ricarica prima, oppure tocca \"Ricalcola soste\".",
                "The charge runs out before reaching $short: add a charge before it, or tap \"Recompute stops\".")
            else if (low && manual) tr("Con queste soste la carica scende sotto il ${p.evMinPct}%.", "With these stops the charge drops below ${p.evMinPct}%.") else null)
        // posti liberi adesso alle soste scelte (solo con la chiave TomTom e dove il dato esiste)
        liveJob?.cancel()
        if (p.tomtomKey.isNotBlank() && list.isNotEmpty()) liveJob = vm.viewModelScope.launch {
            for (s in list.take(8)) {
                val c = Chargers.near(s.ll) ?: continue
                val l = Chargers.live(c, p.tomtomKey) ?: continue
                card.value?.let { cur -> card.value = cur.copy(stops = cur.stops.map { if (it.ll == s.ll) it.copy(live = l.text) else it }) }
            }
        }
    }

    private var liveJob: Job? = null

    private fun pct(v: Double) = (v * 100).roundToInt().coerceIn(-99, 100)

    private var selectJob: Job? = null
    /** Tentativi automatici già fatti mentre l'elenco delle colonnine non risponde. */
    private var retries = 0

    /** Scelta di un percorso alternativo nell'anteprima (quando non servono ricariche): aggiorna carica all'arrivo e consumi. */
    fun onSelect(r: Route) {
        if (!on || card.value?.stops?.isNotEmpty() == true) return
        selectJob?.cancel()
        selectJob = vm.viewModelScope.launch {
            val car = EvCar.of(prefs)
            val prof = profileOf(r, car)
            val stops = vm.destinations.value
            publish(r, prof, stops, car, emptyList(), null)
            vm.refreshCost()
        }
    }

    /** kWh stimati per il percorso mostrato (per il costo). */
    fun kwhFor(r: Route): Double = if (r === shownRoute) shownProfile?.total ?: 0.0 else r.lengthM / 1000.0 * prefs.evWhKm / 1000.0

    // ------------------------------ in viaggio ------------------------------

    private var navRoute: Route? = null
    private var navProfile: Profile? = null
    private var baseSoc = 0.8
    private var baseAt = 0.0
    private var lastProgress = 0.0
    private var lastLeg = 0
    private var lastCalc = 0L
    private var warned = false
    private var liveFor: String? = null
    private var live: Live? = null
    private var busy = false

    init {
        vm.viewModelScope.launch { Core.nav.state.collect { runCatching { onNav(it) }.onFailure { e -> android.util.Log.w("POLAPP", "ev nav error $e") } } }
    }

    private fun socNow(): Double? = navProfile?.let { baseSoc - (it.at(lastProgress) - baseAt) / EvCar.of(prefs).kwh }

    private fun onNav(s: NavState) {
        val p = prefs
        val r = s.route
        if (!s.active || r == null || p.vehicle != Vehicle.ECAR) {
            if (nav.value != null) nav.value = null
            navRoute = null; navProfile = null
            return
        }
        val car = EvCar.of(p)
        if (r !== navRoute) {
            // partenza o ricalcolo: la carica stimata resta quella di adesso e si riparte da qui
            val cur = if (navRoute != null) socNow() ?: (p.evSoc / 100.0) else p.evSoc / 100.0
            navRoute = r
            lastLeg = s.legIndex
            lastProgress = s.progressM
            val ready = if (r === shownRoute) shownProfile else null
            navProfile = ready ?: quickProfile(r, car)
            baseSoc = cur; baseAt = navProfile!!.at(lastProgress)
            warned = false; lastCalc = 0
            if (ready == null) vm.viewModelScope.launch {
                val fine = runCatching { profileOf(r, car) }.getOrNull() ?: return@launch
                if (navRoute !== r) return@launch
                val now = socNow() ?: cur
                navProfile = fine; baseSoc = now; baseAt = fine.at(lastProgress); lastCalc = 0
            }
        }
        lastProgress = s.progressM
        val prof = navProfile ?: return
        // tappa raggiunta: se era una ricarica, si riparte con la carica prevista (correggibile toccando la batteria)
        if (s.legIndex > lastLeg) {
            val reached = s.stops.getOrNull(lastLeg)
            lastLeg = s.legIndex
            if (reached != null && reached.emoji == CHARGE) {
                val dep = plannedDep[key(reached.ll)] ?: (p.evMaxPct / 100.0)
                val now = socNow() ?: 0.0
                if (dep > now) {
                    baseSoc = dep; baseAt = prof.at(lastProgress); warned = false; lastCalc = 0
                    plannedMin[key(reached.ll)]?.let { m ->
                        Core.voice.say(tr("Ricarica qui fino al ${pct(dep)} per cento, circa ${m.roundToInt()} minuti.", "Charge here up to ${pct(dep)} percent, about ${m.roundToInt()} minutes."))
                    }
                    Core.toast(tr("Ricarica: carica impostata al ${pct(dep)}%. Tocca la batteria per correggerla.", "Charging: charge set to ${pct(dep)}%. Tap the battery to correct it."))
                }
            }
        }
        val t = System.currentTimeMillis()
        if (t - lastCalc < 1500) return
        lastCalc = t
        val now = (socNow() ?: return).coerceIn(0.0, 1.0)
        val rest = s.stops.drop(s.legIndex)
        if (rest.isEmpty()) return
        // consumo di ogni tappa che resta
        val legs = ArrayList<Double>()
        var from = s.progressM
        for (i in rest.indices) {
            val end = r.cum[r.legEnds.getOrElse(s.legIndex + i) { r.points.lastIndex }.coerceIn(0, r.cum.lastIndex)].coerceAtLeast(from)
            legs.add(prof.at(end) - prof.at(from)); from = end
        }
        val res = p.evMinPct / 100.0
        val ev = Planner.evaluate(car, now, res, p.evMaxPct.coerceAtLeast(p.evMinPct + 20) / 100.0, legs, rest.map { useAt(it, car) })
        ev.forEachIndexed { i, e -> if (e.charge) { plannedDep[key(rest[i].ll)] = e.depart; plannedMin[key(rest[i].ll)] = e.minutes } }
        val low = ev.any { it.arrive < res - 0.05 }
        val nextStop = rest.first()
        val nextCharge = nextStop.emoji == CHARGE && rest.size > 1
        // posti liberi alla prossima colonnina, quando manca poco
        if (nextCharge && s.legRemainingM < 15_000 && p.tomtomKey.isNotBlank() && liveFor != key(nextStop.ll)) {
            liveFor = key(nextStop.ll); live = null
            Chargers.near(nextStop.ll)?.let { c ->
                vm.viewModelScope.launch {
                    val l = Chargers.live(c, p.tomtomKey) ?: return@launch
                    if (liveFor != key(nextStop.ll)) return@launch
                    live = l; lastCalc = 0
                    if (l.free == 0) Core.voice.say(tr("Attenzione: alla colonnina ${nextStop.name} non risultano posti liberi. Tocca la batteria per sceglierne un'altra.",
                        "Warning: no free connectors at ${nextStop.name}. Tap the battery to choose another charger."))
                }
            }
        }
        if (!nextCharge) { live = null }
        nav.value = EvNav(pct(now), pct(ev.first().arrive), nextCharge, nextStop.name.takeIf { rest.size > 1 }, pct(ev.last().arrive), low, if (nextCharge) live else null, busy,
            ev.sumOf { it.minutes }.roundToInt())
        if (low && !warned) {
            warned = true
            Core.voice.say(tr("Attenzione: la carica potrebbe non bastare. Tocca la batteria per trovare una colonnina.",
                "Warning: the charge may not be enough. Tap the battery to find a charger."))
        }
        val shown = pct(now)
        if (shown != p.evSoc && shown in 1..100) vm.settings.update { it.copy(evSoc = shown) }
    }

    /**
     * In viaggio: ricalcola le soste di ricarica da dove sei, con la carica di adesso.
     * Con [skipNext] scarta la prossima colonnina (occupata o guasta) e ne sceglie un'altra.
     */
    fun replan(skipNext: Boolean) {
        val s = Core.nav.state.value
        val pos = s.snapped ?: vm.myLL
        if (!s.active || pos == null || busy) return
        val p = prefs
        val car = EvCar.of(p)
        val rest = s.stops.drop(s.legIndex)
        if (rest.isEmpty()) return
        if (skipNext) rest.firstOrNull { it.emoji == CHARGE }?.let { st -> Chargers.near(st.ll)?.let { rejected.add(it.id) } }
        val base = rest.filterIndexed { i, st -> st.emoji != CHARGE || i == rest.lastIndex }
        val soc = (socNow() ?: (p.evSoc / 100.0)).coerceIn(0.0, 1.0)
        busy = true; nav.value = nav.value?.copy(busy = true)
        vm.viewModelScope.launch {
            try {
                val r0 = Router.route(listOf(pos) + base.map { it.ll }, p, alternates = false).first()
                val prof = profileOf(r0, car)
                val res = p.evMinPct / 100.0
                val cap = p.evMaxPct.coerceAtLeast(p.evMinPct + 20) / 100.0
                if (evaluate(r0, prof, base, car, soc, res, cap).all { it.arrive >= res - 0.005 }) {
                    Core.nav.setRemainingStops(base)
                    android.util.Log.i("POLAPP", "ev replan: nessuna sosta")
                    Core.toast(tr("La carica basta fino all'arrivo: nessuna sosta di ricarica.", "The charge is enough to arrive: no charging stop."))
                    return@launch
                }
                val chargers = Chargers.along(r0.points, car, p.ocmKey)
                val plan = withContext(Dispatchers.Default) {
                    val cs = Planner.candidates(r0, chargers, car, rejected)
                    val all = PlanKind.entries.map { Planner.plan(prof, car, soc, res, cap, cs, it) }.filter { it.ok && it.stops.isNotEmpty() }
                    all.firstOrNull { it.kind == PlanKind.of(p.evPlan) } ?: all.firstOrNull()
                }
                if (plan == null) { Core.toast(tr("Nessuna colonnina adatta raggiungibile lungo il percorso.", "No suitable charger reachable along the route.")); return@launch }
                val marks = ArrayList<Pair<Double, Stop>>()
                base.forEachIndexed { i, st -> marks.add(r0.cum[r0.legEnds.getOrElse(i) { r0.points.lastIndex }.coerceIn(0, r0.cum.lastIndex)] + 0.5 to st) }
                marks[marks.lastIndex] = Double.MAX_VALUE to base.last()
                plan.stops.forEach { marks.add(it.d to Stop(it.ch.ll, it.ch.name, CHARGE)); auto.add(key(it.ch.ll)); plannedDep[key(it.ch.ll)] = it.depart }
                Core.nav.setRemainingStops(marks.sortedBy { it.first }.map { it.second })
                val first = plan.stops.first()
                android.util.Log.i("POLAPP", "ev replan: Prossima ricarica ${first.ch.name} stops=${plan.stops.size}")
                Core.voice.say(tr("Prossima ricarica: ${first.ch.name}, a ${Geo.spokenDist(first.d)}.", "Next charge: ${first.ch.name}, in ${(first.d / 1000).roundToInt()} kilometers."))
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.i("POLAPP", "ev replan error $e")
                Core.toast(tr("Non riesco a cercare le colonnine adesso: riprova tra poco.", "Can't look for chargers right now: try again shortly."))
            } finally { busy = false; lastCalc = 0; nav.value = nav.value?.copy(busy = false) }
        }
    }

    // ------------------------------ colonnine: elenco e mappa ------------------------------

    private var found: List<Charger> = emptyList()

    /** Ricerca colonnine per la categoria "Ricarica": attorno a un punto oppure lungo il percorso in navigazione. */
    suspend fun search(center: LL, radii: List<Int>, navState: NavState?): List<Place> {
        val key = prefs.ocmKey
        found = if (navState != null && navState.route != null) Chargers.along(navState.route.points, null, key, radiusM = 2000, fromIndex = navState.segIndex, maxKm = 120.0)
        else {
            var cs = Chargers.around(center, radii.first(), key)
            for (r in radii.drop(1)) { if (cs.size >= 6) break; cs = Chargers.around(center, r, key) }
            cs
        }
        return found.map { it.place() }
    }

    /** Applica il filtro scelto ai risultati dell'ultima ricerca. */
    fun filtered(places: List<Place>): List<Place> {
        val f = filter.value
        if (f == "all") return places
        val car = EvCar.of(prefs)
        return places.filter { pl ->
            val c = Chargers.byId(pl.tags["ev"]) ?: return@filter false
            // rapide: prese in corrente continua (anche senza potenza dichiarata) o almeno 43 kW; ultra: almeno 150 kW dichiarati o stimati
            // per la mia auto: prese adatte, oppure prese non dichiarate nei dati (potrebbero andare bene: da verificare sul posto)
            when (f) { "ok" -> c.usable(car) != null || c.unknown; "fast" -> c.fast; else -> c.bestKw >= 150 }
        }
    }

    /** Etichetta sulla mappa: potenza e nome. */
    fun mapLabel(pl: Place): String {
        val c = Chargers.byId(pl.tags["ev"])
        val kw = c?.bestKw?.takeIf { it > 0 }?.let { "${it.toInt()} kW" }
        return listOfNotNull(kw, pl.name.takeIf { it.length <= 22 && kw == null || it.length <= 14 }).joinToString(" ").ifBlank { "⚡" }
    }

    // ------------------------------ autonomia sulla mappa ------------------------------

    /** Raggi (m) raggiungibili in linea d'aria: fino alla carica minima e fino a batteria vuota; null = cerchio spento. */
    fun rangeRadii(): Pair<Double, Double>? {
        val p = prefs
        if (p.vehicle != Vehicle.ECAR || !p.evRange) return null
        val car = EvCar.of(p)
        val t = Core.weather.value?.tempC
        val soc = p.evSoc / 100.0
        // le strade non sono rettilinee: in linea d'aria si arriva a circa il 72% dei chilometri di autonomia
        return Energy.rangeKm(car, soc - p.evMinPct / 100.0, t) * 720.0 to Energy.rangeKm(car, soc, t) * 720.0
    }

    fun rangeKm(): Int = Energy.rangeKm(EvCar.of(prefs), prefs.evSoc / 100.0, Core.weather.value?.tempC).roundToInt()

    companion object { const val CHARGE = "⚡" }
}
