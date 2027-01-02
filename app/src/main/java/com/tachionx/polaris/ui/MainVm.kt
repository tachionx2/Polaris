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
enum class Sheet { NONE, SEARCH, PLACE, DASH, WEATHER, FUEL, TRACKS, TRACK, OFFLINE, SETTINGS, SOS, LAYERS, POIS, ADD_STOP, SHARE, RECORD, FITNESS, MYPLACES }
enum class PickTarget { ORIGIN, DEST, STOP, PIN, PARKING, WAYPOINT }
/** Dove va il punto di interesse che si sta creando o modificando. */
enum class WpMode { HERE, TRACK_ADD, TRACK_EDIT, PLAN_ADD, PLAN_EDIT, PLAN_VERTEX }
data class WpEdit(val mode: WpMode, val ll: LL?, val index: Int = -1, val initial: Waypoint? = null, val track: Track? = null)
/** Tappa dell'anteprima di una traccia: partenza, punti di interesse in ordine lungo il tracciato, arrivo. */
data class Checkpoint(val ll: LL, val title: String, val emoji: String, val desc: String, val photos: List<String>,
                      val distM: Double, val ele: Double?, val toNext: String?, val wpIndex: Int?, val bearing: Double)
/** Cosa sta cercando l'utente nella scheda di ricerca. */
enum class SearchFor { DEST, ORIGIN, STOP }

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
    val searchFor = MutableStateFlow(SearchFor.DEST)
    /** Incrementato per mostrare di nuovo l'avviso "GPS spento" quando serve la posizione. */
    val gpsPrompt = MutableStateFlow(0)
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

    /** Altezze (px) della finestra e dei pannelli in basso, per centrare il mirino nella mappa visibile. */
    val rootPx = MutableStateFlow(0)
    /** L'app è ridotta a finestra (picture-in-picture): si mostra solo la mappa con l'essenziale. */
    val pip = MutableStateFlow(false)
    val bottomPx = MutableStateFlow(0)

    // Mirino: punto al centro della mappa e suo indirizzo
    val centerLL = MutableStateFlow<LL?>(null)
    val centerName = MutableStateFlow<String?>(null)
    private var centerJob: Job? = null

    // Stato del GPS del telefono
    val gpsEnabled = MutableStateFlow(true)
    val locationDenied = MutableStateFlow(false)
    /** Percorso richiesto quando il GPS non aveva ancora una posizione: si calcola appena arriva. */
    private var waitingForFix = false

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
    init {
        loadParking()
        viewModelScope.launch {
            Core.location.fix.collect { f ->
                if (f != null && waitingForFix && mode.value == Mode.PREVIEW && origin.value == null && destinations.value.isNotEmpty()) {
                    waitingForFix = false
                    planRoute()
                }
            }
        }
    }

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
            val found = try { Geocoder.search(q, near) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                Core.toast(tr("Ricerca non disponibile: controlla la connessione", "Search unavailable: check connection")); emptyList()
            }
            results.value = found
            searching.value = false
        }
    }

    // ------------------------------ DETTATURA ------------------------------

    private val cmdDest = listOf("torna a ", "torna al ", "torna alla ", "torniamo a ", "riportami a ","portami a ", "portami al ", "portami alla ", "portami in ", "vai a ", "vai al ", "vai alla ", "vai in ", "naviga verso ", "navigazione verso ",
        "naviga a ", "andiamo a ", "andiamo al ", "andiamo in ", "voglio andare a ", "voglio andare in ", "destinazione ",
        "take me to ", "navigate to ", "go to ", "drive to ", "directions to ", "destination ")
    private val cmdStop = listOf("aggiungi una tappa a ", "aggiungi una tappa ", "aggiungi tappa a ", "aggiungi tappa ", "aggiungi la tappa ", "fai una tappa a ", "tappa a ", "tappa ",
        "fermati a ", "fermati al ", "passa da ", "passa per ", "add a stop at ", "add a stop ", "add stop at ", "add stop ", "stop at ", "stop by ", "via ")
    private val cmdOrigin = listOf("parti da ", "partenza da ", "partenza ", "start from ", "starting from ")

    /** Riconosce un comando ("portami a…", "aggiungi tappa…", "parti da…") e restituisce destinazione d'uso + indirizzo pulito. */
    private fun parseVoice(raw: String, default: SearchFor): Pair<SearchFor, String> {
        var t = raw.trim().replace(Regex("\\s+"), " ")
        val low = t.lowercase()
        var target = default
        fun strip(list: List<String>, f: SearchFor): Boolean {
            val k = list.firstOrNull { low.startsWith(it) } ?: return false
            // "via Roma" è un indirizzo, non il comando inglese "via": il comando vale solo in inglese
            if (k == "via " && !com.tachionx.polaris.data.Lang.english) return false
            t = t.substring(k.length); target = f; return true
        }
        strip(cmdStop, SearchFor.STOP) || strip(cmdDest, SearchFor.DEST) || strip(cmdOrigin, SearchFor.ORIGIN)
        // "numero 5", "civico 5" → "5"; spazi e punteggiatura finale
        t = t.replace(Regex("(?i)\\b(numero|civico|n\\.|number)\\s+(\\d)"), "$2").trim().trimEnd('.', ',', '!', '?')
        return target to t
    }

    /**
     * Indirizzo dettato. [auto] = dal microfono della mappa o della navigazione: sceglie da solo il risultato migliore,
     * avvia il percorso o aggiunge la tappa e lo conferma a voce. Altrimenti riempie la ricerca con i risultati.
     */
    // ------------------------- AUTOVELOX SEGNALATI DA ME -------------------------

    val cameraToRemove = MutableStateFlow<com.tachionx.polaris.net.SpeedCamera?>(null)

    /** Segnala un autovelox dove sei ora: ricorda anche il senso di marcia e il limite della strada. */
    fun reportCameraHere() {
        val f = Core.location.fix.value ?: run { Core.toast(tr("In attesa del segnale GPS…", "Waiting for GPS signal…")); return }
        reportCamera(f.ll, f.bearing?.toDouble()?.takeIf { f.kmh > 8 }, Core.road.value?.limit)
    }

    fun reportCamera(ll: LL, direction: Double? = null, limit: Int? = null) {
        val c = com.tachionx.polaris.data.MyCameras.add(ll, direction, limit)
        if (c == null) { Core.toast(tr("Qui c'è già un tuo autovelox", "You already reported a camera here")); return }
        Core.markCameraSpoken(c)
        Core.voice.vibrate()
        Core.voice.say(tr("Autovelox segnalato", "Camera reported"))
        Core.toast(tr("📷 Autovelox salvato: ti avviserò ogni volta che ripassi di qui", "📷 Camera saved: I'll warn you whenever you pass here again"))
    }

    fun voiceSearch(alts: List<String>, default: SearchFor, auto: Boolean) {
        // "segnala autovelox", "autovelox", "report speed camera"…
        if (alts.any { Regex("^(segnala|aggiungi|metti|report|add|mark)?\\s*(un|uno|a|an)?\\s*(autovelox|speed ?camera|radar|tutor|velox)\\b.{0,12}$", RegexOption.IGNORE_CASE).matches(it.trim()) }) {
            reportCameraHere(); return
        }
        val nav = Core.nav.state.value
        val first = parseVoice(alts.first(), default)
        val target = first.first
        val candidates = (listOf(first.second) + alts.drop(1).map { parseVoice(it, default).second }).filter { it.length >= 2 }.distinct().take(4)
        android.util.Log.i("POLAPP", "voice target=$target candidates=$candidates")
        if (candidates.isEmpty()) return
        searchFor.value = target
        query.value = candidates.first()
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            searching.value = true
            val near = myLL ?: map?.center()
            var found: List<Place> = emptyList()
            var used = candidates.first()
            // prima i miei luoghi ("casa", "casa Lucca", "lavoro"…): etichetta esatta, poi parziale
            val exact = candidates.firstNotNullOfOrNull { com.tachionx.polaris.data.MyPlaces.exact(it) }
            val partial = if (exact == null) com.tachionx.polaris.data.MyPlaces.match(candidates.first()) else emptyList()
            if (exact == null && partial.size > 1) {
                // più luoghi possibili ("casa" → Casa Lucca, Casa Eindhoven): si sceglie dall'elenco
                searching.value = false
                query.value = candidates.first()
                results.value = emptyList() // la ricerca mostra già i miei luoghi corrispondenti
                if (auto) Core.voice.say(tr("Quale? ", "Which one? ") + partial.take(3).joinToString(tr(" o ", " or ")) { it.label }, urgent = true)
                sheet.value = Sheet.SEARCH
                return@launch
            }
            val mine = exact ?: partial.firstOrNull()
            if (mine != null) { found = listOf(mine.toPlace()); used = mine.label }
            if (found.isEmpty()) for (c in candidates) {
                val r = runCatching { Geocoder.search(c, near) }.getOrDefault(emptyList())
                if (r.isNotEmpty()) { found = r; used = c; break }
            }
            searching.value = false
            query.value = used
            results.value = found
            if (!auto) { if (sheet.value != Sheet.SEARCH && sheet.value != Sheet.ADD_STOP) sheet.value = Sheet.SEARCH; return@launch }
            val best = found.firstOrNull()
            if (best == null) {
                Core.voice.say(tr("Non ho trovato $used", "I couldn't find $used"), urgent = true)
                sheet.value = Sheet.SEARCH
                return@launch
            }
            val name = listOf(best.title, best.detail.substringBefore(",")).filter { it.isNotBlank() }.distinct().joinToString(", ")
            // ricerca pulita per la prossima volta
            query.value = ""; results.value = emptyList(); searchFor.value = SearchFor.DEST
            when {
                target == SearchFor.ORIGIN && !nav.active -> { Core.voice.say(tr("Partenza: $name", "Start: $name")); sheet.value = Sheet.NONE; setOrigin(best) }
                nav.active || target == SearchFor.STOP -> {
                    Core.voice.say(tr("Aggiungo la tappa: $name", "Adding stop: $name"), urgent = true)
                    sheet.value = Sheet.NONE
                    when {
                        nav.active && target == SearchFor.DEST -> navigateTo(best)
                        nav.active -> addDestination(best)
                        // tappa intermedia: prima della destinazione già scelta
                        destinations.value.isNotEmpty() && destinations.value.size < 25 -> {
                            val d = destinations.value
                            destinations.value = d.dropLast(1) + Stop(best.ll, best.title) + d.last()
                            planRoute()
                        }
                        else -> addDestination(best)
                    }
                }
                else -> { Core.voice.say(tr("Calcolo il percorso per $name", "Routing to $name"), urgent = true); sheet.value = Sheet.NONE; navigateTo(best) }
            }
        }
    }

    fun showPlace(p: Place) {
        selected.value = p
        map?.setMarker(p.ll)
        followUser.value = false
        val z = map?.map?.cameraPosition?.zoom ?: 0.0
        // il punto resta visibile sopra la scheda
        val h = (map?.let { getApplication<Application>().resources.displayMetrics.heightPixels } ?: 0).toDouble()
        map?.moveTo(p.ll, if (z < 15.5) 15.5 else null, durationMs = 700, bottomPad = h * 0.40)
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

    /** true quando la ricerca in corso è quella dei distributori con i prezzi (scheda carburante). */
    val poiFuel = MutableStateFlow(false)
    /** L'ultima ricerca non è riuscita per colpa del servizio (non perché non c'è niente): nell'elenco compare "Riprova". */
    val poiError = MutableStateFlow(false)
    private var poiHere = false
    fun retryPois() { poiCategory.value?.let { if (poiFuel.value) loadFuel(poiHere) else searchCategory(it, poiHere) } }
    private var poiJob: Job? = null

    /**
     * Ricerca per categoria. Di norma attorno a te (o lungo il percorso in navigazione);
     * con [here] = true nella zona di mappa inquadrata ("Cerca qui"), senza spostare la mappa.
     */
    /** Parcheggi: "all", "free" (gratuiti) o "paid" (a pagamento). */
    val parkFilter = MutableStateFlow("all")
    private var poisAll: List<Place> = emptyList()

    fun setParkFilter(f: String) { parkFilter.value = f; applyPois() }
    fun setEvFilter(f: String) { ev.filter.value = f; applyPois() }

    /** Disegna (o toglie) i cerchi dell'autonomia dell'auto elettrica attorno alla posizione. */
    fun drawRange() {
        val r = if (mode.value == Mode.MAP) ev.rangeRadii() else null
        val c = myLL
        if (r == null || c == null) map?.setRange(null) else map?.setRange(c, r.first, r.second)
    }

    /** Mostra elenco e mappa secondo il filtro; per i parcheggi l'etichetta dice subito se è gratis o a pagamento. */
    private fun applyPois() {
        val parking = poiCategory.value?.id == "parking"
        val f = parkFilter.value
        if (poiCategory.value?.id == "charge") {
            // colonnine: filtro per compatibilità o potenza, sulla mappa la potenza accanto al nome
            pois.value = ev.filtered(poisAll)
            map?.setPois(pois.value, Ev.CHARGE) { ev.mapLabel(it) }
            return
        }
        pois.value = if (!parking || f == "all") poisAll else poisAll.filter { p ->
            val fee = Overpass.parkingFee(p.tags)
            if (f == "free") fee == "free" else fee == "paid" || fee == "paid?"
        }
        if (parking) map?.setPois(pois.value, "🅿️") { p ->
            val n = p.name.takeIf { it != poiCategory.value?.label }?.let { " $it" } ?: ""
            when (Overpass.parkingFee(p.tags)) { "free" -> tr("GRATIS", "FREE") + n; "paid", "paid?" -> "€$n"; else -> "P$n" }
        } else map?.setPois(pois.value, poiCategory.value?.emoji)
    }

    /** Dalla barra di ricerca: categoria riconosciuta nel testo ("officine", "gas station"…), come toccare una delle categorie pronte. */
    fun searchTyped(cat: PoiCategory) {
        searchJob?.cancel()
        query.value = ""; results.value = emptyList()
        // si chiude prima la scheda di ricerca (con la tastiera) e poi si apre l'elenco in una scheda nuova:
        // passando direttamente dall'una all'altra, a volte l'elenco restava nascosto
        sheet.value = Sheet.NONE
        viewModelScope.launch {
            delay(300)
            if (cat.id == "fuel") loadFuel() else searchCategory(cat)
        }
    }

    fun searchCategory(cat: PoiCategory, here: Boolean = false) {
        if (poiCategory.value?.id != cat.id) { parkFilter.value = "all"; ev.filter.value = "all" }
        poiCategory.value = cat
        poiFuel.value = false
        poiLoading.value = true
        poiError.value = false; poiHere = here
        if (!here) sheet.value = Sheet.POIS
        poiJob?.cancel()
        poiJob = viewModelScope.launch {
            val nav = Core.nav.state.value
            val res = try {
                if (cat.id == "charge") {
                    val c = (if (here) map?.center() else (myLL ?: map?.center())) ?: LL(41.9, 12.5)
                    ev.search(c, if (here) listOf((map?.viewRadiusM() ?: 5000.0).toInt()) else listOf(5000, 30000), nav.takeIf { it.active && it.route != null && !here })
                }
                else if (nav.active && nav.route != null && !here) Overpass.poisAlong(nav.route.points, cat, nav.segIndex)
                else {
                    val c = (if (here) map?.center() else (myLL ?: map?.center())) ?: LL(41.9, 12.5)
                    if (here) Overpass.poisAround(c, cat, (map?.viewRadiusM() ?: 5000.0).toInt())
                    else {
                        // attorno a te: prima vicino (2 km), poi si allarga finché trova abbastanza risultati
                        var found = Overpass.poisAround(c, cat, 2000)
                        if (found.size < 8) found = Overpass.poisAround(c, cat, 7000)
                        if (found.size < 4) found = Overpass.poisAround(c, cat, 25000)
                        found
                    }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                android.util.Log.i("POLAPP", "poi search failed: $e")
                Core.toast(tr("Il servizio di ricerca non risponde: riprova tra poco", "The search service isn't responding: try again shortly")); null
            }
            poiLoading.value = false
            if (res == null) { poiError.value = true; return@launch }
            val ref = myLL ?: map?.center()
            poisAll = if (ref != null) res.sortedBy { Geo.dist(ref, it.ll) } else res
            applyPois()
            if (pois.value.isEmpty()) Core.toast(tr("Niente trovato in questa zona", "Nothing found in this area"))
            else if (!nav.active && !here) map?.fit(pois.value.take(25).map { it.ll } + listOfNotNull(myLL), bottomPx = 600)
        }
    }

    /** "Cerca qui": ripete la ricerca attiva nella zona di mappa che stai guardando. */
    fun searchPoisHere() {
        if (poiFuel.value) loadFuel(here = true) else poiCategory.value?.let { searchCategory(it, here = true) }
    }

    /** Riapre l'elenco della ricerca attiva. */
    fun reopenPois() { if (poiCategory.value != null) sheet.value = if (poiFuel.value) Sheet.FUEL else Sheet.POIS }

    /** Chiude la ricerca: via elenco e segnaposti, si torna alla mappa normale. */
    fun clearPois() {
        poiJob?.cancel(); poiLoading.value = false; stationsLoading.value = false
        pois.value = emptyList(); poisAll = emptyList(); poiCategory.value = null; poiFuel.value = false; poiError.value = false
        stations.value = emptyList(); fuelFallback.value = emptyList()
        map?.setPois(emptyList())
    }

    // ------------------------------ ITINERARIO ------------------------------

    /** Una colonnina scelta come tappa è una sosta di ricarica (icona ⚡). */
    private fun stopOf(p: Place) = Stop(p.ll, p.title, if (p.kind == "charge") Ev.CHARGE else "📍")

    fun navigateTo(p: Place) {
        val nav = Core.nav.state.value
        if (nav.active) { Core.nav.addStop(stopOf(p), asNext = true); clearPois(); close(); return }
        destinations.value = listOf(stopOf(p))
        origin.value = null
        planRoute()
    }

    fun addDestination(p: Place) {
        val nav = Core.nav.state.value
        if (nav.active) { Core.nav.addStop(stopOf(p)); clearPois(); close(); return }
        if (destinations.value.size >= 25) { Core.toast(tr("Massimo 25 tappe", "Maximum 25 stops")); return }
        destinations.value = destinations.value + stopOf(p)
        planRoute()
    }

    fun setOrigin(p: Place?) {
        origin.value = p?.let { Stop(it.ll, it.title) }
        if (destinations.value.isNotEmpty()) planRoute()
        else {
            Core.toast(tr("Partenza impostata: ora scegli la destinazione", "Start set: now choose the destination"))
            openSearch(SearchFor.DEST)
        }
    }

    fun openSearch(f: SearchFor) {
        searchFor.value = f
        query.value = ""
        results.value = emptyList()
        sheet.value = Sheet.SEARCH
    }

    /** "Parti da…" dalla scheda di un luogo: il luogo resta la DESTINAZIONE, si sceglie solo la partenza. */
    fun chooseOriginFor(dest: Place) {
        if (Core.nav.state.value.active) return
        destinations.value = listOf(Stop(dest.ll, dest.title))
        origin.value = null
        map?.setMarker(null)
        openSearch(SearchFor.ORIGIN)
    }

    /** Partenza = posizione GPS in tempo reale (se il GPS è spento propone di attivarlo). */
    fun originMyPosition() {
        origin.value = null
        sheet.value = Sheet.NONE
        if (!gpsEnabled.value) gpsPrompt.value = gpsPrompt.value + 1
        if (destinations.value.isNotEmpty()) planRoute()
        else { Core.toast(tr("Ora scegli la destinazione", "Now choose the destination")); openSearch(SearchFor.DEST) }
    }

    /** Selezione di un risultato di ricerca, secondo ciò che si sta cercando. */
    fun onSearchResult(p: Place) {
        when (searchFor.value) {
            SearchFor.DEST -> showPlace(p)
            SearchFor.ORIGIN -> { sheet.value = Sheet.NONE; setOrigin(p) }
            SearchFor.STOP -> { sheet.value = Sheet.NONE; addDestination(p) }
        }
        searchFor.value = SearchFor.DEST
    }

    fun removeDestination(i: Int) {
        ev.userEdited(listOfNotNull(destinations.value.getOrNull(i)))
        destinations.value = destinations.value.filterIndexed { k, _ -> k != i }
        if (destinations.value.isEmpty()) cancelPreview() else planRoute()
    }

    fun moveDestination(i: Int, up: Boolean) {
        val l = destinations.value.toMutableList()
        val j = if (up) i - 1 else i + 1
        if (j !in l.indices) return
        ev.userEdited(listOf(l[i], l[j]))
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
        android.util.Log.i("POLAPP", "planRoute dests=${destinations.value.size}")
        val electric = settings.value.vehicle == Vehicle.ECAR
        // cambiando mezzo spariscono le soste di ricarica messe da Polaris
        if (!electric) { ev.cancel(); ev.strip(destinations.value).let { if (it.size != destinations.value.size) destinations.value = it } }
        val dests = destinations.value
        if (dests.isEmpty()) return
        val start = origin.value?.ll ?: myLL
        if (start == null) {
            waitingForFix = true
            routes.value = emptyList()
            mode.value = Mode.PREVIEW
            sheet.value = Sheet.NONE
            routeError.value = if (!gpsEnabled.value) tr("Il GPS è spento: attivalo per partire dalla tua posizione, oppure scegli un punto di partenza.", "GPS is off: turn it on to start from your position, or choose a start point.")
            else tr("In attesa della posizione GPS… il percorso si calcola da solo appena arriva.", "Waiting for GPS position… the route will be computed as soon as it arrives.")
            return
        }
        waitingForFix = false
        mode.value = Mode.PREVIEW
        sheet.value = Sheet.NONE
        selected.value = null
        routing.value = true
        routeError.value = null
        tripCost.value = null
        val gen = ++planGen
        viewModelScope.launch {
            val res = runCatching {
                if (electric) ev.route(start, dests) else Router.route(listOf(start) + dests.map { it.ll }, settings.value) to dests
            }
            // una richiesta più recente (o l'annullamento) ha superato questa: il suo risultato non serve più
            if (gen != planGen) return@launch
            routing.value = false
            res.onSuccess { (rs, stops) ->
                if (electric && stops != dests && destinations.value == dests) destinations.value = stops
                android.util.Log.i("POLAPP", "route ok n=${rs.size} label=${rs.first().label} km=${rs.first().lengthM / 1000} mans=${rs.first().maneuvers.size}")
                routes.value = rs
                routeIndex.value = 0
                routeRetries = 0
                if (mode.value == Mode.PREVIEW) showPreview()
                computeCost(rs.first())
            }.onFailure { e ->
                if (e is kotlinx.coroutines.CancellationException) throw e
                routes.value = emptyList()
                ev.card.value = null
                android.util.Log.w("POLAPP", "route error: $e")
                // messaggio chiaro: telefono senza internet, oppure server momentaneamente irraggiungibili (riprovo da solo)
                val net = com.tachionx.polaris.net.Http.reachable()
                routeError.value = when {
                    !net -> tr("Nessuna connessione a internet (dati mobili, roaming o Wi‑Fi). Il percorso si calcola da solo appena la connessione torna. Senza rete funziona solo nelle zone scaricate offline.",
                        "No internet connection (mobile data, roaming or Wi‑Fi). The route is computed automatically as soon as it's back. Offline it works only in downloaded areas.")
                    e.message?.contains("offline", true) == true || e.message?.contains("senza rete", true) == true -> e.message
                    else -> tr("I server dei percorsi non rispondono in questo momento: riprovo da solo tra pochi secondi.", "Routing servers aren't responding right now: retrying automatically in a few seconds.")
                }
                scheduleRouteRetry()
            }
        }
    }

    private var routeRetryJob: Job? = null
    private var routeRetries = 0
    /** Numero dell'ultima richiesta di percorso: i risultati di quelle precedenti si scartano. */
    private var planGen = 0

    /** Nuovo tentativo automatico (connessione tornata o server di nuovo disponibili), senza perdere destinazioni e tappe. */
    private fun scheduleRouteRetry() {
        routeRetryJob?.cancel()
        if (routeRetries >= 8) return
        routeRetries++
        routeRetryJob = viewModelScope.launch {
            delay(if (com.tachionx.polaris.net.Http.online()) 12_000L else 4_000L)
            while (!com.tachionx.polaris.net.Http.online()) delay(3_000)
            val minimized = mode.value == Mode.MAP
            if ((mode.value == Mode.PREVIEW || minimized) && sheet.value == Sheet.NONE && pick.value == null && routes.value.isEmpty() &&
                destinations.value.isNotEmpty() && routeError.value != null && !Core.nav.state.value.active) {
                planRoute()
                if (minimized) mode.value = Mode.MAP
            }
        }
    }

    fun selectRoute(i: Int) {
        routeIndex.value = i
        showPreview()
        routes.value.getOrNull(i)?.let { computeCost(it); ev.onSelect(it) }
    }

    /** Anteprima delle svolte (anche senza GPS): indice della manovra mostrata, null = chiusa. */
    val turnPreview = MutableStateFlow<Int?>(null)

    fun showTurn(i: Int) {
        val r = routes.value.getOrNull(routeIndex.value) ?: return
        if (r.maneuvers.isEmpty()) return
        val k = i.coerceIn(0, r.maneuvers.lastIndex)
        turnPreview.value = k
        val m = r.maneuvers[k]
        val at = r.points.getOrNull(m.begin) ?: return
        // mappa orientata come si arriva alla svolta, vista dall'alto
        val from = r.points.getOrNull((m.begin - 3).coerceAtLeast(0)) ?: at
        val brg = if (m.begin > 0 && Geo.dist(from, at) > 2) Geo.bearing(from, at) else 0.0
        map?.setManeuver(r, m.begin)
        map?.moveToUpper(at, 17.3, brg)
    }

    fun closeTurns() {
        turnPreview.value = null
        map?.setManeuver(null, null)
        showPreview()
    }

    private fun showPreview() {
        turnPreview.value = null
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
            val motor = p.vehicle in listOf(Vehicle.CAR, Vehicle.ECAR, Vehicle.MOTO, Vehicle.OFFROAD, Vehicle.BOAT)
            if (!motor) { tripCost.value = null; return@launch }
            if (p.vehicle == Vehicle.ECAR) {
                // auto elettrica: kWh stimati (salite, velocità, meteo) al prezzo medio della ricarica
                val kwh = ev.kwhFor(r)
                val tollE = if (r.hasToll) r.tollKm * p.tollPerKm else 0.0
                tripCost.value = TripCost(kwh, kwh * p.evPrice, tollE, p.evPrice.toDouble(), false)
                return@launch
            }
            val units = km * p.consumption / 100.0
            val near = myLL ?: r.points.first()
            val avg = if (p.fuel != Fuel.ELETTRICO) runCatching { FuelPrices.averageNear(near, p.fuel) }.getOrNull() else null
            val price = avg ?: p.fuelPrice.toDouble()
            val toll = if (r.hasToll && p.vehicle != Vehicle.BOAT) r.tollKm * p.tollPerKm * (if (p.vehicle == Vehicle.MOTO) 0.6 else 1.0) else 0.0
            tripCost.value = TripCost(units, units * price, toll, price, avg != null)
        }
    }

    /** Ricalcola il costo del percorso mostrato (dopo un aggiornamento dei consumi). */
    fun refreshCost() { routes.value.getOrNull(routeIndex.value)?.let { computeCost(it) } }

    /** Indietro dall'anteprima: si torna alla mappa SENZA perdere destinazioni, tappe e percorso (si riapre dal riquadro). */
    fun minimizePreview() {
        if (mode.value != Mode.PREVIEW) return
        mode.value = Mode.MAP
        followUser.value = false
    }

    fun reopenPreview() {
        mode.value = Mode.PREVIEW
        if (routes.value.isNotEmpty()) showPreview() else planRoute()
    }

    /** Luogo aperto e poi chiuso per sbaglio: si riapre dal riquadro in basso o toccando il segnaposto. */
    fun reopenSelected() { if (selected.value != null) sheet.value = Sheet.PLACE }

    fun dismissSelected() { selected.value = null; map?.setMarker(null) }

    fun cancelPreview() {
        routeRetryJob?.cancel(); routeRetries = 0
        planGen++; routing.value = false
        ev.reset()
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
        android.util.Log.i("POLAPP", "startNav routes=${routes.value.size} idx=${routeIndex.value} busy=${routing.value} mode=${mode.value}")
        val r = routes.value.getOrNull(routeIndex.value)
        if (r == null) {
            if (routing.value) Core.toast(tr("Sto ancora calcolando il percorso…", "Still computing the route…"))
            else { Core.toast(tr("Ricalcolo il percorso…", "Recomputing the route…")); planRoute() }
            return
        }
        if (destinations.value.isEmpty()) { Core.toast(tr("Nessuna destinazione", "No destination")); return }
        if (!gpsEnabled.value) Core.toast(tr("Attenzione: GPS spento, la guida partirà quando lo attivi", "Warning: GPS is off, guidance starts when you turn it on"))
        Core.resumable.value = null
        // per il ritorno: punto di partenza (scelto o posizione attuale) e tappe del viaggio
        val startStop = origin.value ?: myLL?.let { ll ->
            val w = Core.where.value
            Stop(ll, listOfNotNull(w?.road, w?.municipality).joinToString(", ").ifBlank { tr("Punto di partenza", "Starting point") })
        }
        tripForReturn = startStop?.let { ReturnTrip(it, destinations.value) }
        returnOffer.value = null
        Core.nav.start(r, destinations.value)
        // autovelox lungo tutto il percorso scaricati subito dall'archivio: ci sono anche dove poi manca la rete
        if (settings.value.cameraAlerts) viewModelScope.launch { runCatching { com.tachionx.polaris.net.EuropeData.prefetchCameras(r.points) } }
        sheet.value = Sheet.NONE
        pick.value = null
        map?.setAlternatives(emptyList())
        map?.setMarker(null)
        mode.value = Mode.NAV
        followUser.value = true
        overview.value = false
        TripService.start(getApplication())
    }

    // ------------------------------ MAPPE OFFLINE ------------------------------

    /** Percorso da cui creare la mappa offline "lungo il percorso": navigazione, anteprima o traccia mostrata. */
    data class CorridorSource(val title: String, val line: List<LL>, val saved: com.tachionx.polaris.nav.SavedRoute?, val trackId: String?)

    fun corridorSource(): CorridorSource? {
        val n = Core.nav.state.value
        if (n.active && n.route != null) return CorridorSource(n.stops.lastOrNull()?.name ?: tr("Percorso", "Route"), n.route.points,
            com.tachionx.polaris.nav.SavedRoute(n.route, n.stops.drop(n.legIndex), System.currentTimeMillis(), n.stops.lastOrNull()?.name ?: ""), null)
        val r = routes.value.getOrNull(routeIndex.value)
        if (r != null && destinations.value.isNotEmpty()) {
            val from = origin.value?.name ?: Core.where.value?.municipality ?: tr("Qui", "Here")
            val to = destinations.value.last().name
            return CorridorSource("$from → $to", r.points, com.tachionx.polaris.nav.SavedRoute(r, destinations.value, System.currentTimeMillis(), to), null)
        }
        val t = shownTrack.value ?: selectedTrack.value
        if (t != null && t.points.size >= 2) return CorridorSource(t.name, t.lls, null, t.id)
        return null
    }

    private fun lineMeta(pts: List<LL>): String = com.tachionx.polaris.map.OfflineShapes.simplify(pts, 400.0).take(1500)
        .joinToString(";") { String.format(java.util.Locale.US, "%.5f,%.5f", it.lat, it.lon) }

    /** Area: rettangolo (inquadratura) o cerchio (centro mappa + raggio). */
    fun downloadArea(name: String, circle: Boolean, radiusM: Double, maxZ: Int, density: Float, at: LL? = null) {
        val m = map ?: return
        val pack = "p${System.currentTimeMillis()}"
        val extra = org.json.JSONObject().put("pack", pack).put("title", name).put("kind", if (circle) "circle" else "rect").put("maxz", maxZ)
        if (circle) {
            val c = at ?: m.center()
            extra.put("lat", c.lat).put("lon", c.lon).put("r", radiusM)
            val poly = listOf(com.tachionx.polaris.map.OfflineShapes.circle(c, radiusM))
            // strade e luoghi per percorsi e ricerca senza rete
            val bb = com.tachionx.polaris.offline.OfflineData.bboxOf(poly[0])
            val km2 = Math.PI * (radiusM / 1000) * (radiusM / 1000)
            val step = com.tachionx.polaris.offline.OfflineData.stepFor(km2, null)
            com.tachionx.polaris.offline.OfflineData.download(pack, poly,
                com.tachionx.polaris.offline.OfflineData.cellsFor(bb[0], bb[1], bb[2], bb[3], step) { cl ->
                    // solo le celle che toccano il cerchio
                    val nLat = c.lat.coerceIn(cl[0], cl[2]); val nLon = c.lon.coerceIn(cl[1], cl[3])
                    Geo.dist(c, LL(nLat, nLon)) <= radiusM
                }, km2, null)
            offline.downloadShape("$name · " + tr("giorno", "day"), poly, com.tachionx.polaris.map.MapStyles.LIGHT_URL, 5.0, maxZ.toDouble(), density, extra)
            offline.downloadShape("$name · " + tr("notte", "night"), poly, com.tachionx.polaris.map.MapStyles.DARK_URL, 5.0, maxZ.toDouble(), density, extra)
        } else {
            val b = m.visibleBounds()
            extra.put("s", b.latitudeSouth).put("w", b.longitudeWest).put("n", b.latitudeNorth).put("e", b.longitudeEast)
            val km2 = com.tachionx.polaris.offline.OfflineData.areaKm2(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast)
            val rect = listOf(LL(b.latitudeSouth, b.longitudeWest), LL(b.latitudeSouth, b.longitudeEast), LL(b.latitudeNorth, b.longitudeEast),
                LL(b.latitudeNorth, b.longitudeWest), LL(b.latitudeSouth, b.longitudeWest))
            com.tachionx.polaris.offline.OfflineData.download(pack, listOf(rect),
                com.tachionx.polaris.offline.OfflineData.cellsFor(b.latitudeSouth, b.longitudeWest, b.latitudeNorth, b.longitudeEast,
                    com.tachionx.polaris.offline.OfflineData.stepFor(km2, null)), km2, null)
            offline.download("$name · " + tr("giorno", "day"), b, com.tachionx.polaris.map.MapStyles.LIGHT_URL, 5.0, maxZ.toDouble(), density, extra)
            offline.download("$name · " + tr("notte", "night"), b, com.tachionx.polaris.map.MapStyles.DARK_URL, 5.0, maxZ.toDouble(), density, extra)
        }
        Core.toast(tr("Download avviato: ", "Download started: ") + name)
    }

    /** Lungo il percorso: dettaglio pieno (z11–14) solo entro ±[bufM]; contesto leggero (z5–10) entro ±25 km. */
    fun downloadCorridor(src: CorridorSource, bufM: Double, density: Float) {
        val pack = "p${System.currentTimeMillis()}"
        val km = Geo.pathLength(src.line) / 1000
        val extra = org.json.JSONObject().put("pack", pack).put("title", src.title).put("kind", "route")
            .put("buf", bufM).put("km", km).put("line", lineMeta(src.line))
        src.trackId?.let { extra.put("track", it) }
        src.saved?.let { sv -> viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { com.tachionx.polaris.nav.RouteStore.savePack(pack, sv.copy(name = src.title)) } }
        val hi = com.tachionx.polaris.map.OfflineShapes.corridor(src.line, bufM)
        // strade lungo la fascia (per ricalcolare il percorso senza rete) e luoghi per la ricerca
        com.tachionx.polaris.offline.OfflineData.download(pack, hi, hi.map { com.tachionx.polaris.offline.OfflineData.bboxOf(it) }, 0.0, km)
        val lo = com.tachionx.polaris.map.OfflineShapes.corridor(src.line, maxOf(25_000.0, bufM * 3))
        for ((url, tag) in listOf(com.tachionx.polaris.map.MapStyles.LIGHT_URL to tr("giorno", "day"), com.tachionx.polaris.map.MapStyles.DARK_URL to tr("notte", "night"))) {
            offline.downloadShape("${src.title} · $tag", lo, url, 5.0, 10.0, density, extra)
            offline.downloadShape("${src.title} · $tag+", hi, url, 11.0, 14.0, density, extra)
        }
        Core.toast(tr("Download lungo il percorso avviato", "Route corridor download started"))
    }

    /** Contorno di una mappa offline sulla mappa. */
    fun packOutline(p: com.tachionx.polaris.map.OfflinePack): List<List<LL>> {
        val m = p.meta ?: return emptyList()
        return when (p.kind) {
            "circle" -> listOf(com.tachionx.polaris.map.OfflineShapes.circle(LL(m.optDouble("lat"), m.optDouble("lon")), m.optDouble("r")))
            "route" -> {
                val line = m.optString("line").split(";").mapNotNull { x -> x.split(",").takeIf { it.size == 2 }?.let { LL(it[0].toDouble(), it[1].toDouble()) } }
                com.tachionx.polaris.map.OfflineShapes.corridor(line, m.optDouble("buf", 5000.0))
            }
            else -> if (m.has("s")) {
                val s = m.optDouble("s"); val w = m.optDouble("w"); val n = m.optDouble("n"); val e = m.optDouble("e")
                listOf(listOf(LL(s, w), LL(s, e), LL(n, e), LL(n, w), LL(s, w)))
            } else emptyList()
        }
    }

    fun showPack(p: com.tachionx.polaris.map.OfflinePack) {
        val o = packOutline(p)
        sheet.value = Sheet.NONE
        val all = o.flatten()
        if (all.isNotEmpty()) { followUser.value = false; map?.fit(all, bottomPx = 300) }
        viewModelScope.launch {
            delay(350); map?.setOfflinePreview(o)
            delay(10_000); if (sheet.value != Sheet.OFFLINE) map?.setOfflinePreview(emptyList())
        }
    }

    /** Naviga con il percorso salvato insieme alla mappa offline (o segue la traccia): nessuna rete necessaria. */
    fun navigatePack(p: com.tachionx.polaris.map.OfflinePack) {
        viewModelScope.launch {
            val saved = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { com.tachionx.polaris.nav.RouteStore.loadPack(p.id) }
            if (saved != null) { map?.setOfflinePreview(emptyList()); navigateSaved(saved); return@launch }
            val tid = p.meta?.optString("track")?.ifBlank { null }
            val t = Core.store.all.value.firstOrNull { it.id == tid }
            if (t != null) followTrack(t, false) else Core.toast(tr("Percorso non disponibile", "Route not available"))
        }
    }

    /** Avvia un percorso memorizzato (navigazione interrotta o mappa offline lungo il percorso): non serve la rete. */
    fun navigateSaved(s: com.tachionx.polaris.nav.SavedRoute) {
        Core.resumable.value = null
        routes.value = listOf(s.route)
        routeIndex.value = 0
        destinations.value = s.stops
        origin.value = null
        routeError.value = null
        map?.setRoute(s.route)
        map?.setStops(s.stops.map { it.ll })
        startNav()
        Core.toast(tr("Percorso memorizzato: funziona anche senza rete", "Stored route: works without network"))
    }

    // ------------------------------ RITORNO ------------------------------

    data class ReturnTrip(val origin: Stop, val stops: List<Stop>)
    private var tripForReturn: ReturnTrip? = null
    /** Proposta "Torna alla partenza" dopo l'arrivo. */
    val returnOffer = MutableStateFlow<ReturnTrip?>(null)

    /** Arrivo a destinazione: propone il ritorno; con "Andata e ritorno" prepara già il percorso. */
    fun onArrived() {
        val t = tripForReturn ?: return
        if (Geo.dist(t.origin.ll, t.stops.last().ll) < 150) return // giro ad anello: niente ritorno
        returnOffer.value = t
        if (settings.value.autoReturn) viewModelScope.launch {
            delay(4_000)
            if (Core.nav.state.value.arrived) endNav()
            planReturn(reverse = false)
            Core.voice.say(tr("Percorso di ritorno pronto. Premi Avvia quando vuoi.", "Return route ready. Press Start when you want."))
        }
    }

    /** Ritorno: dritto alla partenza, oppure stesso viaggio al contrario (tappe in ordine inverso). */
    fun planReturn(reverse: Boolean) {
        val t = returnOffer.value ?: tripForReturn ?: return
        returnOffer.value = null
        destinations.value = if (reverse && t.stops.size > 1) t.stops.dropLast(1).reversed() + t.origin else listOf(t.origin)
        origin.value = null
        planRoute()
    }

    fun endNav() {
        Core.nav.stop()
        ev.reset()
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
        if (!Core.nav.state.value.active && !Core.recorder.anyActive && Core.follow.value == null && Core.anchor.value == null &&
            com.tachionx.polaris.net.LiveShare.session.value == null)
            TripService.stop(getApplication())
    }

    /** Entra nella modalità mirino: si sposta la mappa sotto il segnaposto e si conferma. */
    fun startPick(target: PickTarget, at: LL? = null) {
        pick.value = target
        sheet.value = Sheet.NONE
        followUser.value = false
        overview.value = false
        val c = at ?: map?.screenCenter() ?: myLL
        viewModelScope.launch {
            // attende che il pannello di conferma sia misurato, poi porta il punto sotto il mirino
            delay(120)
            if (c != null) {
                val z = map?.map?.cameraPosition?.zoom ?: 16.0
                map?.moveToFocus(c, if (z < 15.0) 16.5 else null)
            }
            delay(450)
            onCameraIdle()
        }
    }

    fun cancelPick() {
        if (pick.value == PickTarget.PIN) map?.setMarker(selected.value?.ll)
        if (pick.value == PickTarget.WAYPOINT) wpPickTrack?.let { pick.value = null; openTrack(it); return }
        pick.value = null
    }

    fun confirmPick() {
        android.util.Log.i("POLAPP", "confirmPick pick=${pick.value}")
        val ll = map?.screenCenter() ?: return
        onMapPick(ll)
    }

    /** Cambia a ogni fine movimento della mappa (per le anteprime che dipendono dall'inquadratura). */
    val cameraTick = MutableStateFlow(0)

    /** Catasto, particelle e guida a un punto preciso. */
    val survey = Survey(this)
    /** Auto elettrica: soste di ricarica, carica stimata, colonnine. */
    val ev = Ev(this)

    fun onCameraIdle() {
        cameraTick.value = cameraTick.value + 1
        survey.onCamera()
        val m = map ?: return
        if (pick.value == null) return
        val c = m.screenCenter()
        centerLL.value = c
        centerJob?.cancel()
        centerJob = viewModelScope.launch {
            centerName.value = null
            delay(450)
            centerName.value = runCatching { Geocoder.placeName(c) }.getOrNull()
        }
    }

    fun onMapPick(ll: LL) {
        val target = pick.value ?: return
        pick.value = null
        val known = centerName.value?.takeIf { centerLL.value?.let { c -> Geo.dist(c, ll) < 5 } == true }
        viewModelScope.launch {
            val name = known ?: Geocoder.placeName(ll)
            val p = Place(name, ll.toString(), ll, "pin")
            when (target) {
                PickTarget.ORIGIN -> setOrigin(p)
                PickTarget.DEST -> navigateTo(p)
                PickTarget.STOP -> addDestination(p)
                PickTarget.PIN -> showPlace(p)
                PickTarget.PARKING -> { saveParking(ll); showParking() }
                PickTarget.WAYPOINT -> wpPickTrack?.let { t -> wpEdit.value = WpEdit(WpMode.TRACK_ADD, ll, track = t) }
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

    /** Chi si vuole registrare nella scheda Registra: false = me, true = l'amico seguito. */
    val recForFriend = MutableStateFlow(false)

    fun openRecord(friend: Boolean = false) {
        recForFriend.value = friend && com.tachionx.polaris.net.LiveShare.following.value
        sheet.value = Sheet.RECORD
    }

    /** Sport proposto: l'ultimo usato, altrimenti "Automatica" (si riconosce a fine registrazione). */
    fun recActivity(): com.tachionx.polaris.track.Sport =
        com.tachionx.polaris.track.Sports.of(settings.value.recActivity) ?: com.tachionx.polaris.track.Sports.AUTO

    /** Registra me stesso con l'attività scelta. */
    fun startRecSelf(act: com.tachionx.polaris.track.Sport = recActivity(), gate: Boolean = settings.value.recGate) {
        if (Core.recorder.self.value != null) return
        settings.update { it.copy(recActivity = act.id, recGate = gate) }
        val here = Core.location.fix.value?.ll
        if (here == null && !gpsEnabled.value) gpsPrompt.value = gpsPrompt.value + 1
        Core.recorder.startSelf(act, gate, here)
        TripService.start(getApplication())
        Core.voice.vibrate()
        Core.toast(tr("Registrazione avviata: ", "Recording: ") + act.label)
        android.util.Log.i("POLAPP", "rec self start ${act.id} gate=$gate")
    }

    /** Registra l'amico che mi condivide la posizione in tempo reale (es. l'allenatore registra il pilota). */
    fun startRecFriend(act: com.tachionx.polaris.track.Sport = recActivity(), gate: Boolean = settings.value.recGate) {
        if (Core.recorder.friend.value != null) return
        val fr = com.tachionx.polaris.net.LiveShare.friend.value
        if (!com.tachionx.polaris.net.LiveShare.following.value) {
            Core.toast(tr("Apri prima il link di posizione live del tuo amico", "Open your friend's live location link first")); return
        }
        settings.update { it.copy(recActivity = act.id, recGate = gate) }
        val at = fr?.takeIf { it.active && it.ll.lat != 0.0 }?.let {
            com.tachionx.polaris.track.LivePoint(it.ll, it.time, (it.speedKmh / 3.6).toFloat(), it.alt, it.accuracy.toFloat())
        }
        Core.recorder.startFriend(fr?.name ?: tr("Amico", "Friend"), act, gate, at)
        TripService.start(getApplication())
        Core.voice.vibrate()
        Core.toast(tr("Registro ", "Recording ") + (fr?.name ?: tr("l'amico", "your friend")))
        android.util.Log.i("POLAPP", "rec friend start ${act.id} gate=$gate")
    }

    fun lap(r: com.tachionx.polaris.track.RecSession) {
        r.lap()
        Core.voice.vibrate()
        val laps = r.live.value.laps
        val prev = if (laps.size >= 2) laps[laps.size - 2] else r.startedAt
        Core.toast(tr("Giro ", "Lap ") + laps.size + " · " + com.tachionx.polaris.track.Analysis.fmtLap((laps.last() - prev) / 1000.0))
    }

    /** Ferma e salva. */
    fun stopRec(r: com.tachionx.polaris.track.RecSession) {
        Core.recorder.stop(r)
        val ended = System.currentTimeMillis()
        val p = settings.value
        val stepsDone = if (r.isMe) r.stepBase?.let { b -> com.tachionx.polaris.fitness.Steps.counter.value?.let { (it - b).takeIf { d -> d in 0..500_000 } } } else null
        val t0 = r.toTrack(Core.recName(r), p.vehicle.name, ended).copy(steps = stepsDone)
        Core.store.deleteDraft(r.id)
        if (r.isMe) map?.setRecorded(emptyList()) else map?.setFriendTrack(emptyList())
        maybeStopService()
        android.util.Log.i("POLAPP", "rec stop ${r.id} pts=${t0.points.size} laps=${t0.laps.size}")
        if (t0.points.size < 2) {
            Core.toast(tr("Traccia troppo corta, non salvata", "Track too short, not saved"))
            if (t0.waypoints.isNotEmpty()) viewModelScope.launch { savePointsOfDay(t0.waypoints) }
            return
        }
        val km = Geo.pathLength(t0.lls) / 1000
        // "Automatica": riconosce lo sport (modificabile dalla scheda della traccia)
        val t1 = if (r.sport.id == com.tachionx.polaris.track.Sports.AUTO.id) {
            val st = com.tachionx.polaris.track.Analysis(t0).stats
            val sp = com.tachionx.polaris.track.Sports.detect(st, st.elapsedS)
            Core.toast(tr("Riconosciuta: ", "Detected: ") + sp.emoji + " " + sp.label + tr(" · puoi cambiarla", " · you can change it"))
            t0.copy(activity = sp.id, name = Core.recName(r).replaceFirst(r.sport.label, sp.label))
        } else t0
        val motor = r.isMe && t1.act in listOf(com.tachionx.polaris.track.Activity.CAR, com.tachionx.polaris.track.Activity.MOTO)
        val t = if (motor) t1.copy(fuelLiters = km * p.consumption / 100) else t1
        viewModelScope.launch {
            Core.store.save(t)
            selectedTrack.value = t
            loadProfile(t)
            showTrack(t)
            sheet.value = Sheet.TRACK
        }
    }

    /** Cambia lo sport di una traccia: statistiche, parziali e colori si ricalcolano col nuovo profilo. */
    fun changeSport(t: Track, sp: com.tachionx.polaris.track.Sport) {
        val old = t.sport
        val name = if (old != null && t.name.startsWith(old.label)) t.name.replaceFirst(old.label, sp.label) else t.name
        val n = t.copy(activity = sp.id, name = name)
        viewModelScope.launch {
            Core.store.save(n)
            selectedTrack.value = n
            if (shownTrack.value?.id == n.id) showTrack(n)
        }
    }

    /** Pulsante rapido (scheda viaggio, link): avvia/ferma la registrazione di me stesso. */
    fun toggleRecording() {
        val r = Core.recorder.self.value
        if (r == null) startRecSelf() else stopRec(r)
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
        val a = t?.takeIf { it.points.size >= 2 }?.let { com.tachionx.polaris.track.Analysis.of(it) }
        val buckets = a?.speedBuckets()
        if (t != null && a != null && buckets != null) {
            map?.setFollow(emptyList())
            map?.setSpeedTrack(t.lls, buckets, t.segStarts.toSet(), a.stats.maxIndex.takeIf { it >= 0 }?.let { t.points[it].ll })
        } else {
            map?.setSpeedTrack(emptyList(), IntArray(0), emptySet(), null)
            map?.setFollow(t?.lls ?: emptyList())
        }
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

    // ------------------------------ TRAGITTO CONDIVISO ------------------------------

    /** Un file di tragitto appena aperto: si chiede se navigarlo con le tappe o tenerlo come traccia. */
    class RouteFile(val shared: RouteShare.Shared, val uri: Uri, val name: String?)
    val routeFile = MutableStateFlow<RouteFile?>(null)

    /** Cosa si sta condividendo adesso: le tappe rimaste se si naviga, altrimenti il tragitto in preparazione. */
    fun shareableRoute(): Triple<Stop?, List<Stop>, List<LL>>? {
        val n = Core.nav.state.value
        if (n.active && n.stops.isNotEmpty()) return Triple(null, n.stops, n.route?.points ?: emptyList())
        val d = destinations.value
        if (d.isEmpty()) return null
        return Triple(origin.value, d, routes.value.getOrNull(routeIndex.value)?.points ?: emptyList())
    }

    fun routeShareText(): String? = shareableRoute()?.let { (o, st, _) ->
        RouteShare.message(o, st, settings.value.vehicle, settings.value.shareName.ifBlank { null })
    }

    /** Scrive il file del tragitto (gpx o kml) nella cartella di condivisione. */
    fun routeShareFile(format: String): java.io.File? {
        val (o, st, line) = shareableRoute() ?: return null
        val name = tr("Tragitto per ", "Route to ") + st.last().name
        val safe = name.replace(Regex("[^A-Za-z0-9àèéìòù _-]"), "").trim().ifBlank { "tragitto" }.take(60)
        val dir = java.io.File(getApplication<android.app.Application>().cacheDir, "share").apply { mkdirs() }
        return runCatching {
            if (format == "kml") {
                val t = Track(id = "share", name = name, kind = com.tachionx.polaris.track.TrackKind.ITINERARY, vehicle = settings.value.vehicle.name,
                    created = System.currentTimeMillis(), points = line.map { com.tachionx.polaris.track.TrackPoint(it.lat, it.lon) },
                    waypoints = (listOfNotNull(o) + st).map { com.tachionx.polaris.track.Waypoint(it.ll.lat, it.ll.lon, it.name) })
                java.io.File(dir, "$safe.kml").apply { writeText(Core.store.toKml(t)) }
            } else java.io.File(dir, "$safe.gpx").apply { writeText(RouteShare.gpx(name, o, st, settings.value.vehicle, line)) }
        }.onFailure { android.util.Log.i("POLAPP", "route file error $it") }.getOrNull()
    }

    /** Apre un tragitto ricevuto: stesse tappe nello stesso ordine, pronto da avviare (o aggiunto in coda se si sta già navigando). */
    fun openSharedRoute(r: RouteShare.Shared) {
        android.util.Log.i("POLAPP", "shared route: origin=${r.origin?.name} stops=${r.stops.size} ${r.stops.joinToString { it.name }}")
        routeFile.value = null
        if (Core.nav.state.value.active) {
            r.stops.forEach { Core.nav.addStop(it) }
            Core.toast(tr("Tappe aggiunte al viaggio in corso: ", "Stops added to the current trip: ") + r.stops.size)
            return
        }
        destinations.value = r.stops
        origin.value = r.origin
        sheet.value = Sheet.NONE
        planRoute()
        Core.toast(tr("Tragitto ricevuto: ", "Route received: ") + r.stops.size + tr(if (r.stops.size == 1) " destinazione" else " tappe", if (r.stops.size == 1) " destination" else " stops"))
    }

    fun importUri(uri: Uri, name: String?, asTrack: Boolean = false) {
        viewModelScope.launch {
            // un file di tragitto creato da Polaris contiene il suo collegamento: si può navigare con le tappe
            if (!asTrack) {
                val shared = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    runCatching {
                        getApplication<android.app.Application>().contentResolver.openInputStream(uri)?.use { ins ->
                            val buf = ByteArray(16384); val n = ins.read(buf)
                            if (n > 0) RouteShare.find(String(buf, 0, n, Charsets.UTF_8)) else null
                        }
                    }.getOrNull()
                }
                if (shared != null) { routeFile.value = RouteFile(shared, uri, name); return@launch }
            }
            routeFile.value = null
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
        planSelected.value = null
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
                    snapAnchors(idx, seg)
                } else Core.toast(tr("Nessun sentiero trovato: uso una linea retta", "No trail found: using a straight line"))
                planBusy.value = false
                refreshPlanMap(); updatePlanProfile()
            }
        }
    }

    val planSelected = MutableStateFlow<Int?>(null)

    fun planSelect(i: Int?) {
        planSelected.value = i
        if (i != null) planAnchors.value.getOrNull(i)?.let { a ->
            viewModelScope.launch { delay(120); map?.moveToFocus(a, durationMs = 350) }
        }
        refreshPlanMap()
    }

    /** Aggiunge un punto dove sta il mirino (centro mappa). */
    fun planAddAtCenter() { map?.screenCenter()?.let { planTap(it) } }

    /**
     * "Segui strade/sentieri": i vertici messi a mano vengono portati esattamente sul tracciato calcolato
     * (inizio e fine del tratto), così non restano più a lato della strada. I checkpoint legati a un vertice lo seguono.
     */
    private fun snapAnchors(i: Int, seg: List<LL>) {
        if (!planSnap.value || seg.size < 2) return
        val an = planAnchors.value.toMutableList()
        if (i !in an.indices || i + 1 !in an.indices) return
        fun put(k: Int, to: LL) {
            val old = an[k]
            if (old == to || Geo.dist(old, to) > 400) return   // strada troppo lontana: il punto resta dove l'hai messo
            an[k] = to
            android.util.Log.i("POLAPP", "plan snap vertex $k moved ${Geo.dist(old, to).toInt()} m")
            moveVertexWaypoints(old, to)
        }
        if (i == 0) put(0, seg.first())
        put(i + 1, seg.last())
        planAnchors.value = an
    }

    /** I checkpoint creati su un vertice restano attaccati al vertice quando questo si sposta. */
    private fun moveVertexWaypoints(old: LL, to: LL) {
        if (planWaypoints.value.none { Geo.dist(it.ll, old) < 2.0 }) return
        planWaypoints.value = planWaypoints.value.map { if (Geo.dist(it.ll, old) < 2.0) it.copy(lat = to.lat, lon = to.lon) else it }
    }

    /** Vertice selezionato → checkpoint (nome, nota, foto); se lo è già, lo apre per modificarlo. */
    fun planVertexWaypoint() {
        val a = planAnchors.value.getOrNull(planSelected.value ?: return) ?: return
        val i = planWaypoints.value.indexOfFirst { Geo.dist(it.ll, a) < 2.0 }
        if (i >= 0) planEditWaypoint(i) else wpEdit.value = WpEdit(WpMode.PLAN_VERTEX, a)
    }

    fun planSelectedIsWaypoint(): Boolean = planAnchors.value.getOrNull(planSelected.value ?: -1)?.let { a -> planWaypoints.value.any { Geo.dist(it.ll, a) < 2.0 } } == true

    private suspend fun segmentBetween(a: LL, b: LL): List<LL> =
        if (!planSnap.value) listOf(a, b)
        else runCatching { Router.snapSegment(a, b, settings.value.vehicle, settings.value) }.getOrNull() ?: listOf(a, b)

    /** Ricostruisce i tratti attorno ai vertici modificati (con aggancio ai sentieri se attivo). */
    private fun rebuildSegments(indices: List<Int>) {
        val anchors = planAnchors.value
        val segs = planSegments.value.toMutableList()
        while (segs.size < anchors.size - 1) segs.add(emptyList())
        while (segs.size > (anchors.size - 1).coerceAtLeast(0)) segs.removeAt(segs.lastIndex)
        indices.filter { it in segs.indices }.forEach { segs[it] = listOf(anchors[it], anchors[it + 1]) }
        planSegments.value = segs
        refreshPlanMap(); updatePlanProfile()
        if (!planSnap.value) return
        planBusy.value = true
        viewModelScope.launch {
            for (i in indices) {
                val a = planAnchors.value.getOrNull(i) ?: continue
                val b = planAnchors.value.getOrNull(i + 1) ?: continue
                val seg = segmentBetween(a, b)
                val cur = planSegments.value.toMutableList()
                if (i in cur.indices) { cur[i] = seg; planSegments.value = cur; if (planAnchors.value.getOrNull(i) == a && planAnchors.value.getOrNull(i + 1) == b) snapAnchors(i, seg) }
            }
            planBusy.value = false
            refreshPlanMap(); updatePlanProfile()
        }
    }

    fun planMoveSelectedToCenter() {
        val i = planSelected.value ?: return
        val c = map?.screenCenter() ?: return
        planAnchors.value.getOrNull(i)?.let { moveVertexWaypoints(it, c) }
        planAnchors.value = planAnchors.value.toMutableList().also { it[i] = c }
        rebuildSegments(listOf(i - 1, i))
    }

    fun planDeleteSelected() {
        val i = planSelected.value ?: return
        val a = planAnchors.value.toMutableList()
        if (i !in a.indices) return
        a.removeAt(i)
        val segs = planSegments.value.toMutableList()
        when {
            a.isEmpty() -> segs.clear()
            i == 0 -> if (segs.isNotEmpty()) segs.removeAt(0)
            i >= a.size -> if (segs.isNotEmpty()) segs.removeAt(segs.lastIndex)
            else -> { if (i < segs.size) segs.removeAt(i); if (i - 1 < segs.size) segs[i - 1] = listOf(a[i - 1], a[i]) }
        }
        planAnchors.value = a
        planSegments.value = segs
        planSelected.value = null
        if (i in 1 until a.size) rebuildSegments(listOf(i - 1)) else { refreshPlanMap(); updatePlanProfile() }
    }

    /** Inserisce un nuovo vertice al mirino, tra il vertice selezionato e il successivo. */
    fun planInsertAfterSelected() {
        val i = planSelected.value ?: return
        val c = map?.screenCenter() ?: return
        val a = planAnchors.value.toMutableList()
        if (i >= a.lastIndex) { planSelected.value = null; planTap(c); planSelected.value = planAnchors.value.lastIndex; refreshPlanMap(); return }
        a.add(i + 1, c)
        val segs = planSegments.value.toMutableList()
        if (i < segs.size) segs.add(i + 1, emptyList())
        planAnchors.value = a
        planSegments.value = segs
        planSelected.value = i + 1
        rebuildSegments(listOf(i, i + 1))
    }

    /** Chiude la figura tornando al primo punto: così compaiono perimetro e area. */
    fun planClose() {
        val a = planAnchors.value
        if (a.size < 3 || Geo.distE(a.first(), a.last()) < 0.05) return
        planSelected.value = null
        planTap(a.first())
    }

    /** Guida fino al vertice selezionato (e poi agli altri, uno alla volta). */
    fun planStake() {
        val i = planSelected.value ?: return
        var pts = planAnchors.value
        if (i !in pts.indices) return
        // figura chiusa: l'ultimo punto ripete il primo
        val dup = pts.size > 2 && Geo.distE(pts.first(), pts.last()) < 0.05
        if (dup) pts = pts.dropLast(1)
        planSelected.value = null
        refreshPlanMap()
        survey.startStake(pts, if (i > pts.lastIndex) 0 else i, planEditing.value?.name ?: tr("Disegno", "Drawing"))
    }

    /** La particella catastale scelta diventa un disegno modificabile e salvabile come traccia. */
    fun parcelToPlanner() {
        val p = survey.parcel.value ?: return
        val pts = p.outline
        if (pts.size < 3) return
        survey.closeParcel()
        startPlanner()
        planSnap.value = false
        planAnchors.value = pts + pts.first()
        planSegments.value = planAnchors.value.zipWithNext { a, b -> listOf(a, b) }
        refreshPlanMap()
        map?.fit(planAnchors.value)
        updatePlanProfile()
    }

    fun planUndo() {
        planSelected.value = null
        if (planAnchors.value.isEmpty()) return
        planAnchors.value = planAnchors.value.dropLast(1)
        planSegments.value = planSegments.value.dropLast(1)
        refreshPlanMap(); updatePlanProfile()
    }

    // ------------------------- PUNTI DI INTERESSE / CHECKPOINT -------------------------

    val wpEdit = MutableStateFlow<WpEdit?>(null)
    private var wpPickTrack: Track? = null

    /** Pianificatore: nuovo punto al mirino. */
    fun planNewWaypoint() {
        val at = map?.screenCenter() ?: planAnchors.value.lastOrNull() ?: return
        wpEdit.value = WpEdit(WpMode.PLAN_ADD, at)
    }

    fun planEditWaypoint(i: Int) {
        val w = planWaypoints.value.getOrNull(i) ?: return
        wpEdit.value = WpEdit(WpMode.PLAN_EDIT, w.ll, i, w)
    }

    /** In viaggio (navigazione, segui traccia, registrazione): punto esattamente dove sei. */
    fun markHere() {
        val ll = myLL ?: run { Core.toast(tr("In attesa del segnale GPS…", "Waiting for GPS signal…")); return }
        wpEdit.value = WpEdit(WpMode.HERE, ll)
    }

    /** Traccia salvata: aggiungi un punto scegliendolo sulla mappa. */
    fun pickWaypointFor(t: Track) {
        wpPickTrack = t
        showTrack(t)
        startPick(PickTarget.WAYPOINT, t.lls.getOrNull(t.lls.size / 2) ?: t.waypoints.firstOrNull()?.ll)
    }

    fun editTrackWaypoint(t: Track, i: Int) {
        val w = t.waypoints.getOrNull(i) ?: return
        wpEdit.value = WpEdit(WpMode.TRACK_EDIT, w.ll, i, w, t)
    }

    /** Prova interna: percorre il tragitto attivo con posizioni simulate (una al secondo) alla velocità data. */
    fun simNav(kmh: Double) {
        var r = Core.nav.state.value.route ?: return
        Core.location.simulated = true
        Core.voice.testLog = true
        viewModelScope.launch {
            val v = kmh / 3.6
            var d = 0.0
            var i = 0
            var lastLeg = -1
            while (Core.nav.state.value.active && !Core.nav.state.value.arrived && d <= r.cum.last() + v) {
                // percorso ricalcolato (tappa aggiunta o tolta): si riparte dal nuovo tracciato
                Core.nav.state.value.route?.let { nr -> if (nr !== r) { r = nr; d = 0.0; i = 0 } }
                val dd = d.coerceAtMost(r.cum.last())
                while (i < r.points.size - 2 && r.cum[i + 1] < dd) i++
                val seg = (r.cum[i + 1] - r.cum[i]).takeIf { it > 0 } ?: 1.0
                val ll = Geo.interpolate(r.points[i], r.points[i + 1], ((dd - r.cum[i]) / seg).coerceIn(0.0, 1.0))
                Core.location.inject(android.location.Location("gps").apply {
                    latitude = ll.lat; longitude = ll.lon; speed = v.toFloat(); bearing = Geo.bearing(r.points[i], r.points[i + 1]).toFloat()
                    accuracy = 5f; time = System.currentTimeMillis(); altitude = 240.0
                })
                val s = Core.nav.state.value
                if (s.legIndex != lastLeg) { lastLeg = s.legIndex; android.util.Log.i("POLAPP", "sim leg=${s.legIndex} stops=${s.stops.size} rem=${s.remainingM.toInt()}") }
                d += v
                delay(1000)
            }
            val s = Core.nav.state.value
            android.util.Log.i("POLAPP", "sim end arrived=${s.arrived} active=${s.active} offRoute=${s.offRoute} rem=${s.remainingM.toInt()}")
            delay(15_000)
            android.util.Log.i("POLAPP", "sim after mode=${mode.value} returnOffer=${returnOffer.value != null} dests=${destinations.value.size}")
            Core.location.simulated = false
        }
    }

    /** Prova interna: esporta in KMZ l'ultima traccia con punti (aggiungendo una foto di prova) e la reimporta. */
    fun kmzSelfTest() {
        viewModelScope.launch {
            runCatching {
                val src = Core.store.all.value.firstOrNull { it.waypoints.isNotEmpty() } ?: error("nessuna traccia con punti")
                val ctx = getApplication<Application>()
                val f = java.io.File(ctx.cacheDir, "kmztest.jpg")
                val bmp = android.graphics.Bitmap.createBitmap(2400, 1200, android.graphics.Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF3377AA.toInt()) }
                f.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 90, it) }
                val ph = Core.store.importPhoto(android.net.Uri.fromFile(f)) ?: error("foto non importata")
                // lavora su una copia e alla fine la cancella: le tracce dell'utente non vengono toccate
                val t = src.copy(id = "kmztest_src", name = "KMZ test", waypoints = src.waypoints.mapIndexed { i, w ->
                    if (i == 0) w.copy(photo = ph, photo2 = null, desc = "Nota di prova & <ok>") else w.copy(photo = null, photo2 = null) })
                Core.store.save(t)
                val kmz = Core.store.exportFile(t, "kmz")
                val back = Core.store.import(android.net.Uri.fromFile(kmz), "kmztest") ?: error("KMZ non riletto")
                val w = back.waypoints.first()
                android.util.Log.i("POLAPP", "kmztest ok pts=${back.points.size}/${t.points.size} wps=${back.waypoints.size} photo=${w.photo != null} " +
                    "bytes=${w.photo?.let { Core.store.photoFile(it).length() }} desc='${w.desc}' name='${w.name}'")
                Core.store.delete(back); Core.store.delete(t)
            }.onFailure { android.util.Log.i("POLAPP", "kmztest FAIL $it") }
        }
    }

    fun cancelWaypoint() {
        val e = wpEdit.value
        wpEdit.value = null
        if (e?.mode == WpMode.TRACK_ADD && trackPreview.value == null) e.track?.let { openTrack(it) }
    }

    /** Pianificatore: le foto tolte si cancellano davvero solo al salvataggio del percorso. */
    private val planTrash = ArrayList<String>()
    fun removePhoto(e: WpEdit, name: String) {
        if (e.mode == WpMode.PLAN_EDIT || e.mode == WpMode.PLAN_ADD || e.mode == WpMode.PLAN_VERTEX) planTrash.add(name) else Core.store.deletePhoto(name)
    }

    fun saveWaypoint(e: WpEdit, w0: Waypoint) {
        wpEdit.value = null
        val ll = e.initial?.ll ?: e.ll ?: return
        val w = w0.copy(lat = ll.lat, lon = ll.lon, time = w0.time ?: if (e.mode == WpMode.HERE) System.currentTimeMillis() else null)
        when (e.mode) {
            WpMode.PLAN_ADD, WpMode.PLAN_VERTEX -> { planWaypoints.value = planWaypoints.value + w; refreshPlanMap() }
            WpMode.PLAN_EDIT -> { planWaypoints.value = planWaypoints.value.mapIndexed { i, x -> if (i == e.index) w else x }; refreshPlanMap() }
            WpMode.TRACK_ADD -> e.track?.let { t ->
                val nt = t.copy(waypoints = t.waypoints + w)
                updateTrack(nt)
                if (trackPreview.value == null) { selectedTrack.value = nt; sheet.value = Sheet.TRACK }
            }
            WpMode.TRACK_EDIT -> e.track?.let { t -> updateTrack(t.copy(waypoints = t.waypoints.mapIndexed { i, x -> if (i == e.index) w else x })) }
            WpMode.HERE -> saveHere(w)
        }
    }

    fun deleteWaypoint(e: WpEdit) {
        wpEdit.value = null
        e.initial?.photos?.forEach { removePhoto(e, it) }
        when (e.mode) {
            WpMode.PLAN_EDIT -> { planWaypoints.value = planWaypoints.value.filterIndexed { i, _ -> i != e.index }; refreshPlanMap() }
            WpMode.TRACK_EDIT -> e.track?.let { t -> updateTrack(t.copy(waypoints = t.waypoints.filterIndexed { i, _ -> i != e.index })) }
            else -> {}
        }
    }

    /** Il punto segnato in viaggio finisce nella registrazione in corso, nella traccia che stai seguendo o nei "Punti segnalati" del giorno. */
    private fun saveHere(w: Waypoint) {
        Core.recorder.self.value?.let { r ->
            synchronized(r.waypoints) { r.waypoints.add(w) }
            Core.toast(tr("Punto aggiunto alla registrazione", "Point added to the recording")); return
        }
        Core.follow.value?.let { fl ->
            val t = fl.track.copy(waypoints = fl.track.waypoints + w)
            Core.follow.value = fl.copy(track = t)
            updateTrack(t)
            Core.toast(tr("Punto aggiunto a ", "Point added to ") + t.name); return
        }
        viewModelScope.launch { savePointsOfDay(listOf(w)) }
    }

    private val dayLock = kotlinx.coroutines.sync.Mutex()
    private suspend fun savePointsOfDay(ws: List<Waypoint>) {
        dayLock.lock()
        try {
            val day = java.text.SimpleDateFormat("d MMM yyyy", com.tachionx.polaris.data.Lang.locale).format(java.util.Date())
            val name = tr("Punti segnalati · ", "Marked points · ") + day
            val ex = Core.store.all.value.firstOrNull { it.kind == TrackKind.ITINERARY && it.name == name && it.points.isEmpty() }
            val t = ex?.copy(waypoints = ex.waypoints + ws)
                ?: Track("w${System.currentTimeMillis()}", name, TrackKind.ITINERARY, settings.value.vehicle.name, System.currentTimeMillis(), emptyList(), ws)
            Core.store.save(t)
            Core.toast(tr("Punto salvato in Tracce → ", "Point saved in Tracks → ") + name)
        } finally { dayLock.unlock() }
    }

    private fun updateTrack(t: Track) {
        viewModelScope.launch {
            Core.store.save(t)
            if (selectedTrack.value?.id == t.id) selectedTrack.value = t
            if (shownTrack.value?.id == t.id) { shownTrack.value = t; map?.setStops(t.waypoints.map { it.ll }) }
            Core.follow.value?.takeIf { it.track.id == t.id }?.let { Core.follow.value = it.copy(track = t) }
            if (trackPreview.value != null && previewTrackId == t.id) buildCheckpoints(t, keep = true)
        }
    }

    // ------------------------- ANTEPRIMA DI UNA TRACCIA -------------------------

    val trackPreview = MutableStateFlow<Int?>(null)
    val checkpoints = MutableStateFlow<List<Checkpoint>>(emptyList())
    private var previewTrackId: String? = null

    fun startTrackPreview(t: Track) {
        previewTrackId = t.id
        sheet.value = Sheet.NONE
        showTrack(t)
        buildCheckpoints(t, keep = false)
    }

    private fun buildCheckpoints(t: Track, keep: Boolean) {
        val pts = t.lls
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + Geo.dist(pts[i - 1], pts[i])
        val prof = trackProfile.value.takeIf { selectedTrack.value?.id == t.id }.orEmpty()
        fun eleAt(i: Int?, d: Double): Double? {
            i?.let { t.points.getOrNull(it)?.ele }?.let { return it }
            if (prof.size < 2) return null
            val k = prof.indexOfFirst { it.first >= d }.let { if (it <= 0) 1 else it }.coerceAtMost(prof.lastIndex)
            val (d0, e0) = prof[k - 1]; val (d1, e1) = prof[k]
            return if (d1 > d0) e0 + (e1 - e0) * ((d - d0) / (d1 - d0)).coerceIn(0.0, 1.0) else e0
        }
        fun brg(i: Int): Double {
            if (pts.size < 2) return 0.0
            val a = pts[(i - 2).coerceAtLeast(0)]; val b = pts[(i + 2).coerceAtMost(pts.lastIndex)]
            return if (Geo.dist(a, b) > 1) Geo.bearing(a, b) else 0.0
        }
        data class Raw(val ll: LL, val title: String, val emoji: String, val desc: String, val photos: List<String>, val idx: Int?, val d: Double, val wp: Int?)
        val raw = ArrayList<Raw>()
        if (pts.size >= 2) {
            raw.add(Raw(pts.first(), tr("Partenza", "Start"), "🟢", "", emptyList(), 0, 0.0, null))
            t.waypoints.forEachIndexed { wi, w ->
                var bi = 0; var bd = Double.MAX_VALUE
                for (i in pts.indices) { val dd = Geo.dist(pts[i], w.ll); if (dd < bd) { bd = dd; bi = i } }
                raw.add(Raw(w.ll, w.name, w.emoji, w.desc, w.photos, bi, cum[bi], wi))
            }
            raw.add(Raw(pts.last(), tr("Arrivo", "End"), "🏁", "", emptyList(), pts.lastIndex, cum.last(), null))
        } else {
            var d = 0.0
            t.waypoints.forEachIndexed { wi, w ->
                if (wi > 0) d += Geo.dist(t.waypoints[wi - 1].ll, w.ll)
                raw.add(Raw(w.ll, w.name, w.emoji, w.desc, w.photos, null, d, wi))
            }
        }
        val sorted = raw.sortedWith(compareBy({ it.d }, { if (it.wp == null && it.d == 0.0) -1 else 0 }))
        val list = sorted.mapIndexed { i, r ->
            val next = sorted.getOrNull(i + 1)
            val toNext = next?.let { n ->
                var up = 0.0; var dn = 0.0
                if (r.idx != null && n.idx != null && n.idx > r.idx) {
                    var prev: Double? = null
                    var j = r.idx
                    while (j <= n.idx) {
                        eleAt(j, cum[j])?.let { e -> prev?.let { p -> if (e > p) up += e - p else dn += p - e }; prev = e }
                        j += maxOf(1, (n.idx - r.idx) / 200)
                    }
                }
                tr("prossimo tra ", "next in ") + Geo.formatDist(n.d - r.d) + if (up + dn > 5) " · +${up.toInt()} / −${dn.toInt()} m" else ""
            }
            Checkpoint(r.ll, r.title, r.emoji, r.desc, r.photos, r.d, eleAt(r.idx, r.d), toNext, r.wp, r.idx?.let { brg(it) } ?: 0.0)
        }
        checkpoints.value = list
        if (list.isEmpty()) { Core.toast(tr("Nessun punto da mostrare", "Nothing to preview")); trackPreview.value = null; return }
        showCheckpoint(if (keep) (trackPreview.value ?: 0).coerceIn(0, list.lastIndex) else 0)
    }

    fun showCheckpoint(i: Int) {
        val c = checkpoints.value.getOrNull(i) ?: return
        trackPreview.value = i
        map?.setMarker(c.ll)
        map?.moveToUpper(c.ll, 16.0, c.bearing)
    }

    fun editPreviewWaypoint(wi: Int) {
        val t = Core.store.all.value.firstOrNull { it.id == previewTrackId } ?: return
        editTrackWaypoint(t, wi)
    }

    fun closeTrackPreview() {
        trackPreview.value = null
        map?.setMarker(null)
        val t = Core.store.all.value.firstOrNull { it.id == previewTrackId } ?: shownTrack.value
        if (t != null) openTrack(t)
    }

    fun planLine(): List<LL> {
        val out = ArrayList<LL>()
        for (s in planSegments.value) { if (out.isNotEmpty() && s.isNotEmpty() && out.last() == s.first()) out.addAll(s.drop(1)) else out.addAll(s) }
        if (out.isEmpty()) out.addAll(planAnchors.value)
        return out
    }

    private fun refreshPlanMap() {
        map?.setPlanned(planLine(), planAnchors.value, planSelected.value)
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
        planTrash.forEach { Core.store.deletePhoto(it) }; planTrash.clear()
        planSaved = true
        viewModelScope.launch {
            Core.store.save(t)
            Core.toast(tr("Percorso salvato", "Route saved"))
            exitPlanner()
            openTrack(t)
            showTrack(t)
        }
    }

    private var planSaved = false
    fun exitPlanner() {
        // uscita senza salvare: via le foto dei punti nuovi, restano quelle della traccia originale
        if (!planSaved) {
            val keep = planEditing.value?.waypoints?.flatMap { it.photos }?.toSet() ?: emptySet()
            planWaypoints.value.flatMap { it.photos }.filter { it !in keep }.forEach { Core.store.deletePhoto(it) }
        }
        planSaved = false; planTrash.clear()
        planSelected.value = null
        mode.value = Mode.MAP
        planAnchors.value = emptyList(); planSegments.value = emptyList(); planWaypoints.value = emptyList(); planProfile.value = emptyList()
        map?.setPlanned(emptyList(), emptyList())
        map?.setStops(emptyList())
    }

    // ------------------------------ POSIZIONE IN TEMPO REALE ------------------------------

    /** Luogo da condividere nella scheda "Condividi" (null = solo posizione). */
    val sharePlace = MutableStateFlow<Place?>(null)

    fun openShare(place: Place?) { sharePlace.value = place; sheet.value = Sheet.SHARE }

    fun startLive(minutes: Int?, untilArrival: Boolean): com.tachionx.polaris.net.LiveShare.Session? {
        if (Core.location.fix.value == null) {
            Core.toast(tr("Serve la posizione GPS per condividere", "GPS position needed to share"))
            if (!gpsEnabled.value) gpsPrompt.value = gpsPrompt.value + 1
            return null
        }
        val s = com.tachionx.polaris.net.LiveShare.start(minutes, untilArrival, settings.value.shareFast) { Core.liveSnapshot() }
        TripService.start(getApplication())
        return s
    }

    fun stopLive() {
        com.tachionx.polaris.net.LiveShare.stop()
        Core.toast(tr("Condivisione interrotta", "Sharing stopped"))
        maybeStopService()
    }

    /** Testo del messaggio con il link per seguire la posizione. */
    fun liveMessage(s: com.tachionx.polaris.net.LiveShare.Session): String {
        val f = Core.location.fix.value
        val n = Core.nav.state.value
        val name = settings.value.shareName.ifBlank { null }
        return buildString {
            append(tr("📡 ", "📡 ") + (name?.let { tr("$it ti condivide", "$it is sharing") } ?: tr("Ti condivido", "I'm sharing")) +
                tr(" la posizione in tempo reale:", " live location:") + "\n")
            append(s.link + "\n")
            if (n.active) n.stops.lastOrNull()?.let { d ->
                append(tr("🏁 Verso ", "🏁 Heading to ") + d.name + tr(", arrivo previsto alle ", ", expected arrival ") + Geo.formatClock(n.etaMillis) + "\n")
            }
            s.until?.let { append(tr("⏱ Attiva fino alle ", "⏱ Active until ") + Geo.formatClock(it) + "\n") }
            if (s.untilArrival) append(tr("⏱ Attiva fino all'arrivo\n", "⏱ Active until arrival\n"))
            f?.let { append(tr("Posizione di partenza: ", "Starting position: ") + "https://maps.google.com/?q=${it.ll}\n") }
            append(tr("Con Polaris installato: ", "With Polaris installed: ") + s.appLink)
        }
    }

    /** Apre la posizione in tempo reale di un amico (link ricevuto). */
    fun followFriend(link: String) {
        if (com.tachionx.polaris.net.LiveShare.follow(link)) {
            followUser.value = false
            Core.toast(tr("Ricevo la posizione in tempo reale…", "Receiving live location…"))
        } else Core.toast(tr("Link di condivisione non valido", "Invalid sharing link"))
    }

    fun navigateToFriend() {
        val fr = com.tachionx.polaris.net.LiveShare.friend.value ?: return
        navigateTo(Place(fr.name, "", fr.ll))
    }

    // ------------------------------ CARBURANTE ------------------------------

    fun loadFuel(here: Boolean = false) {
        if (!here) sheet.value = Sheet.FUEL
        val c = (if (here) map?.center() else (myLL ?: map?.center())) ?: return
        stationsLoading.value = true
        val fuelCat = Overpass.categories.first { it.id == "fuel" }
        poiCategory.value = fuelCat
        poiFuel.value = true
        poiJob?.cancel()
        poiJob = viewModelScope.launch {
            val fuel = settings.value.fuel
            val st = try { FuelPrices.nearby(c, fuel) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
            // le distanze sono sempre da dove sei tu, anche cercando in un'altra zona
            val me = myLL
            stations.value = if (me != null) st.map { it.copy(distanceM = Geo.dist(me, it.ll)) } else st
            if (st.isEmpty()) {
                fuelFallback.value = try { Overpass.poisAround(c, fuelCat, if (here) (map?.viewRadiusM() ?: 8000.0).toInt() else 8000) }
                    catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
            } else fuelFallback.value = emptyList()
            // sulla mappa: prezzo + marca accanto a ogni distributore
            val prices = HashMap<LL, String>()
            pois.value = if (st.isNotEmpty()) stations.value.map { s ->
                Place(s.brand.ifBlank { s.name }, s.address, s.ll, "fuel").also { pl ->
                    prices[pl.ll] = (s.priceFor(fuel)?.let { String.format(java.util.Locale.ITALY, "%.3f ", it) } ?: "") + s.brand.take(10)
                }
            } else fuelFallback.value
            map?.setPois(pois.value, "⛽") { prices[it.ll] ?: it.name }
            stationsLoading.value = false
            // inquadra te e i distributori più vicini, così chiudendo l'elenco si vedono subito sulla mappa
            if (!here && pois.value.isNotEmpty()) {
                val ref = me ?: c
                map?.fit(pois.value.sortedBy { Geo.dist(ref, it.ll) }.take(8).map { it.ll } + ref, bottomPx = 600)
            }
            if (pois.value.isEmpty()) Core.toast(tr("Nessun distributore trovato in questa zona", "No fuel stations found in this area"))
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
        selected.value = Place(tr("Il mio veicolo", "My vehicle"), "", p, "myparking")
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
