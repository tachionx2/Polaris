package com.tachionx.polaris.ui

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.Fuel
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.map.MapController
import com.tachionx.polaris.map.OfflineMaps
import com.tachionx.polaris.nav.Stop
import com.tachionx.polaris.net.FuelPrices
import com.tachionx.polaris.net.FuelStation
import com.tachionx.polaris.net.Geocoder
import com.tachionx.polaris.net.Overpass
import com.tachionx.polaris.net.Place
import com.tachionx.polaris.net.PoiCategory
import com.tachionx.polaris.net.Route
import com.tachionx.polaris.net.Router
import com.tachionx.polaris.net.Weather
import com.tachionx.polaris.track.Track
import com.tachionx.polaris.track.TrackKind
import com.tachionx.polaris.track.TrackPoint
import com.tachionx.polaris.track.TripService
import com.tachionx.polaris.track.Waypoint
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date

enum class Mode { MAP, PREVIEW, NAV, PLAN, HUD }
enum class Sheet { NONE, SEARCH, PLACE, DASH, WEATHER, FUEL, TRACKS, TRACK, OFFLINE, SETTINGS, SOS, LAYERS, POIS, ADD_STOP }
enum class PickTarget { ORIGIN, DEST, STOP }

data class TripCost(val liters: Double, val fuelEur: Double, val tollEur: Double, val pricePerUnit: Double, val priceFromStations: Boolean) {
    val total get() = fuelEur + tollEur
}

class MainVm(app: Application) : AndroidViewModel(app) {
    val settings = Core.settings
    val mode = MutableStateFlow(Mode.MAP)
    val sheet = MutableStateFlow(Sheet.NONE)
    var map: MapController? = null
    val offline = OfflineMaps(app)

    // Ricerca
    val query = MutableStateFlow("")
    val results = MutableStateFlow<List<Place>>(emptyList())
    val searching = MutableStateFlow(false)
    private var searchJob: Job? = null
    val selected = MutableStateFlow<Place?>(null)
    val pois = MutableStateFlow<List<Place>>(emptyList())
    val poiCategory = MutableStateFlow<PoiCategory?>(null)
    val poiLoading = MutableStateFlow(false)

    // Itinerario
    val origin = MutableStateFlow<Stop?>(null) // null = posizione GPS
    val destinations = MutableStateFlow<List<Stop>>(emptyList())
    val routes = MutableStateFlow<List<Route>>(emptyList())
    val routeIndex = MutableStateFlow(0)
    val routing = MutableStateFlow(false)
    val routeError = MutableStateFlow<String?>(null)
    val tripCost = MutableStateFlow<TripCost?>(null)
    val pick = MutableStateFlow<PickTarget?>(null)

    // Mappa
    val followUser = MutableStateFlow(true)
    val headingUp = MutableStateFlow(false)
    val overview = MutableStateFlow(false)
    /** In navigazione: false = direzione di marcia (predefinito), true = Nord in alto. */
    val navNorthUp = MutableStateFlow(false)
    /** Rotazione attuale della mappa (gradi), per l'ago della bussola. */
    val mapBearing = MutableStateFlow(0f)

    // Pianificatore off-road
    val planAnchors = MutableStateFlow<List<LL>>(emptyList())
    val planSegments = MutableStateFlow<List<List<LL>>>(emptyList())
    val planSnap = MutableStateFlow(false)
    val planBusy = MutableStateFlow(false)
    val planProfile = MutableStateFlow<List<Pair<Double, Double>>>(emptyList())
    val planWaypoints = MutableStateFlow<List<Waypoint>>(emptyList())
    val planEditing = MutableStateFlow<Track?>(null)

    // Tracce
    val selectedTrack = MutableStateFlow<Track?>(null)
    val trackProfile = MutableStateFlow<List<Pair<Double, Double>>>(emptyList())
    val shownTrack = MutableStateFlow<Track?>(null)

    // Carburante
    val stations = MutableStateFlow<List<FuelStation>>(emptyList())
    val stationsLoading = MutableStateFlow(false)
    val fuelFallback = MutableStateFlow<List<Place>>(emptyList())

    // Mare
    val marine = MutableStateFlow<com.tachionx.polaris.net.MarineNow?>(null)

    val myLL: LL? get() = Core.location.fix.value?.ll

    /** Posizione salvata del veicolo (mostrata sempre sulla mappa con l'icona P). */
    val parkingSpot = MutableStateFlow<LL?>(null)
    val parkingTime = MutableStateFlow<Long?>(null)
    private var vehicleBeforeParkingWalk: Vehicle? = null

    // Inizializzazione: dopo tutte le proprietà, per evitare valori ancora nulli
    init { loadParking() }

    fun open(s: Sheet) { sheet.value = s }
    fun close() { sheet.value = Sheet.NONE }

    // ------------------------------ RICERCA ------------------------------

    fun onQuery(q: String) {
        query.value = q
        searchJob?.cancel()
        if (q.trim().length < 2) { results.value = emptyList(); return }
        searchJob = viewModelScope.launch {
            delay(350)
            searching.value = true
            val near = myLL ?: map?.center()
            results.value = runCatching { Geocoder.search(q, near) }.getOrElse {
                Core.toast(tr("Ricerca non disponibile: controlla la connessione", "Search unavailable: check connection")); emptyList()
            }
            searching.value = false
        }
    }

    fun showPlace(p: Place) {
        selected.value = p
        map?.setMarker(p.ll)
        followUser.value = false
        map?.moveTo(p.ll, 15.5, durationMs = 900)
        sheet.value = Sheet.PLACE
    }

    fun placeAt(ll: LL) {
        val p = Place(tr("Punto sulla mappa", "Dropped pin"), ll.toString(), ll, "pin")
        showPlace(p)
        viewModelScope.launch {
            val w = runCatching { Geocoder.reverse(ll) }.getOrNull() ?: return@launch
            val name = listOfNotNull(w.road, w.municipality).joinToString(", ").ifBlank { p.name }
            if (selected.value?.ll == ll) selected.value = p.copy(name = name, detail = listOfNotNull(w.postcode, w.province, w.country).joinToString(" · "))
        }
    }

    fun searchCategory(cat: PoiCategory) {
        poiCategory.value = cat
        poiLoading.value = true
        sheet.value = Sheet.POIS
        viewModelScope.launch {
            val nav = Core.nav.state.value
            val res = runCatching {
                if (nav.active && nav.route != null) Overpass.poisAlong(nav.route.points, cat, nav.segIndex)
                else {
                    val c = if (followUser.value) (myLL ?: map?.center()) else map?.center()
                    Overpass.poisAround(c ?: LL(41.9, 12.5), cat)
                }
            }.getOrElse { Core.toast(tr("Servizio POI non raggiungibile", "POI service unavailable")); emptyList() }
            val ref = myLL ?: map?.center()
            pois.value = if (ref != null) res.sortedBy { Geo.dist(ref, it.ll) } else res
            map?.setPois(pois.value)
            poiLoading.value = false
            if (!nav.active && pois.value.isNotEmpty()) map?.fit(pois.value.take(25).map { it.ll } + listOfNotNull(myLL), bottomPx = 600)
        }
    }

    fun clearPois() { pois.value = emptyList(); poiCategory.value = null; map?.setPois(emptyList()) }

    // ------------------------------ ITINERARIO ------------------------------

    fun navigateTo(p: Place) {
        val nav = Core.nav.state.value
        if (nav.active) { Core.nav.addStop(Stop(p.ll, p.title), asNext = true); close(); return }
        destinations.value = listOf(Stop(p.ll, p.title))
        origin.value = null
        planRoute()
    }

    fun addDestination(p: Place) {
        val nav = Core.nav.state.value
        if (nav.active) { Core.nav.addStop(Stop(p.ll, p.title)); close(); return }
        if (destinations.value.size >= 25) { Core.toast(tr("Massimo 25 tappe", "Maximum 25 stops")); return }
        destinations.value = destinations.value + Stop(p.ll, p.title)
        planRoute()
    }

    fun setOrigin(p: Place?) { origin.value = p?.let { Stop(it.ll, it.title) }; if (destinations.value.isNotEmpty()) planRoute() }

    fun removeDestination(i: Int) {
        destinations.value = destinations.value.filterIndexed { k, _ -> k != i }
        if (destinations.value.isEmpty()) cancelPreview() else planRoute()
    }

    fun moveDestination(i: Int, up: Boolean) {
        val l = destinations.value.toMutableList()
        val j = if (up) i - 1 else i + 1
        if (j !in l.indices) return
        val t = l[i]; l[i] = l[j]; l[j] = t
        destinations.value = l
        planRoute()
    }

    fun reverseItinerary() {
        val o = origin.value
        val d = destinations.value
        if (d.isEmpty()) return
        val start = o ?: myLL?.let { Stop(it, tr("La mia posizione", "My location")) } ?: return
        origin.value = d.last()
        destinations.value = d.dropLast(1).reversed() + start
        planRoute()
    }

    fun planRoute() {
        val dests = destinations.value
        if (dests.isEmpty()) return
        val start = origin.value?.ll ?: myLL
        if (start == null) { routeError.value = tr("In attesa del GPS… oppure scegli un punto di partenza", "Waiting for GPS… or choose a start point"); mode.value = Mode.PREVIEW; return }
        mode.value = Mode.PREVIEW
        sheet.value = Sheet.NONE
        routing.value = true
        routeError.value = null
        viewModelScope.launch {
            val res = runCatching { Router.route(listOf(start) + dests.map { it.ll }, settings.value) }
            routing.value = false
            res.onSuccess { rs ->
                routes.value = rs
                routeIndex.value = 0
                showPreview()
                computeCost(rs.first())
            }.onFailure {
                routes.value = emptyList()
                routeError.value = tr("Impossibile calcolare il percorso. ", "Could not compute route. ") + (it.message ?: "")
            }
        }
    }

    fun selectRoute(i: Int) {
        routeIndex.value = i
        showPreview()
        routes.value.getOrNull(i)?.let { computeCost(it) }
    }

    private fun showPreview() {
        val rs = routes.value
        val r = rs.getOrNull(routeIndex.value) ?: return
        map?.setRoute(r)
        map?.setAlternatives(rs.filterIndexed { i, _ -> i != routeIndex.value })
        map?.setStops(destinations.value.map { it.ll } + listOfNotNull(origin.value?.ll))
        map?.setMarker(null)
        followUser.value = false
        map?.fit(r.points, bottomPx = 520)
    }

    private fun computeCost(r: Route) {
        val p = settings.value
        viewModelScope.launch {
            val km = r.lengthM / 1000.0
            val motor = p.vehicle in listOf(Vehicle.CAR, Vehicle.MOTO, Vehicle.OFFROAD, Vehicle.BOAT)
            if (!motor) { tripCost.value = null; return@launch }
            val units = km * p.consumption / 100.0
            val near = myLL ?: r.points.first()
            val avg = if (p.fuel != Fuel.ELETTRICO) runCatching { FuelPrices.averageNear(near, p.fuel) }.getOrNull() else null
            val price = avg ?: p.fuelPrice.toDouble()
            val toll = if (r.hasToll && p.vehicle != Vehicle.BOAT) r.tollKm * p.tollPerKm * (if (p.vehicle == Vehicle.MOTO) 0.6 else 1.0) else 0.0
            tripCost.value = TripCost(units, units * price, toll, price, avg != null)
        }
    }

    fun cancelPreview() {
        restoreVehicleAfterWalk()
        mode.value = Mode.MAP
        routes.value = emptyList()
        destinations.value = emptyList()
        origin.value = null
        tripCost.value = null
        routeError.value = null
        map?.setRoute(null)
        map?.setAlternatives(emptyList())
        map?.setStops(emptyList())
        followUser.value = true
    }

    fun startNav() {
        val r = routes.value.getOrNull(routeIndex.value) ?: return
        Core.nav.start(r, destinations.value)
        map?.setAlternatives(emptyList())
        map?.setMarker(null)
        mode.value = Mode.NAV
        followUser.value = true
        overview.value = false
        TripService.start(getApplication())
    }

    fun endNav() {
        Core.nav.stop()
        restoreVehicleAfterWalk()
        map?.setRoute(null)
        map?.setManeuver(null, null)
        map?.setStops(emptyList())
        routes.value = emptyList()
        destinations.value = emptyList()
        origin.value = null
        mode.value = Mode.MAP
        followUser.value = true
        maybeStopService()
    }

    fun maybeStopService() {
        if (!Core.nav.state.value.active && !Core.recorder.recording.value && Core.follow.value == null && Core.anchor.value == null)
            TripService.stop(getApplication())
    }

    fun onMapPick(ll: LL) {
        val target = pick.value ?: return
        pick.value = null
        viewModelScope.launch {
            val name = Geocoder.placeName(ll)
            val p = Place(name, "", ll)
            when (target) {
                PickTarget.ORIGIN -> setOrigin(p)
                PickTarget.DEST -> navigateTo(p)
                PickTarget.STOP -> addDestination(p)
            }
        }
    }

    fun saveItinerary(name: String) {
        val start = origin.value ?: myLL?.let { Stop(it, tr("Partenza", "Start")) }
        val stops = listOfNotNull(start) + destinations.value
        val r = routes.value.getOrNull(routeIndex.value)
        val t = Track(
            id = "i${System.currentTimeMillis()}", name = name, kind = TrackKind.ITINERARY, vehicle = settings.value.vehicle.name,
            created = System.currentTimeMillis(),
            points = r?.points?.let { Geo.simplify(it, 3.0) }?.map { TrackPoint(it.lat, it.lon) } ?: emptyList(),
            waypoints = stops.map { Waypoint(it.ll.lat, it.ll.lon, it.name, emoji = it.emoji) },
        )
        viewModelScope.launch { Core.store.save(t); Core.toast(tr("Itinerario salvato", "Itinerary saved")) }
    }

    fun loadItinerary(t: Track) {
        val wps = t.waypoints
        if (wps.size < 2) { Core.toast(tr("L'itinerario non ha abbastanza tappe", "Not enough stops")); return }
        origin.value = Stop(wps.first().ll, wps.first().name)
        destinations.value = wps.drop(1).map { Stop(it.ll, it.name, it.emoji) }
        close()
        planRoute()
    }

    fun startFromMyPosition() { origin.value = null; planRoute() }

    // ------------------------------ REGISTRAZIONE ------------------------------

    fun toggleRecording() {
        val rec = Core.recorder
        if (!rec.recording.value) {
            rec.startRecording()
            TripService.start(getApplication())
            Core.toast(tr("Registrazione avviata", "Recording started"))
        } else {
            val pts = rec.stopRecording()
            map?.setRecorded(emptyList())
            if (pts.size >= 2) {
                val name = tr("Viaggio del ", "Trip on ") + SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.ITALY).format(Date(rec.recordStart))
                val p = settings.value
                val km = Geo.pathLength(pts.map { it.ll }) / 1000
                val t = Track("r${System.currentTimeMillis()}", name, TrackKind.RECORDED, p.vehicle.name, rec.recordStart, pts,
                    fuelLiters = if (p.vehicle in listOf(Vehicle.CAR, Vehicle.MOTO, Vehicle.OFFROAD)) km * p.consumption / 100 else null)
                viewModelScope.launch {
                    Core.store.save(t)
                    selectedTrack.value = t
                    loadProfile(t)
                    sheet.value = Sheet.TRACK
                }
            } else Core.toast(tr("Traccia troppo corta, non salvata", "Track too short, not saved"))
            maybeStopService()
        }
    }

    // ------------------------------ TRACCE ------------------------------

    fun openTrack(t: Track) {
        selectedTrack.value = t
        sheet.value = Sheet.TRACK
        loadProfile(t)
    }

    private fun loadProfile(t: Track) {
        trackProfile.value = profileOf(t.points)
        if (t.points.none { it.ele != null } && t.points.size >= 2) {
            viewModelScope.launch {
                val sample = sampleEvery(t.lls, 100)
                val e = runCatching { Weather.elevations(sample) }.getOrNull() ?: return@launch
                var d = 0.0
                trackProfile.value = sample.mapIndexed { i, ll -> if (i > 0) d += Geo.dist(sample[i - 1], ll); d to e[i] }
            }
        }
    }

    private fun profileOf(pts: List<TrackPoint>): List<Pair<Double, Double>> {
        if (pts.none { it.ele != null }) return emptyList()
        var d = 0.0
        val out = ArrayList<Pair<Double, Double>>()
        for (i in pts.indices) {
            if (i > 0) d += Geo.dist(pts[i - 1].ll, pts[i].ll)
            pts[i].ele?.let { out.add(d to it) }
        }
        return if (out.size > 400) out.filterIndexed { i, _ -> i % (out.size / 400 + 1) == 0 } else out
    }

    private fun sampleEvery(pts: List<LL>, n: Int): List<LL> {
        if (pts.size <= n) return pts
        val total = Geo.pathLength(pts)
        val step = total / (n - 1)
        val out = ArrayList<LL>()
        out.add(pts.first())
        var acc = 0.0
        var next = step
        for (i in 1 until pts.size) {
            val d = Geo.dist(pts[i - 1], pts[i])
            while (acc + d >= next && out.size < n - 1) {
                out.add(Geo.interpolate(pts[i - 1], pts[i], (next - acc) / d))
                next += step
            }
            acc += d
        }
        out.add(pts.last())
        return out
    }

    fun showTrack(t: Track?) {
        shownTrack.value = t
        map?.setFollow(t?.lls ?: emptyList())
        map?.setStops(t?.waypoints?.map { it.ll } ?: emptyList())
        if (t != null) { followUser.value = false; map?.fit(t.lls.ifEmpty { t.waypoints.map { it.ll } }, bottomPx = 300) }
    }

    fun followTrack(t: Track, reversed: Boolean) {
        showTrack(t)
        Core.startFollow(t, reversed)
        TripService.start(getApplication())
        followUser.value = true
        close()
        Core.toast(tr("Segui traccia attivo", "Track following on"))
    }

    fun stopFollow() {
        Core.follow.value = null
        showTrack(null)
        maybeStopService()
    }

    fun navigateToTrackStart(t: Track) {
        val first = t.lls.firstOrNull() ?: t.waypoints.firstOrNull()?.ll ?: return
        navigateTo(Place(tr("Inizio di ", "Start of ") + t.name, "", first))
    }

    fun importUri(uri: Uri, name: String?) {
        viewModelScope.launch {
            val t = runCatching { Core.store.import(uri, name) }.getOrNull()
            if (t == null) Core.toast(tr("File non riconosciuto (GPX, KML o .polaris)", "Unrecognised file (GPX, KML or .polaris)"))
            else { Core.toast(tr("Importato: ", "Imported: ") + t.name); openTrack(t); showTrack(t) }
        }
    }

    fun renameTrack(t: Track, name: String) {
        viewModelScope.launch { val n = t.copy(name = name); Core.store.save(n); selectedTrack.value = n }
    }

    fun deleteTrack(t: Track) {
        viewModelScope.launch {
            Core.store.delete(t)
            if (shownTrack.value?.id == t.id) showTrack(null)
            selectedTrack.value = null
            sheet.value = Sheet.TRACKS
        }
    }

    // ------------------------------ PIANIFICATORE ------------------------------

    fun startPlanner(edit: Track? = null) {
        planEditing.value = edit
        planAnchors.value = edit?.lls?.let { if (it.size > 300) Geo.simplify(it, 8.0) else it } ?: emptyList()
        planSegments.value = planAnchors.value.zipWithNext { a, b -> listOf(a, b) }
        planWaypoints.value = edit?.waypoints ?: emptyList()
        planProfile.value = emptyList()
        mode.value = Mode.PLAN
        sheet.value = Sheet.NONE
        followUser.value = false
        refreshPlanMap()
        if (planAnchors.value.size >= 2) { map?.fit(planAnchors.value); updatePlanProfile() }
    }

    fun planTap(ll: LL) {
        val anchors = planAnchors.value
        if (anchors.isEmpty()) { planAnchors.value = listOf(ll); refreshPlanMap(); return }
        val a = anchors.last()
        planAnchors.value = anchors + ll
        if (!planSnap.value) {
            planSegments.value = planSegments.value + listOf(listOf(a, ll))
            refreshPlanMap(); updatePlanProfile()
        } else {
            planBusy.value = true
            planSegments.value = planSegments.value + listOf(listOf(a, ll))
            refreshPlanMap()
            val idx = planSegments.value.lastIndex
            viewModelScope.launch {
                val seg = runCatching { Router.snapSegment(a, ll, settings.value.vehicle, settings.value) }.getOrNull()
                if (seg != null && idx < planSegments.value.size) {
                    planSegments.value = planSegments.value.toMutableList().also { it[idx] = seg }
                } else Core.toast(tr("Nessun sentiero trovato: uso una linea retta", "No trail found: using a straight line"))
                planBusy.value = false
                refreshPlanMap(); updatePlanProfile()
            }
        }
    }

    fun planUndo() {
        if (planAnchors.value.isEmpty()) return
        planAnchors.value = planAnchors.value.dropLast(1)
        planSegments.value = planSegments.value.dropLast(1)
        refreshPlanMap(); updatePlanProfile()
    }

    fun planAddWaypoint(name: String, desc: String, photo: String?, emoji: String) {
        val at = planAnchors.value.lastOrNull() ?: map?.center() ?: return
        planWaypoints.value = planWaypoints.value + Waypoint(at.lat, at.lon, name.ifBlank { tr("Punto", "Point") }, desc, photo, emoji)
        refreshPlanMap()
    }

    fun planLine(): List<LL> {
        val out = ArrayList<LL>()
        for (s in planSegments.value) { if (out.isNotEmpty() && s.isNotEmpty() && out.last() == s.first()) out.addAll(s.drop(1)) else out.addAll(s) }
        if (out.isEmpty()) out.addAll(planAnchors.value)
        return out
    }

    private fun refreshPlanMap() {
        map?.setPlanned(planLine(), planAnchors.value)
        map?.setStops(planWaypoints.value.map { it.ll })
    }

    private var profileJob: Job? = null
    private fun updatePlanProfile() {
        profileJob?.cancel()
        val line = planLine()
        if (line.size < 2) { planProfile.value = emptyList(); return }
        profileJob = viewModelScope.launch {
            delay(500)
            val sample = sampleEvery(line, 100)
            val e = runCatching { Weather.elevations(sample) }.getOrNull() ?: return@launch
            var d = 0.0
            planProfile.value = sample.mapIndexed { i, ll -> if (i > 0) d += Geo.dist(sample[i - 1], ll); d to e[i] }
        }
    }

    fun savePlan(name: String) {
        val line = planLine()
        if (line.size < 2) { Core.toast(tr("Disegna almeno due punti", "Draw at least two points")); return }
        val prof = planProfile.value
        val total = Geo.pathLength(line)
        // assegna la quota interpolando il profilo campionato
        var d = 0.0
        val pts = line.mapIndexed { i, ll ->
            if (i > 0) d += Geo.dist(line[i - 1], ll)
            val ele = if (prof.size >= 2) {
                val k = prof.indexOfFirst { it.first >= d }.let { if (it <= 0) 1 else it }
                val (d0, e0) = prof[k - 1]; val (d1, e1) = prof[k.coerceAtMost(prof.lastIndex)]
                if (d1 > d0) e0 + (e1 - e0) * ((d - d0) / (d1 - d0)).coerceIn(0.0, 1.0) else e0
            } else null
            TrackPoint(ll.lat, ll.lon, ele)
        }
        val base = planEditing.value
        val t = Track(base?.id ?: "p${System.currentTimeMillis()}", name, TrackKind.PLANNED, settings.value.vehicle.name,
            base?.created ?: System.currentTimeMillis(), pts, planWaypoints.value, notes = "${(total / 1000).toInt()} km")
        viewModelScope.launch {
            Core.store.save(t)
            Core.toast(tr("Percorso salvato", "Route saved"))
            exitPlanner()
            openTrack(t)
            showTrack(t)
        }
    }

    fun exitPlanner() {
        mode.value = Mode.MAP
        planAnchors.value = emptyList(); planSegments.value = emptyList(); planWaypoints.value = emptyList(); planProfile.value = emptyList()
        map?.setPlanned(emptyList(), emptyList())
        map?.setStops(emptyList())
    }

    // ------------------------------ CARBURANTE ------------------------------

    fun loadFuel() {
        sheet.value = Sheet.FUEL
        stationsLoading.value = true
        val c = myLL ?: map?.center() ?: return
        viewModelScope.launch {
            val st = runCatching { FuelPrices.nearby(c, settings.value.fuel) }.getOrDefault(emptyList())
            stations.value = st
            if (st.isEmpty()) {
                fuelFallback.value = runCatching { Overpass.poisAround(c, Overpass.categories.first { it.id == "fuel" }, 8000) }.getOrDefault(emptyList())
            }
            map?.setPois(if (st.isNotEmpty()) st.map { Place(it.name, it.address, it.ll) } else fuelFallback.value)
            stationsLoading.value = false
        }
    }

    fun loadMarine() {
        val c = myLL ?: map?.center() ?: return
        viewModelScope.launch { marine.value = runCatching { Weather.marine(c) }.getOrNull() }
    }

    fun refreshWeather() {
        val c = myLL ?: map?.center() ?: return
        viewModelScope.launch { runCatching { Weather.now(c) }.onSuccess { Core.weather.value = it } }
    }

    // ------------------------------ PARCHEGGIO / ANCORA ------------------------------


    private fun loadParking() {
        val parts = settings.getString("parking")?.split(',')
        val lat = parts?.getOrNull(0)?.toDoubleOrNull()
        val lon = parts?.getOrNull(1)?.toDoubleOrNull()
        parkingSpot.value = if (lat != null && lon != null) LL(lat, lon) else null
        parkingTime.value = parts?.getOrNull(2)?.toLongOrNull()
    }

    fun saveParking(at: LL? = null) {
        val f = at ?: myLL ?: run { Core.toast(tr("Posizione GPS non ancora disponibile", "GPS position not available yet")); return }
        val now = System.currentTimeMillis()
        settings.putString("parking", "${f.lat},${f.lon},$now")
        parkingSpot.value = f
        parkingTime.value = now
        map?.setParking(f)
        Core.voice.vibrate()
        Core.toast(tr("🅿️ Parcheggio salvato", "🅿️ Parking spot saved"))
    }

    fun clearParking() {
        settings.putString("parking", null)
        parkingSpot.value = null
        parkingTime.value = null
        map?.setParking(null)
        close()
        Core.toast(tr("Parcheggio rimosso", "Parking removed"))
    }

    fun parking(): LL? = parkingSpot.value

    /** Mostra il veicolo sulla mappa insieme alla tua posizione, senza avviare la navigazione. */
    fun showParking() {
        val p = parkingSpot.value ?: run { Core.toast(tr("Nessun parcheggio salvato", "No parking saved")); return }
        selected.value = Place(tr("Il mio veicolo", "My vehicle"), "", p, "parking")
        sheet.value = Sheet.PLACE
        followUser.value = false
        val me = myLL
        if (me != null && Geo.dist(me, p) > 30) map?.fit(listOf(me, p), padPx = 170, bottomPx = 1050) else map?.moveTo(p, 17.5)
    }

    fun backToParking() {
        val p = parkingSpot.value ?: run { Core.toast(tr("Nessun parcheggio salvato", "No parking saved")); return }
        val prev = settings.value.vehicle
        if (prev != Vehicle.FOOT) {
            vehicleBeforeParkingWalk = prev
            settings.update { it.copy(vehicle = Vehicle.FOOT) }
        }
        destinations.value = listOf(Stop(p, tr("Il mio veicolo", "My vehicle"), "🅿️"))
        origin.value = null
        planRoute()
    }

    /** Dopo il ritorno a piedi al veicolo, ripristina il mezzo usato prima. */
    private fun restoreVehicleAfterWalk() {
        vehicleBeforeParkingWalk?.let { v -> settings.update { it.copy(vehicle = v) } }
        vehicleBeforeParkingWalk = null
    }

    fun toggleAnchor(radius: Double = 40.0) {
        val a = Core.anchor.value
        if (a != null) { Core.anchor.value = null; map?.setAnchor(null); maybeStopService(); return }
        val f = myLL ?: return
        Core.anchor.value = com.tachionx.polaris.Anchor(f, radius)
        map?.setAnchor(f)
        TripService.start(getApplication())
        Core.toast(tr("Allarme ancora attivo: ${radius.toInt()} m", "Anchor alarm on: ${radius.toInt()} m"))
    }
}
