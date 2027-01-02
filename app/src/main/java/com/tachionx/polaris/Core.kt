package com.tachionx.polaris

import android.content.Context
import com.tachionx.polaris.data.Settings
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.nav.NavEngine
import com.tachionx.polaris.nav.Voice
import com.tachionx.polaris.net.Geocoder
import com.tachionx.polaris.net.Overpass
import com.tachionx.polaris.net.RoadInfo
import com.tachionx.polaris.net.SpeedCamera
import com.tachionx.polaris.net.Weather
import com.tachionx.polaris.net.WeatherNow
import com.tachionx.polaris.net.WhereAmI
import com.tachionx.polaris.track.Compass
import com.tachionx.polaris.track.CrashDetector
import com.tachionx.polaris.track.Fix
import com.tachionx.polaris.track.LocationRepo
import com.tachionx.polaris.track.Track
import com.tachionx.polaris.track.TrackStore
import com.tachionx.polaris.track.TripRecorder
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch

data class CameraAlert(val camera: SpeedCamera, val distanceM: Double, val zoneOnly: Boolean)
data class TrackFollow(val track: Track, val nearestIndex: Int, val offM: Double, val remainingM: Double, val reversed: Boolean)
data class Anchor(val ll: LL, val radiusM: Double, val alarm: Boolean = false)

/** Stato centrale dell'app, condiviso tra interfaccia e servizio in primo piano. */
object Core {
    lateinit var settings: Settings; private set
    lateinit var location: LocationRepo; private set
    lateinit var compass: Compass; private set
    lateinit var voice: Voice; private set
    lateinit var store: TrackStore; private set
    lateinit var nav: NavEngine; private set
    val recorder = TripRecorder()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)

    val cameras = MutableStateFlow<List<SpeedCamera>>(emptyList())
    val cameraAlert = MutableStateFlow<CameraAlert?>(null)
    val road = MutableStateFlow<RoadInfo?>(null)
    val where = MutableStateFlow<WhereAmI?>(null)
    val weather = MutableStateFlow<WeatherNow?>(null)
    val follow = MutableStateFlow<TrackFollow?>(null)
    val anchor = MutableStateFlow<Anchor?>(null)
    val crash = MutableStateFlow<Float?>(null)
    val notice = MutableStateFlow<String?>(null)
    val fatigue = MutableStateFlow(false)
    private val _overLimit = MutableStateFlow(false)
    val overLimit: StateFlow<Boolean> = _overLimit

    /** Paesi dove gli avvisi autovelox sono vietati per legge al conducente. */
    private val cameraBanned = setOf("CH", "DE")
    /** Paesi dove sono ammessi solo come "zone di pericolo" generiche. */
    private val cameraZoneOnly = setOf("FR")

    private var started = false
    private var lastRoadAt: LL? = null
    private var lastRoadTime = 0L
    private var lastWhereAt: LL? = null
    private var lastCamAt: LL? = null
    private var lastWeatherAt: LL? = null
    private var lastWeatherTime = 0L
    /** Autovelox già annunciati (con la loro posizione): si "dimenticano" quando ci si allontana, così al ritorno avvisano di nuovo. */
    private val spokenCameras = HashMap<Long, LL>()
    fun markCameraSpoken(c: SpeedCamera) { spokenCameras[c.id] = c.ll }
    private var lastOverBeep = 0L
    private var crashDetector: CrashDetector? = null
    private var fatigueWarnedAt = 0.0
    private var offTrackWarned = false
    private var roadJob: Job? = null

    fun init(ctx: Context) {
        if (started) return
        started = true
        settings = Settings(ctx)
        location = LocationRepo(ctx)
        compass = Compass(ctx)
        voice = Voice(ctx)
        store = TrackStore(ctx)
        nav = NavEngine(scope, { settings.value }, voice)
        scope.launch {
            store.reload()
            val n = store.recoverDrafts(emptySet())
            if (n > 0) toast(tr("Recuperata una registrazione interrotta: la trovi in Tracce", "Recovered an interrupted recording: see Tracks"))
        }
        com.tachionx.polaris.net.LiveShare.onFriendPoints = { pts -> recorder.onFriendPoints(pts) }
        com.tachionx.polaris.nav.RouteStore.init(ctx)
        com.tachionx.polaris.fitness.Steps.init(ctx)
        com.tachionx.polaris.data.MyPlaces.init(ctx)
        com.tachionx.polaris.data.MyCameras.init(ctx)
        appCtx = ctx.applicationContext
        if (settings.value.fitnessOn) com.tachionx.polaris.fitness.Steps.schedule(ctx, true)
        // contapassi in diretta solo mentre registro me stesso con il fitness attivo
        // inizio registrazione: primo valore del contapassi in diretta
        com.tachionx.polaris.fitness.Steps.onLive = { v -> recorder.self.value?.let { r -> if (r.stepBase == null) r.stepBase = v } }
        scope.launch {
            recorder.self.collect { r -> stepsLive(r != null && settings.value.fitnessOn) }
        }
        if (settings.value.fitnessOn && settings.value.fitnessLive) com.tachionx.polaris.fitness.FitnessService.start(ctx)
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { resumable.value = com.tachionx.polaris.nav.RouteStore.loadActive() }
        // salvataggio di sicurezza delle registrazioni in corso, ogni 20 s
        scope.launch {
            while (true) {
                delay(20_000)
                listOfNotNull(recorder.self.value, recorder.friend.value).forEach { r ->
                    if (r.size >= 2) withContext(kotlinx.coroutines.Dispatchers.IO) {
                        store.saveDraft(r.toTrack(recName(r), settings.value.vehicle.name))
                    }
                }
            }
        }
        scope.launch {
            settings.state.collect { p ->
                voice.enabled = p.voice
                voice.configure(p.voiceEngine, p.voiceName, p.voiceRate, p.voiceDuck)
                com.tachionx.polaris.net.FuelPrices.tankerKey = p.tankerKey
                if (p.crashDetection && crashDetector == null) {
                    crashDetector = CrashDetector(ctx) { g -> if (crash.value == null) crash.value = g }.also { it.start() }
                } else if (!p.crashDetection) {
                    crashDetector?.stop(); crashDetector = null
                }
            }
        }
        scope.launch { location.fix.filterNotNull().collect { onFix(it) } }
    }

    val country: String get() = where.value?.countryCode ?: ""
    val camerasAllowed: Boolean get() = country !in cameraBanned || settings.value.camerasEverywhere

    private var appCtx: Context? = null
    private fun stepsLive(on: Boolean) {
        val ctx = appCtx ?: return
        if (on) com.tachionx.polaris.fitness.Steps.acquire(ctx, "rec") else com.tachionx.polaris.fitness.Steps.release(ctx, "rec")
    }

    /** Navigazione interrotta (app chiusa): si può riprendere anche senza rete. */
    val resumable = MutableStateFlow<com.tachionx.polaris.nav.SavedRoute?>(null)

    /** Nome automatico di una registrazione: attività, chi, data e ora. */
    fun recName(r: com.tachionx.polaris.track.RecSession): String =
        r.sport.label + (r.subject?.let { " · $it" } ?: "") + " · " +
            java.text.SimpleDateFormat("dd/MM/yyyy HH:mm", java.util.Locale.ITALY).format(java.util.Date(r.startedAt))

    private fun onFix(f: Fix) {
        recorder.onFix(f)
        if (f.accuracy <= 40f) com.tachionx.polaris.net.LiveShare.onFix(com.tachionx.polaris.track.LivePoint(f.ll, f.time, f.speed, f.altitude, f.accuracy))
        nav.onFix(f)
        crashDetector?.lastSpeedKmh = f.kmh
        compass.setLocation(f.ll, f.altitude)
        val p = settings.value

        // Dove sono (comune) ogni ~1,5 km
        if (lastWhereAt == null || Geo.dist(lastWhereAt!!, f.ll) > 1500) {
            lastWhereAt = f.ll
            scope.launch {
                runCatching { Geocoder.reverse(f.ll) }.onSuccess { w ->
                    // senza rete il risultato offline non ha Paese/provincia: tieni quelli noti
                    val old = where.value
                    where.value = (if (w.countryCode == null && old != null) w.copy(countryCode = old.countryCode, country = old.country, region = old.region, province = w.province ?: old.province) else w)
                        .let { n -> if (n.nearestCity == null && old?.nearestCity != null) n.copy(nearestCity = old.nearestCity, nearestCityKm = old.nearestCityKm) else n }
                }
            }
        }
        // Autovelox: aggiorna le celle ogni ~5 km
        if (p.cameraAlerts && (lastCamAt == null || Geo.dist(lastCamAt!!, f.ll) > 5000)) {
            lastCamAt = f.ll
            scope.launch { runCatching { Overpass.camerasAround(f.ll) { first -> cameras.value = first } }.onSuccess { cameras.value = it } }
        }
        // Limite di velocità della strada
        val moved = lastRoadAt?.let { Geo.dist(it, f.ll) } ?: Double.MAX_VALUE
        val vehicleOnRoad = p.vehicle != Vehicle.BOAT && p.vehicle != Vehicle.FOOT
        val sinceRoad = System.currentTimeMillis() - lastRoadTime
        if (vehicleOnRoad && roadJob?.isActive != true && ((moved > 200 && sinceRoad > 6_000) || (moved > 30 && sinceRoad > 30_000) || road.value == null && sinceRoad > 10_000)) {
            lastRoadAt = f.ll
            lastRoadTime = System.currentTimeMillis()
            roadJob = scope.launch {
                runCatching { Overpass.roadAt(f.ll, f.bearing?.toDouble(), country) }.onSuccess { road.value = it }
            }
        }
        // Meteo ogni 20 min o 20 km
        if (lastWeatherAt == null || Geo.dist(lastWeatherAt!!, f.ll) > 20_000 || System.currentTimeMillis() - lastWeatherTime > 20 * 60_000) {
            lastWeatherAt = f.ll
            lastWeatherTime = System.currentTimeMillis()
            scope.launch { runCatching { Weather.now(f.ll) }.onSuccess { weather.value = it } }
        }

        checkSpeed(f)
        checkCameras(f)
        checkFatigue()
        checkFollow(f)
        checkAnchor(f)
    }

    private fun checkSpeed(f: Fix) {
        val p = settings.value
        val lim = road.value?.limit
        val over = lim != null && f.kmh > lim + p.speedTolerance && f.kmh > 15
        _overLimit.value = over
        if (over && p.speedLimitBeep && System.currentTimeMillis() - lastOverBeep > 8000) {
            lastOverBeep = System.currentTimeMillis()
            voice.beep(2)
        }
    }

    private fun checkCameras(f: Fix) {
        val p = settings.value
        if (!p.cameraAlerts) { cameraAlert.value = null; return }
        val heading = f.bearing?.toDouble()
        var best: CameraAlert? = null
        // preavviso: la distanza scelta, ma mai meno di 20 secondi di strada alla velocità attuale (in autostrada serve più spazio per rallentare)
        val warn = maxOf(p.cameraAlertMeters.toDouble(), f.kmh / 3.6 * 20.0).coerceAtMost(2500.0)
        // quelli di OpenStreetMap secondo le regole del Paese; quelli segnalati da te sempre
        val mine = com.tachionx.polaris.data.MyCameras.all.value
        for (c in (if (camerasAllowed) cameras.value else emptyList()) + mine) {
            val d = Geo.dist(f.ll, c.ll)
            if (d > warn) continue
            if (heading != null && f.kmh > 8) {
                val toCam = Geo.bearing(f.ll, c.ll)
                if (Math.abs(Geo.angleDiff(heading, toCam)) > 40 && d > 40) continue
                val dir = c.direction
                if (dir != null && Math.abs(Geo.angleDiff(heading, dir)) > 70) continue
            }
            if (best == null || d < best.distanceM) best = CameraAlert(c, d, c.id >= 0 && country in cameraZoneOnly && !p.camerasEverywhere)
        }
        cameraAlert.value = best
        best?.let { a ->
            if (spokenCameras.put(a.camera.id, a.camera.ll) == null) {
                voice.vibrate()
                val lim = a.camera.maxspeed?.let { tr(", limite $it", ", limit $it") } ?: ""
                if (a.zoneOnly) voice.say(tr("Zona di controllo", "Danger zone"), urgent = true)
                else voice.say(tr("${a.camera.kind} tra ${Geo.spokenDist(a.distanceM)}$lim", "${a.camera.kind} in ${a.distanceM.toInt()} meters$lim"), urgent = true)
            }
        }
        if (spokenCameras.isNotEmpty()) spokenCameras.entries.removeAll { Geo.dist(it.value, f.ll) > 3000 }
    }

    private fun checkFatigue() {
        val p = settings.value
        val cont = recorder.live.value.continuousDrivingS
        if (p.fatigueMinutes <= 0) return
        if (cont > p.fatigueMinutes * 60 && cont - fatigueWarnedAt > 30 * 60) {
            fatigueWarnedAt = cont
            fatigue.value = true
            voice.say(tr(
                "Guidi da ${(cont / 3600).toInt()} ore e ${((cont % 3600) / 60).toInt()} minuti. Ti consiglio una pausa.",
                "You've been driving for ${(cont / 60).toInt()} minutes. Consider taking a break."
            ))
        }
        if (cont < 60) fatigueWarnedAt = 0.0
    }

    private fun checkFollow(f: Fix) {
        val fl = follow.value ?: return
        val pts = if (fl.reversed) fl.track.lls.reversed() else fl.track.lls
        if (pts.size < 2) return
        var best = Double.MAX_VALUE
        var bi = fl.nearestIndex
        val from = (fl.nearestIndex - 30).coerceAtLeast(0)
        val to = (fl.nearestIndex + 400).coerceAtMost(pts.size - 2)
        for (i in from..to) {
            val d = Geo.pointSegment(f.ll, pts[i], pts[i + 1]).first
            if (d < best) { best = d; bi = i }
        }
        if (best > 300) { // cerca su tutta la traccia
            for (i in 0 until pts.size - 1) {
                val d = Geo.pointSegment(f.ll, pts[i], pts[i + 1]).first
                if (d < best) { best = d; bi = i }
            }
        }
        var rem = 0.0
        for (i in bi + 1 until pts.size) rem += Geo.dist(pts[i - 1], pts[i])
        follow.value = fl.copy(nearestIndex = bi, offM = best, remainingM = rem)
        val lim = settings.value.offTrackMeters
        if (best > lim && !offTrackWarned) {
            offTrackWarned = true
            voice.vibrate(longArrayOf(0, 300, 150, 300))
            voice.say(tr("Sei fuori traccia di ${best.toInt()} metri", "You are ${best.toInt()} meters off track"), urgent = true)
        } else if (best < lim * 0.6) offTrackWarned = false
    }

    private fun checkAnchor(f: Fix) {
        val a = anchor.value ?: return
        val d = Geo.dist(a.ll, f.ll)
        if (d > a.radiusM && !a.alarm) {
            anchor.value = a.copy(alarm = true)
            voice.alarm()
            voice.say(tr("Attenzione: l'ancora sta arando, sei a ${d.toInt()} metri", "Anchor alarm: you are ${d.toInt()} meters away"), urgent = true, force = true)
        }
    }

    fun startFollow(t: Track, reversed: Boolean = false) {
        offTrackWarned = false
        follow.value = TrackFollow(t, 0, 0.0, Geo.pathLength(t.lls), reversed)
        location.fix.value?.let { checkFollow(it) }
    }

    /** true mentre sta dicendo "dove sono" (il pulsante diventa "Ferma"). */
    val whereSpeaking = MutableStateFlow(false)
    private var whereJob: Job? = null
    private var nearCity: Triple<String, Double, LL>? = null

    /**
     * Dice dove ci si trova UNA volta, subito, solo quando lo si chiede: usa i dati già noti (aggiornati mentre ci si muove)
     * e al massimo attende un paio di secondi per la via. Un secondo tocco mentre parla la ferma.
     * Non ripete mai da sola: niente richieste lente in coda che parlano minuti dopo.
     */
    fun speakWhereAmI() {
        if (whereJob?.isActive == true) { stopWhereAmI(); return }
        val f = location.fix.value ?: run { voice.say(tr("Posizione GPS non ancora disponibile", "GPS position not available yet"), force = true); return }
        whereJob = scope.launch {
            whereSpeaking.value = true
            try {
                var w = where.value
                val stale = w == null || lastWhereAt?.let { Geo.dist(it, f.ll) > 400 } != false
                if (stale) {
                    val fresh = kotlinx.coroutines.withTimeoutOrNull(2500) { runCatching { Geocoder.reverse(f.ll) }.getOrNull() }
                    if (fresh != null) {
                        w = if (fresh.countryCode == null && w != null) fresh.copy(countryCode = w.countryCode, country = w.country, region = w.region, province = fresh.province ?: w.province) else fresh
                        lastWhereAt = f.ll
                    }
                }
                val city = nearCity?.takeIf { Geo.dist(it.third, f.ll) < 5000 }
                if (w != null) where.value = w.copy(nearestCity = city?.first ?: w.nearestCity, nearestCityKm = city?.second?.div(1000) ?: w.nearestCityKm)
                val parts = ArrayList<String>()
                if (w?.municipality != null) parts.add(tr("Sei a ${w.municipality}", "You are in ${w.municipality}") + (w.province?.takeIf { it != w.municipality }?.let { ", $it" } ?: ""))
                w?.road?.let { parts.add(tr("su $it", "on $it")) }
                w?.country?.let { parts.add(it) }
                if (city != null && city.first != w?.municipality) parts.add(tr("a ${(city.second / 1000).toInt()} chilometri da ${city.first}", "${(city.second / 1000).toInt()} kilometers from ${city.first}"))
                val dir = f.bearing?.toDouble() ?: compass.heading.value?.toDouble()
                dir?.let { parts.add(tr("direzione ${Geo.cardinalName(it)}", "heading ${it.toInt()} degrees")) }
                f.altitude?.let { parts.add(tr("quota ${it.toInt()} metri", "altitude ${it.toInt()} meters")) }
                val text = parts.joinToString(", ").ifBlank { tr("Posizione non disponibile", "Position not available") }
                android.util.Log.i("POLAPP", "where say stale=$stale '$text'")
                voice.say(text, urgent = true, force = true)
                // la città vicina si aggiorna in silenzio per la scheda e per la prossima richiesta: non fa mai parlare
                if (city == null) scope.launch {
                    kotlinx.coroutines.withTimeoutOrNull(20_000) { runCatching { Overpass.nearestCity(f.ll) }.getOrNull() }?.let { c ->
                        nearCity = Triple(c.first, c.second, f.ll)
                        where.value?.let { cur -> where.value = cur.copy(nearestCity = c.first, nearestCityKm = c.second / 1000) }
                    }
                }
                delay(500)
                var n = 0
                while (voice.isSpeaking && n++ < 300) delay(200)
            } finally { whereSpeaking.value = false }
        }
    }

    fun stopWhereAmI() {
        whereJob?.cancel(); whereJob = null
        android.util.Log.i("POLAPP", "where stop")
        voice.stop()
        whereSpeaking.value = false
    }

    /** Istantanea per la condivisione live: posizione, velocità e dati del viaggio in corso. */
    fun liveSnapshot(): com.tachionx.polaris.net.LivePosition? {
        val f = location.fix.value ?: return null
        val n = nav.state.value
        val dest = if (n.active) n.stops.lastOrNull() else null
        return com.tachionx.polaris.net.LivePosition(
            name = settings.value.shareName.ifBlank { tr("Un amico", "A friend") },
            ll = f.ll, speedKmh = f.kmh.toDouble(), bearing = f.bearing?.toDouble(), accuracy = f.accuracy.toDouble(),
            time = f.time,
            dest = dest?.ll, destName = dest?.name,
            etaMillis = if (n.active) n.etaMillis else null,
            remainingM = if (n.active) n.remainingM else null,
            active = !(n.arrived),
            alt = f.altitude,
        )
    }

    fun toast(msg: String) {
        notice.value = msg
        scope.launch { delay(3500); if (notice.value == msg) notice.value = null }
    }
}
