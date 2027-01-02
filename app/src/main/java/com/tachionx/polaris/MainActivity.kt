package com.tachionx.polaris

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.OpenableColumns
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.map.MapStyles
import com.tachionx.polaris.net.Geocoder
import com.tachionx.polaris.net.Place
import com.tachionx.polaris.ui.MainScreen
import com.tachionx.polaris.ui.MainVm
import com.tachionx.polaris.ui.Mode
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class MainActivity : ComponentActivity() {
    private val vm: MainVm by viewModels()

    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (res[Manifest.permission.ACCESS_FINE_LOCATION] == true || res[Manifest.permission.ACCESS_COARSE_LOCATION] == true) {
            vm.locationDenied.value = false
            Core.location.start()
            refreshGps()
        } else if (res.containsKey(Manifest.permission.ACCESS_FINE_LOCATION)) {
            vm.locationDenied.value = true
            Core.toast(tr("Senza posizione la navigazione non può funzionare", "Navigation needs location permission"))
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        MapStyles.init(filesDir)
        setContent { MainScreen(vm) }
        askPermissions()
        handleIntent(intent)

        // Schermo acceso durante navigazione/registrazione (se attivo nelle impostazioni)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(Core.nav.state, Core.recorder.recording, vm.mode, Core.settings.state) { n, r, m, p ->
                    p.keepScreenOn && (n.active || r || m == Mode.HUD || m == Mode.PLAN)
                }.collect { on ->
                    if (on) window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                    else window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
                }
            }
        }
        // Come Google Maps: durante navigazione, HUD e registrazione Polaris resta visibile e usabile sopra
        // il blocco schermo (per uscire dall'app serve comunque sbloccare il telefono). Non legato a STARTED:
        // deve valere proprio quando lo schermo si spegne e si riaccende.
        // "In attività" = si sta navigando, registrando, seguendo una traccia o raggiungendo un punto, oppure c'è l'HUD.
        val busy = combine(Core.nav.state, Core.recorder.self, Core.recorder.friend, vm.mode,
            combine(Core.follow, vm.survey.stake) { fo, st -> fo != null || st != null }) { n, s, f, m, other ->
            n.active || s != null || f != null || m == Mode.HUD || other
        }
        lifecycleScope.launch {
            combine(busy, Core.settings.state) { b, p -> p.overLockScreen && (b || p.overLockAlways) }.collect { on -> showOverLock(on) }
        }
        // Finestra ridotta (picture-in-picture): uscendo dall'app con Home o Indietro Polaris resta in un riquadro
        lifecycleScope.launch {
            combine(busy, Core.settings.state) { b, p -> p.pip == 2 || (p.pip == 1 && b) }.collect { on -> pipWanted = on; updatePip() }
        }
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                vm.mode.collect { m ->
                    val lp = window.attributes
                    lp.screenBrightness = if (m == Mode.HUD) 1f else WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
                    window.attributes = lp
                }
            }
        }
    }

    // ------------------------------ FINESTRA RIDOTTA ------------------------------

    private var pipWanted = false
    private fun pipSupported() = Build.VERSION.SDK_INT >= 26 && packageManager.hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE)

    @androidx.annotation.RequiresApi(26)
    private fun pipParams(): android.app.PictureInPictureParams {
        val b = android.app.PictureInPictureParams.Builder().setAspectRatio(android.util.Rational(4, 5))
        // da Android 12 è il sistema a ridurre la finestra da solo quando si torna alla schermata Home
        if (Build.VERSION.SDK_INT >= 31) { b.setAutoEnterEnabled(pipWanted); b.setSeamlessResizeEnabled(true) }
        return b.build()
    }

    private fun updatePip() {
        if (pipSupported()) runCatching { setPictureInPictureParams(pipParams()) }
    }

    /** Riduce Polaris a finestra. Restituisce false se non si può (o non è richiesto). */
    fun enterPip(): Boolean {
        if (!pipWanted || !pipSupported() || isInPictureInPictureMode) return false
        return runCatching { enterPictureInPictureMode(pipParams()) }.getOrDefault(false)
    }

    /** Indietro dalla mappa: finestra ridotta se prevista, altrimenti l'app va in secondo piano (non si chiude mai). */
    fun leave() { if (!enterPip()) moveTaskToBack(true) }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Home / cambio app: prima di Android 12 la finestra ridotta va chiesta qui
        if (Build.VERSION.SDK_INT < 31) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        android.util.Log.i("POLAPP", "pip=$isInPictureInPictureMode")
        vm.pip.value = isInPictureInPictureMode
    }

    private var overLock = false
    private fun showOverLock(on: Boolean) {
        if (on == overLock) return
        overLock = on
        android.util.Log.i("POLAPP", "showWhenLocked=$on")
        if (Build.VERSION.SDK_INT >= 27) setShowWhenLocked(on) else legacyShowWhenLocked(on)
    }

    @Suppress("DEPRECATION")
    private fun legacyShowWhenLocked(on: Boolean) {
        if (on) window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED)
    }

    private fun hasLocation() = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun askPermissions() {
        val req = mutableListOf<String>()
        if (!hasLocation()) { req += Manifest.permission.ACCESS_FINE_LOCATION; req += Manifest.permission.ACCESS_COARSE_LOCATION }
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) req += Manifest.permission.POST_NOTIFICATIONS
        if (req.isNotEmpty()) permissions.launch(req.toTypedArray())
        if (hasLocation()) Core.location.start()
    }

    private val providers = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: android.content.Context?, i: Intent?) = refreshGps()
    }

    /** Aggiorna lo stato del GPS; se è appena stato acceso riavvia la lettura della posizione. */
    private fun refreshGps() {
        val lm = getSystemService(LOCATION_SERVICE) as android.location.LocationManager
        val on = runCatching { androidx.core.location.LocationManagerCompat.isLocationEnabled(lm) }.getOrDefault(true)
        val wasOff = !vm.gpsEnabled.value
        vm.gpsEnabled.value = on
        if (hasLocation()) {
            vm.locationDenied.value = false
            if (on && wasOff) { Core.location.stop(); Core.location.start() }
        }
    }

    override fun onStart() {
        super.onStart()
        if (hasLocation()) Core.location.start()
        refreshGps()
        runCatching {
            ContextCompat.registerReceiver(this, providers, android.content.IntentFilter(android.location.LocationManager.PROVIDERS_CHANGED_ACTION), ContextCompat.RECEIVER_EXPORTED)
        }
    }

    override fun onResume() {
        super.onResume()
        refreshGps()
        // fitness: lettura del contapassi all'apertura (storico aggiornato al minuto mentre si guarda)
        if (Core.settings.value.fitnessOn) com.tachionx.polaris.fitness.Steps.readOnce(this)
    }

    override fun onStop() {
        super.onStop()
        runCatching { unregisterReceiver(providers) }
        // Risparmio batteria: il GPS resta acceso in background solo se serve
        val busy = Core.nav.state.value.active || Core.recorder.recording.value || Core.follow.value != null || Core.anchor.value != null ||
            com.tachionx.polaris.net.LiveShare.session.value != null
        if (!busy && !isChangingConfigurations) Core.location.stop()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    private fun handleIntent(i: Intent?) {
        i ?: return
        val data: Uri? = when (i.action) {
            Intent.ACTION_VIEW -> i.data
            Intent.ACTION_SEND -> if (Build.VERSION.SDK_INT >= 33) i.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else @Suppress("DEPRECATION") i.getParcelableExtra(Intent.EXTRA_STREAM)
            else -> null
        }
        if (i.action == Intent.ACTION_SEND && data == null) {
            // testo condiviso (es. un indirizzo, un link di mappe o un tragitto Polaris)
            i.getStringExtra(Intent.EXTRA_TEXT)?.let { text ->
                com.tachionx.polaris.ui.RouteShare.find(text)?.let { vm.openSharedRoute(it) } ?: openText(text)
            }
            return
        }
        data ?: return
        if (data.scheme == "geo") { openGeo(data); return }
        // tragitto condiviso: pagina web o polaris://route (prima degli altri collegamenti Polaris e della posizione in tempo reale)
        com.tachionx.polaris.ui.RouteShare.parse(data)?.let { vm.openSharedRoute(it); setIntent(Intent()); return }
        if (data.scheme == "polaris") { openPolaris(data); return }
        if (data.scheme == "https" && data.host == "tachionx2.github.io" && data.path.orEmpty().lowercase().startsWith("/polaris-live")) {
            vm.followFriend(data.toString()); return
        }
        if (data.scheme == "content" || data.scheme == "file") vm.importUri(data, displayName(data))
        setIntent(Intent())
    }

    /** Collegamenti polaris://… (scorciatoie, widget, automazioni). */
    private fun openPolaris(u: Uri) {
        when (u.host) {
            "navigate" -> {
                val lat = u.getQueryParameter("lat")?.toDoubleOrNull()
                val lon = u.getQueryParameter("lon")?.toDoubleOrNull()
                val q = u.getQueryParameter("q")
                if (lat != null && lon != null) vm.navigateTo(Place(u.getQueryParameter("name") ?: tr("Destinazione", "Destination"), "", LL(lat, lon)))
                else if (q != null) openText(q)
            }
            "start" -> if (vm.mode.value == Mode.PREVIEW) vm.startNav()
            "end" -> if (Core.nav.state.value.active) vm.endNav() else vm.mode.value = Mode.MAP
            "hud" -> vm.mode.value = Mode.HUD
            "plan" -> vm.startPlanner()
            "record" -> vm.toggleRecording()
            // test e scorciatoie: polaris://rec?who=friend&sport=motocross&gate=1 · polaris://lap?who=friend · polaris://recstop?who=friend
            "rec" -> {
                val sp = com.tachionx.polaris.track.Sports.of(u.getQueryParameter("sport")) ?: vm.recActivity()
                val gate = u.getQueryParameter("gate") == "1"
                if (u.getQueryParameter("who") == "friend") vm.startRecFriend(sp, gate) else vm.startRecSelf(sp, gate)
            }
            "lap" -> (if (u.getQueryParameter("who") == "friend") Core.recorder.friend.value else Core.recorder.self.value)?.let { vm.lap(it) }
            "recstop" -> (if (u.getQueryParameter("who") == "friend") Core.recorder.friend.value else Core.recorder.self.value)?.let { vm.stopRec(it) }
            // test mappe offline: polaris://offarea?r=1500 (cerchio attorno al centro mappa) · polaris://offsearch?q=…
            "offarea" -> vm.downloadArea("Test", true, u.getQueryParameter("r")?.toDoubleOrNull() ?: 1500.0, 14, resources.displayMetrics.density,
                u.getQueryParameter("lat")?.toDoubleOrNull()?.let { la -> u.getQueryParameter("lon")?.toDoubleOrNull()?.let { com.tachionx.polaris.util.LL(la, it) } })
            "offsearch" -> lifecycleScope.launch {
                val q = u.getQueryParameter("q") ?: ""
                val r = runCatching { com.tachionx.polaris.net.Geocoder.search(q, Core.location.fix.value?.ll) }
                android.util.Log.i("POLAPP", "search '$q' -> " + r.map { l -> l.take(3).joinToString(" | ") { it.name + " (" + it.detail + ")" } + " n=" + l.size }.getOrElse { "ERR " + it.message })
                val w = runCatching { com.tachionx.polaris.net.Geocoder.reverse(Core.location.fix.value?.ll ?: com.tachionx.polaris.util.LL(45.07, 7.68)) }
                android.util.Log.i("POLAPP", "reverse -> " + w.map { it.road + ", " + it.municipality }.getOrElse { "ERR " + it.message })
            }
            "fitness" -> vm.open(com.tachionx.polaris.ui.Sheet.FITNESS)
            "myplaces" -> vm.open(com.tachionx.polaris.ui.Sheet.MYPLACES)
            // test: polaris://saveplace?label=Casa&lat=…&lon=…
            "saveplace" -> u.getQueryParameter("lat")?.toDoubleOrNull()?.let { la -> u.getQueryParameter("lon")?.toDoubleOrNull()?.let { lo ->
                com.tachionx.polaris.data.MyPlaces.put(u.getQueryParameter("label") ?: "Casa", "🏠", com.tachionx.polaris.util.LL(la, lo), u.getQueryParameter("addr") ?: "") } }
            // test della dettatura (testo come se riconosciuto dal microfono)
            "dictate" -> u.getQueryParameter("q")?.let { vm.voiceSearch(listOf(it), com.tachionx.polaris.ui.SearchFor.DEST, auto = u.getQueryParameter("auto") != "0") }
            "voices" -> android.util.Log.i("POLAPP", "voices=" + Core.voice.voices().joinToString { it.second } + " engines=" + Core.voice.engines().joinToString { it.second })
            // test: lettura simulata del contapassi (gli emulatori non hanno il sensore)
            "steps" -> u.getQueryParameter("v")?.toLongOrNull()?.let { com.tachionx.polaris.fitness.Steps.onCounter(it); com.tachionx.polaris.fitness.Steps.checkGoals(this) }
            "markhere" -> vm.markHere()
            // prove: polaris://cadastre?on=1&ll=lat,lon&z=17 · polaris://parcel?ll=lat,lon[&stake=1|&draw=1] · polaris://measure?pts=lat,lon;lat,lon;… · polaris://stake?i=0 · polaris://precise
            "cadastre" -> {
                val xy = (u.getQueryParameter("ll") ?: "").split(",").mapNotNull { it.toDoubleOrNull() }
                if (xy.size == 2) { vm.followUser.value = false; vm.map?.moveTo(com.tachionx.polaris.util.LL(xy[0], xy[1]), u.getQueryParameter("z")?.toDoubleOrNull() ?: 17.0, durationMs = 0) }
                u.getQueryParameter("layer")?.let { l -> runCatching { com.tachionx.polaris.data.MapLayer.valueOf(l) }.getOrNull()?.let { ml -> vm.settings.update { it.copy(layer = ml) } } }
                u.getQueryParameter("op")?.toIntOrNull()?.let { o -> vm.settings.update { it.copy(cadastreOpacity = o) } }
                vm.settings.update { it.copy(cadastre = u.getQueryParameter("on") != "0") }
                vm.survey.onCamera(force = true)
            }
            "parcel" -> {
                val xy = (u.getQueryParameter("ll") ?: "").split(",").mapNotNull { it.toDoubleOrNull() }
                if (xy.size == 2) vm.survey.loadParcel(com.tachionx.polaris.util.LL(xy[0], xy[1])) { p ->
                    if (u.getQueryParameter("stake") == "1") vm.survey.startStake(p.outline, 0, "Particella " + p.numero)
                    if (u.getQueryParameter("draw") == "1") vm.parcelToPlanner()
                }
            }
            "measure" -> {
                val pts = (u.getQueryParameter("pts") ?: "").split(";").mapNotNull { t -> t.split(",").mapNotNull { it.toDoubleOrNull() }.takeIf { it.size == 2 }?.let { com.tachionx.polaris.util.LL(it[0], it[1]) } }
                vm.startPlanner(); vm.planSnap.value = false
                pts.forEach { vm.planTap(it) }
                if (u.getQueryParameter("close") == "1") vm.planClose()
                vm.map?.fit(pts)
                val line = vm.planLine()
                android.util.Log.i("POLAPP", "measure len=" + com.tachionx.polaris.util.Geo.pathLengthE(line) + " closed=" + com.tachionx.polaris.util.Geo.isClosed(line) + " area=" + com.tachionx.polaris.util.Geo.area(line))
            }
            "stake" -> { vm.planSelect(u.getQueryParameter("i")?.toIntOrNull() ?: 0); vm.planStake() }
            "precise" -> vm.survey.togglePrecise()
            "stakenext" -> vm.survey.stakeStep(1)
            "stakeend" -> vm.survey.stopStake()
            // prova: apre la scheda del primo luogo "automatico" visibile e registra quanti ce ne sono, per tipo
            "autopoitest" -> vm.map?.let { m ->
                val (w, h) = m.viewSize()
                val fs = m.map.queryRenderedFeatures(android.graphics.RectF(0f, 0f, w.toFloat(), h.toFloat()), "auto-poi-main", "auto-poi", "auto-poi-other")
                android.util.Log.i("POLAPP", "autopois debug " + m.autoPoiDebug())
                android.util.Log.i("POLAPP", "autopois visible=" + fs.size)
                m.autoPoiAt(android.graphics.PointF(w / 2f, h / 2f))?.let { vm.showPlace(it) }
                    ?: fs.firstOrNull()?.let { f -> (f.geometry() as? org.maplibre.geojson.Point)?.let { g -> m.autoPoiAt(m.map.projection.toScreenLocation(org.maplibre.android.geometry.LatLng(g.latitude(), g.longitude()))) } }?.let { vm.showPlace(it) }
            }
            // prove: finestra ridotta a comando, e opzioni blocco schermo / finestra
            "pip" -> { android.util.Log.i("POLAPP", "pip request wanted=$pipWanted supported=${pipSupported()} -> " + enterPip()) }
            "lockopt" -> vm.settings.update { it.copy(overLockAlways = u.getQueryParameter("always") == "1", pip = u.getQueryParameter("pip")?.toIntOrNull() ?: it.pip) }
            // prove: testo e file del tragitto in preparazione, e riapertura del file appena scritto
            "routesharetest" -> {
                android.util.Log.i("POLAPP", "routeshare text: " + (vm.routeShareText()?.replace("\n", " ⏎ ") ?: "null"))
                val f = vm.routeShareFile("gpx"); val k = vm.routeShareFile("kml")
                android.util.Log.i("POLAPP", "routeshare files gpx=${f?.length()} kml=${k?.length()} back=" +
                    (f?.readText()?.let { com.tachionx.polaris.ui.RouteShare.find(it) }?.let { "${it.origin?.name}|" + it.stops.joinToString("|") { s -> s.name + "@" + s.ll } } ?: "null"))
                if (u.getQueryParameter("open") == "1" && f != null) { vm.endNav(); vm.mode.value = Mode.MAP; vm.importUri(Uri.fromFile(f), f.name) }
            }
            "planexit" -> vm.exitPlanner()
            "parcelclose" -> vm.survey.closeParcel()
            "fueltest" -> lifecycleScope.launch {
                val xy = (u.getQueryParameter("ll") ?: "").split(",").mapNotNull { it.toDoubleOrNull() }
                val c = com.tachionx.polaris.util.LL(xy.getOrElse(0) { 0.0 }, xy.getOrElse(1) { 0.0 })
                val r = runCatching { com.tachionx.polaris.net.FuelPrices.nearby(c, com.tachionx.polaris.data.Fuel.DIESEL) }
                android.util.Log.i("POLAPP", "fueltest ${c.lat},${c.lon} -> " + (r.exceptionOrNull()?.toString()?.take(120)
                    ?: r.getOrNull()?.take(2)?.joinToString(" | ") { "${it.brand}/${it.name} ${it.address} ${it.prices} ${it.distanceM.toInt()}m" }))
            }
            "plansel" -> vm.planSelect(u.getQueryParameter("i")?.toIntOrNull())
            "plansnap" -> vm.planSnap.value = true
            "planwp" -> vm.planVertexWaypoint()
            "camahead" -> Core.nav.state.value.let { s -> s.route?.let { r ->
                // prova: autovelox dell'utente 700 m più avanti lungo il percorso
                val d = r.cum.getOrElse(s.segIndex) { 0.0 } + 700
                val i = r.cum.indexOfFirst { it >= d }.takeIf { it >= 0 } ?: r.points.lastIndex
                vm.reportCamera(r.points[i])
                android.util.Log.i("POLAPP", "camahead at $i mine=${com.tachionx.polaris.data.MyCameras.all.value.size}")
            } }
            "nomaneuver" -> com.tachionx.polaris.map.testNoRotate = true
            "simnav" -> vm.simNav(u.getQueryParameter("kmh")?.toDoubleOrNull() ?: 50.0)
            "osrm" -> { com.tachionx.polaris.net.Router.testSkipPrimary = u.getQueryParameter("on") != "0"; if (vm.destinations.value.isNotEmpty()) vm.planRoute() }
            "kmztest" -> vm.kmzSelfTest()
            // --- auto elettrica (prove) ---
            "ev" -> {
                val model = u.getQueryParameter("model")?.let { q -> com.tachionx.polaris.ev.EvModels.all.firstOrNull { it.name.contains(q, true) } }
                vm.settings.update { p0 ->
                    var p = model?.apply(p0) ?: p0
                    u.getQueryParameter("on")?.let { p = p.copy(vehicle = if (it == "1") com.tachionx.polaris.data.Vehicle.ECAR else com.tachionx.polaris.data.Vehicle.CAR) }
                    u.getQueryParameter("soc")?.toIntOrNull()?.let { p = p.copy(evSoc = it.coerceIn(1, 100)) }
                    u.getQueryParameter("min")?.toIntOrNull()?.let { p = p.copy(evMinPct = it.coerceIn(5, 40)) }
                    u.getQueryParameter("max")?.toIntOrNull()?.let { p = p.copy(evMaxPct = it.coerceIn(60, 100)) }
                    u.getQueryParameter("range")?.let { p = p.copy(evRange = it == "1") }
                    p
                }
                android.util.Log.i("POLAPP", "ev set: " + vm.settings.value.let { "${it.vehicle} ${it.evModel} ${it.evKwh}kWh ${it.evWhKm}Wh/km dc=${it.evDcKw} plugs=${it.evPlugs} soc=${it.evSoc}" })
            }
            "evselftest" -> { com.tachionx.polaris.ev.Chargers.testLog = true; android.util.Log.i("POLAPP", "evselftest " + runCatching { com.tachionx.polaris.ev.Planner.selfTest() }.getOrElse { "ERROR $it" }) }
            "evplan" -> vm.ev.choose(com.tachionx.polaris.ev.PlanKind.of(u.getQueryParameter("k") ?: ""))
            "evsoc" -> u.getQueryParameter("v")?.toIntOrNull()?.let { vm.ev.setSoc(it) }
            "evdialog" -> vm.ev.dialog.value = u.getQueryParameter("on") != "0"
            "europetest" -> lifecycleScope.launch {
                val ll = u.getQueryParameter("ll")?.split(',')?.mapNotNull { it.toDoubleOrNull() }?.takeIf { it.size == 2 }?.let { LL(it[0], it[1]) } ?: vm.myLL ?: LL(45.07, 7.69)
                val t0 = System.currentTimeMillis()
                val idx = com.tachionx.polaris.net.EuropeData.index()
                val cams = runCatching { com.tachionx.polaris.net.EuropeData.cameras(ll) }.getOrNull()
                val all = runCatching { com.tachionx.polaris.net.Overpass.camerasAround(ll) }.getOrNull()
                val fast = runCatching { com.tachionx.polaris.net.EuropeData.fastChargers(ll.lat - 1, ll.lon - 1, ll.lat + 1, ll.lon + 1) }.getOrNull()
                val near = runCatching { com.tachionx.polaris.ev.Chargers.around(ll, 5000, "") }.getOrNull()
                android.util.Log.i("POLAPP", "europetest at $ll index=${idx?.date} camCells=${idx?.cam?.size} evCells=${idx?.ev?.size} archiveCams=${cams?.size} mergedCams=${all?.size} " +
                    "fast2deg=${fast?.size} chargers5km=${near?.size} withPlugs=${near?.count { !it.unknown }} ms=${System.currentTimeMillis() - t0} shown=${Core.cameras.value.size}")
            }
            "evremove" -> vm.removeDestination(u.getQueryParameter("i")?.toIntOrNull() ?: 0)
            "evreplan" -> vm.ev.replan(u.getQueryParameter("skip") == "1")
            "evstate" -> android.util.Log.i("POLAPP", "evstate card=" + vm.ev.card.value?.let { c -> "busy=${c.busy} arr=${c.arrive} low=${c.low} manual=${c.manual} chosen=${c.chosen} opts=${c.options.size} kwh=${c.kwh.toInt()} stops=" +
                c.stops.joinToString { "${it.name.take(18)}:${it.arrive}>${it.depart}/${it.minutes}m/${it.kw.toInt()}kW" } } +
                " nav=" + vm.ev.nav.value + " dests=" + vm.destinations.value.joinToString { it.emoji + it.name.take(14) } +
                " navstops=" + Core.nav.state.value.let { s -> s.stops.drop(s.legIndex).joinToString { it.emoji + it.name.take(14) } })
            "recsheet" -> vm.openRecord(u.getQueryParameter("who") == "friend")
            "where" -> Core.speakWhereAmI()
            "live" -> vm.followFriend(u.toString())
            "share" -> {
                if (u.getQueryParameter("fast") == "1") vm.settings.update { it.copy(shareFast = true) }
                vm.startLive(u.getQueryParameter("min")?.toIntOrNull(), false)?.let {
                    android.util.Log.i("POLAPP", "live link=${it.link}")
                    vm.openShare(null)
                }
            }
            "place" -> {
                val lat = u.getQueryParameter("lat")?.toDoubleOrNull()
                val lon = u.getQueryParameter("lon")?.toDoubleOrNull()
                if (lat != null && lon != null) vm.showPlace(Place(u.getQueryParameter("name") ?: tr("Punto", "Point"), "", LL(lat, lon)))
            }
            "zoom" -> u.getQueryParameter("z")?.toDoubleOrNull()?.let { z ->
                vm.map?.let { m -> m.moveTo(m.center(), z, durationMs = 0) }
            }
            "parking" -> if (u.getQueryParameter("save") == "1") vm.saveParking() else vm.showParking()
            "sos" -> vm.open(com.tachionx.polaris.ui.Sheet.SOS)
            "theme" -> {
                val d = u.getQueryParameter("dark")
                Core.settings.update { it.copy(theme = when (d) { "1" -> com.tachionx.polaris.data.ThemeMode.DARK; "0" -> com.tachionx.polaris.data.ThemeMode.LIGHT; else -> com.tachionx.polaris.data.ThemeMode.AUTO }) }
            }
            "sheet" -> runCatching { com.tachionx.polaris.ui.Sheet.valueOf(u.getQueryParameter("name") ?: "") }.getOrNull()?.let { s ->
                when (s) {
                    com.tachionx.polaris.ui.Sheet.FUEL -> vm.loadFuel()
                    com.tachionx.polaris.ui.Sheet.SEARCH -> vm.openSearch(com.tachionx.polaris.ui.SearchFor.DEST)
                    else -> vm.open(s)
                }
            }
        }
    }

    private fun openGeo(u: Uri) {
        val ssp = u.schemeSpecificPart ?: return
        val coords = ssp.substringBefore('?')
        val q = u.getQueryParameter("q")
        val ll = Geocoder.parseCoordinates(coords)?.takeIf { it.lat != 0.0 || it.lon != 0.0 }
            ?: q?.let { Geocoder.parseCoordinates(it.substringBefore('(')) }
        if (ll != null) vm.showPlace(Place(q?.substringAfter('(', "")?.removeSuffix(")")?.ifBlank { null } ?: tr("Punto condiviso", "Shared point"), ll.toString(), ll))
        else if (q != null) openText(q)
    }

    private fun openText(text: String) {
        Regex("""(-?\d{1,2}\.\d+)\s*,\s*(-?\d{1,3}\.\d+)""").find(text)?.let { m ->
            val ll = LL(m.groupValues[1].toDouble(), m.groupValues[2].toDouble())
            vm.showPlace(Place(tr("Punto condiviso", "Shared point"), ll.toString(), ll))
            return
        }
        val q = text.lines().firstOrNull { it.isNotBlank() }?.take(120) ?: return
        vm.openSearch(com.tachionx.polaris.ui.SearchFor.DEST)
        vm.onQuery(q)
    }
}
