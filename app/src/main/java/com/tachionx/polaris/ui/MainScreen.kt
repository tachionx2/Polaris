package com.tachionx.polaris.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.FlowColumn
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FiberManualRecord
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.LocationSearching
import androidx.compose.material.icons.filled.MyLocation
import androidx.compose.material.icons.filled.Route
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.VolumeOff
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.testTagsAsResourceId
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.foundation.layout.offset
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.HudFlip
import com.tachionx.polaris.data.ThemeMode
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.MapLayer
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.map.MapStyles
import com.tachionx.polaris.net.Overpass
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.Sun
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class,
    androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun MainScreen(vm: MainVm) {
    val p by vm.settings.state.collectAsState()
    val fix by Core.location.fix.collectAsState()
    val nav by Core.nav.state.collectAsState()
    val mode by vm.mode.collectAsState()
    LaunchedEffect(mode) { android.util.Log.i("POLAPP", "mode=$mode") }
    val sheet by vm.sheet.collectAsState()
    val follow by vm.followUser.collectAsState()
    val headingUp by vm.headingUp.collectAsState()
    val overview by vm.overview.collectAsState()
    val road by Core.road.collectAsState()
    val over by Core.overLimit.collectAsState()
    val camAlert by Core.cameraAlert.collectAsState()
    val cameras by Core.cameras.collectAsState()
    val selfRec by Core.recorder.self.collectAsState()
    val friendRec by Core.recorder.friend.collectAsState()
    val recPts by (selfRec?.line ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.tachionx.polaris.util.LL>()) }).collectAsState()
    val friendPts by (friendRec?.line ?: remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<com.tachionx.polaris.util.LL>()) }).collectAsState()
    val recording = selfRec != null || friendRec != null
    val shownTrack by vm.shownTrack.collectAsState()
    val resumable by Core.resumable.collectAsState()
    // dettatura: dalla mappa "portami a…" (anche "aggiungi tappa…"), in navigazione aggiunge una tappa
    val dictateMain = rememberVoiceInput(tr("Dove vuoi andare?", "Where to?")) { alts -> vm.voiceSearch(alts, SearchFor.DEST, auto = true) }
    val dictateNav = rememberVoiceInput(tr("Di' la tappa da aggiungere", "Say the stop to add")) { alts -> vm.voiceSearch(alts, SearchFor.STOP, auto = true) }
    val notice by Core.notice.collectAsState()
    val crash by Core.crash.collectAsState()
    val fatigue by Core.fatigue.collectAsState()
    val trackFollow by Core.follow.collectAsState()
    val where by Core.where.collectAsState()
    val pick by vm.pick.collectAsState()
    val compassHeading by Core.compass.heading.collectAsState()
    val mapBearing by vm.mapBearing.collectAsState()
    val navNorthUp by vm.navNorthUp.collectAsState()
    val parkingSpot by vm.parkingSpot.collectAsState()
    val liveSession by com.tachionx.polaris.net.LiveShare.session.collectAsState()
    val friend by com.tachionx.polaris.net.LiveShare.friend.collectAsState()
    val followingFriend by com.tachionx.polaris.net.LiveShare.following.collectAsState()
    // Bussola attiva mentre l'app è visibile: orienta il puntatore anche da fermi / a piedi
    androidx.compose.runtime.DisposableEffect(Unit) {
        Core.compass.start()
        onDispose { Core.compass.stop() }
    }
    val headingKey = compassHeading?.let { (it / 4f).toInt() }
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val screenH = LocalConfiguration.current.screenHeightDp * density
    // Schermo in orizzontale: tutti i riquadri in una colonna stretta a sinistra, la mappa resta libera
    val land = LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE
    val sideW = minOf(360f, LocalConfiguration.current.screenWidthDp * 0.46f).dp
    var landLeftPx by remember { mutableIntStateOf(0) }
    var landBarPx by remember { mutableIntStateOf(0) }
    var landBottomPx by remember { mutableIntStateOf(0) }
    val safeStart = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Start))
    val safeEnd = Modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.End))
    val mapReady = remember { mutableStateOf(false) }

    // Tema: automatico secondo alba/tramonto, ricontrollato ogni minuto
    var minute by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(60_000); minute++ } }
    val dark = remember(p.theme, minute, fix?.ll?.lat?.toInt()) {
        when (p.theme) { ThemeMode.AUTO -> Sun.isNight(fix?.ll); ThemeMode.LIGHT -> false; ThemeMode.DARK -> true }
    }
    val pal = if (dark) Rock else Sand

    // Stile della mappa
    val ready by mapReady
    var landWideNow by remember { mutableStateOf(false) }
    LaunchedEffect(land, landLeftPx, ready, landWideNow) { vm.map?.focusLeftPx = if (land && !landWideNow) landLeftPx else 0 }
    LaunchedEffect(ready, p.layer, dark, p.seamarks) {
        if (!ready) return@LaunchedEffect
        val json = MapStyles.styleJson(p.layer, dark, p.seamarks)
        vm.map?.setStyleJson("${p.layer}-$dark-${p.seamarks}", json, pal.map)
    }

    // Puntatore e camera
    var lastRouteTrim by remember { mutableIntStateOf(-100) }
    var lastManeuver by remember { mutableIntStateOf(-2) }
    var centeredOnce by remember { mutableStateOf(false) }
    LaunchedEffect(fix, nav.snapped, ready, follow, mode, overview, headingUp, navNorthUp, headingKey) {
        val m = vm.map ?: return@LaunchedEffect
        val f = fix ?: return@LaunchedEffect
        val navOn = mode == Mode.NAV && nav.active
        val usePos = if (navOn && !nav.offRoute && nav.snapped != null) nav.snapped!! else f.ll
        // In movimento: direzione GPS/percorso. Da fermi o a piedi lenti: bussola del telefono.
        val moving = f.kmh > 6f
        val bearing = when {
            navOn && moving && nav.snappedBearing != null && !nav.offRoute -> nav.snappedBearing!!.toFloat()
            moving && f.bearing != null -> f.bearing
            else -> compassHeading ?: f.bearing
        }
        m.setPuck(usePos, bearing, f.accuracy)
        if (!centeredOnce) { centeredOnce = true; m.moveTo(f.ll, 15.5, durationMs = 0); return@LaunchedEffect }
        if (!follow || mode == Mode.PLAN || mode == Mode.PREVIEW) return@LaunchedEffect
        if (navOn && !overview) {
            var zoom = zoomForSpeed(f.kmh)
            val near = nav.distToNext < maxOf(140.0, f.kmh * 3.0)
            if (p.autoZoomTurns && near && f.kmh < p.autoZoomBelowKmh && nav.next != null) {
                zoom = if (nav.distToNext < 70) 18.7 else 18.1
            }
            val navBearing = if (navNorthUp) 0.0 else (bearing?.toDouble() ?: 0.0)
            val tilt = if (p.tilt3d && !navNorthUp) 55.0 else 0.0
            m.moveTo(usePos, zoom, navBearing, tilt, 900, topPad = if (navNorthUp) screenH * 0.15 else screenH * 0.42)
        } else if (!overview) {
            m.moveTo(usePos, null, if (headingUp) (bearing?.toDouble() ?: 0.0) else 0.0, 0.0, 700)
        }
    }
    LaunchedEffect(nav.segIndex, nav.route, ready) {
        val r = nav.route ?: return@LaunchedEffect
        if (!nav.active) return@LaunchedEffect
        if (Math.abs(nav.segIndex - lastRouteTrim) > 4 || nav.segIndex < lastRouteTrim) {
            lastRouteTrim = nav.segIndex
            vm.map?.setRoute(r, nav.segIndex)
            vm.map?.setStops(nav.stops.drop(nav.legIndex).map { it.ll })
        }
    }
    LaunchedEffect(nav.nextIndex, nav.route, ready) {
        if (nav.nextIndex != lastManeuver) {
            lastManeuver = nav.nextIndex
            vm.map?.setManeuver(nav.route, nav.next?.begin?.takeIf { nav.active })
        }
    }
    val myCams by com.tachionx.polaris.data.MyCameras.all.collectAsState()
    LaunchedEffect(cameras, p.cameraAlerts, p.camerasEverywhere, ready, where?.countryCode, myCams) {
        vm.map?.setCameras(if (p.cameraAlerts) (if (Core.camerasAllowed) cameras else emptyList()) + myCams else emptyList())
    }
    LaunchedEffect(recPts.size, selfRec, ready) { vm.map?.setRecorded(recPts) }
    LaunchedEffect(friendPts.size, friendRec, ready) { vm.map?.setFriendTrack(friendPts) }
    val myPlaces by com.tachionx.polaris.data.MyPlaces.all.collectAsState()
    LaunchedEffect(myPlaces, ready) { vm.map?.setMyPlaces(myPlaces.map { it.ll }) }
    LaunchedEffect(parkingSpot, ready) { vm.map?.setParking(parkingSpot) }
    var friendCentered by remember { mutableStateOf(false) }
    LaunchedEffect(friend, followingFriend, ready) {
        vm.map?.setFriend(if (followingFriend) friend?.ll else null)
        val fr = friend
        if (!followingFriend) friendCentered = false
        else if (fr != null && !friendCentered && fr.ll.lat != 0.0) {
            friendCentered = true
            val me = fix?.ll
            if (me != null && Geo.dist(me, fr.ll) > 150) vm.map?.fit(listOf(me, fr.ll), padPx = 180, bottomPx = 300) else vm.map?.moveTo(fr.ll, 15.5)
        }
    }
    LaunchedEffect(nav.arrived) {
        if (nav.arrived) {
            vm.onArrived()
            delay(8000)
            if (Core.nav.state.value.arrived) vm.endNav()
        }
    }
    val returnOffer by vm.returnOffer.collectAsState()
    val selectedPlace by vm.selected.collectAsState()
    val trackPrev by vm.trackPreview.collectAsState()
    val poiCat by vm.poiCategory.collectAsState()
    val poiList by vm.pois.collectAsState()
    val poiBusy by vm.poiLoading.collectAsState()
    val fuelBusy by vm.stationsLoading.collectAsState()
    val poiErr by vm.poiError.collectAsState()
    WaypointEditorHost(vm)
    // file di tragitto appena aperto: navigarlo con le tappe oppure tenerlo come traccia
    vm.routeFile.collectAsState().value?.let { rf ->
        AlertDialog(
            onDismissRequest = { vm.routeFile.value = null },
            title = { Text(tr("Tragitto condiviso", "Shared route")) },
            text = { Text(rf.shared.stops.mapIndexed { i, s -> (if (i == rf.shared.stops.lastIndex) "🏁 " else "${i + 1}. ") + s.name }.joinToString("\n")) },
            confirmButton = { androidx.compose.material3.TextButton({ vm.openSharedRoute(rf.shared) }) { Text(tr("Naviga con le tappe", "Navigate with stops")) } },
            dismissButton = { androidx.compose.material3.TextButton({ vm.importUri(rf.uri, rf.name, asTrack = true) }) { Text(tr("Salva come traccia", "Save as track")) } },
        )
    }
    val stake by vm.survey.stake.collectAsState()
    val parcel by vm.survey.parcel.collectAsState()
    val cadHint by vm.survey.cadHint.collectAsState()
    val cadBusy by vm.survey.cadBusy.collectAsState()
    // Catasto: si aggiorna quando si accende, quando cambia la base (linee chiare su satellite o tema scuro) e con l'opacità
    LaunchedEffect(ready, p.cadastre, p.layer, dark) {
        if (!ready) return@LaunchedEffect
        vm.survey.lightLines = dark || p.layer == MapLayer.SATELLITE || p.layer == MapLayer.HYBRID || p.layer == MapLayer.TRAILS
        vm.survey.onCamera(force = true)
    }
    // attività mostrate da sole: spente mentre si guida, per non affollare la mappa
    // (e nemmeno mentre sono in mostra i risultati di una ricerca: si confonderebbero con quelli)
    LaunchedEffect(ready, p.autoPois, mode, poiList.isEmpty()) { vm.map?.setAutoPois(p.autoPois && mode != Mode.NAV && mode != Mode.HUD && poiList.isEmpty()) }
    LaunchedEffect(ready, p.cadastreOpacity) { vm.map?.setCadastreOpacity(p.cadastreOpacity / 100f) }
    val pendingDests by vm.destinations.collectAsState()
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    // Indietro non chiude mai l'app perdendo il lavoro: chiude il mirino, riduce l'anteprima, poi manda l'app in secondo piano
    androidx.activity.compose.BackHandler(enabled = sheet == Sheet.NONE) {
        when {
            vm.pick.value != null -> vm.cancelPick()
            stake != null -> vm.survey.stopStake()
            parcel != null && mode == Mode.MAP -> vm.survey.closeParcel()
            mode == Mode.HUD -> vm.mode.value = if (nav.active) Mode.NAV else Mode.MAP
            mode == Mode.PREVIEW -> vm.minimizePreview()
            mode == Mode.MAP && selectedPlace != null -> vm.dismissSelected()
            else -> (activity as? com.tachionx.polaris.MainActivity)?.leave() ?: activity?.moveTaskToBack(true)
        }
    }
    // auto elettrica: cerchi dell'autonomia attorno a te (solo sulla mappa libera) e finestra della carica
    val evPlace = fix?.ll?.let { "${(it.lat * 200).toInt()},${(it.lon * 200).toInt()}" }
    LaunchedEffect(ready, p.vehicle, p.evRange, p.evSoc, p.evMinPct, p.evKwh, p.evWhKm, mode, evPlace) { if (ready) vm.drawRange() }
    if (vm.ev.dialog.collectAsState().value) EvDialog(vm)
    val pip by vm.pip.collectAsState()
    LaunchedEffect(pip) { if (pip) { vm.bottomPx.value = 0; vm.map?.focusLeftPx = 0; vm.followUser.value = true } }
    // orizzontale, mappa libera: ricerca e luoghi rapidi su una riga in alto, barra compatta in basso → la mappa resta centrata
    val landWide = land && mode == Mode.MAP && vm.pick.collectAsState().value == null && stake == null && parcel == null && trackPrev == null

    PolarisTheme(pal) {
        if (mode == Mode.HUD) {
            HudScreen(nav, fix, road?.limit, over, camAlert, compassHeading, p.hudFlip, p.knots || p.vehicle == Vehicle.BOAT,
                onExit = { vm.mode.value = if (nav.active) Mode.NAV else Mode.MAP },
                onFlip = {
                    val next = HudFlip.entries[(p.hudFlip.ordinal + 1) % HudFlip.entries.size]
                    vm.settings.update { it.copy(hudFlip = next) }
                })
            return@PolarisTheme
        }
        Box(Modifier.fillMaxSize().background(pal.bg).onGloballyPositioned { vm.rootPx.value = it.size.height }
            .semantics { testTagsAsResourceId = true }) {
            MapHost(vm, mapReady, Modifier.fillMaxSize())
            androidx.compose.runtime.SideEffect { landWideNow = landWide && !pip }
            if (pip) PipOverlay(nav, fix?.kmh ?: 0f, recording, p.knots || p.vehicle == Vehicle.BOAT) else {

            // ricerca e luoghi rapidi: in verticale dentro la colonna in alto, in orizzontale su un'unica riga larga
            val searchBar: @Composable (Modifier, Boolean) -> Unit = { m, small ->
                Row(
                    m.satin(pal, RoundedCornerShape(26.dp)).clickable { vm.openSearch(SearchFor.DEST) }
                        .padding(horizontal = if (small) 14.dp else 16.dp, vertical = if (small) 9.dp else 14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(Icons.Filled.Search, null, tint = pal.textDim)
                    Spacer(Modifier.width(10.dp))
                    Text(tr("Dove vuoi andare?", "Where to?"), color = pal.textDim, fontSize = if (small) 15.sp else 16.sp, maxLines = 1, modifier = Modifier.weight(1f))
                    MicIcon(pal.accent, size = 26.dp) { dictateMain() }
                    Spacer(Modifier.width(6.dp))
                    Text(p.vehicle.emoji, fontSize = 18.sp, modifier = Modifier.clickable {
                        val vs = Vehicle.entries
                        val nv = vs[(p.vehicle.ordinal + 1) % vs.size]
                        vm.settings.update { it.copy(vehicle = nv) }
                        Core.toast(nv.label)
                    })
                }
            }
            val quickPills: @Composable (Modifier) -> Unit = { m ->
                Row(m.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (parkingSpot != null) Pill(tr("Il mio veicolo", "My vehicle"), emoji = "🅿️") { vm.showParking() }
                    else Pill(tr("Parcheggio qui", "Park here"), emoji = "🅿️") { vm.saveParking() }
                    // con l'auto elettrica al posto dei distributori ci sono le colonnine
                    listOf(if (p.vehicle == Vehicle.ECAR) "charge" else "fuel", "cafe", "food", "parking", "super", "pharmacy", "hospital", "sight").forEach { id ->
                        Overpass.categories.firstOrNull { it.id == id }?.let { c ->
                            if (c.id == "fuel") Pill(c.label, emoji = c.emoji) { vm.loadFuel() }
                            else Pill(c.label, emoji = c.emoji) { vm.searchCategory(c) }
                        }
                    }
                }
            }
            if (land && mode == Mode.MAP) {
                // fino ai pulsanti di destra: la barra ha larghezza fissa, i luoghi rapidi scorrono nello spazio che resta
                Row(Modifier.align(Alignment.TopStart).then(safeStart).fillMaxWidth().statusBarsPadding().padding(start = 10.dp, end = 74.dp, top = 6.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    searchBar(Modifier.width(sideW - 20.dp), true)
                    Spacer(Modifier.width(10.dp))
                    quickPills(Modifier.weight(1f).clip(RoundedCornerShape(20.dp)))
                }
            }

            // ---------------- ALTO ----------------
            val topMaxDp = with(LocalDensity.current) { (vm.rootPx.collectAsState().value - landBottomPx).coerceAtLeast(0).toDp() }.coerceAtLeast(90.dp)
            Column(
                if (land) Modifier.then(safeStart).width(sideW).onGloballyPositioned { landLeftPx = (it.positionInRoot().x + it.size.width).toInt() }
                    .heightIn(max = topMaxDp).statusBarsPadding().padding(horizontal = 10.dp, vertical = 6.dp).verticalScroll(rememberScrollState())
                else Modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 12.dp, vertical = 8.dp)
            ) {
                when (mode) {
                    Mode.NAV -> {
                        ManeuverBanner(nav, compact = land)
                        nav.message?.takeIf { !nav.rerouting }?.let { msg ->
                            Text(msg, color = pal.text, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(10.dp))
                                .background(pal.surface).clickable { Core.nav.clearMessage() }.padding(horizontal = 10.dp, vertical = 5.dp))
                        }
                    }
                    Mode.MAP -> {
                        if (land) Spacer(Modifier.height(46.dp))
                        else {
                            searchBar(Modifier.fillMaxWidth(), false)
                            quickPills(Modifier.padding(top = 8.dp))
                        }
                    }
                    else -> {}
                }
                CameraBanner(camAlert, Modifier.padding(top = 8.dp))
                // Ricerca per categoria attiva: resta visibile qui finché non la chiudi (elenco, "Cerca qui" sulla zona inquadrata, ✕)
                poiCat?.takeIf { sheet == Sheet.NONE && (mode == Mode.MAP || mode == Mode.NAV) && trackPrev == null }?.let { pc ->
                    Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).padding(start = 12.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${pc.emoji} ${pc.label}" + if (poiBusy || fuelBusy) " …" else if (poiErr) " · " + tr("riprova", "retry") else " · ${poiList.size}", color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f).clickable { vm.reopenPois() }.padding(vertical = 10.dp))
                        Text(tr("Cerca qui", "Search here"), color = pal.accent, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.searchPoisHere() }.padding(horizontal = 8.dp, vertical = 10.dp))
                        if (poiErr) Text(tr("Riprova", "Retry"), color = pal.danger, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.retryPois() }.padding(horizontal = 8.dp, vertical = 10.dp)) else
                        Text(tr("Elenco", "List"), color = pal.accent, fontWeight = FontWeight.Bold, fontSize = 13.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.reopenPois() }.padding(horizontal = 8.dp, vertical = 10.dp))
                        Icon(Icons.Filled.Close, tr("Chiudi ricerca", "Close search"), tint = pal.textDim,
                            modifier = Modifier.clip(CircleShape).clickable { vm.clearPois() }.padding(8.dp))
                    }
                }
                // percorso preparato e lasciato a metà (indietro o tocco sulla mappa): si riprende da qui
                if (mode == Mode.MAP && sheet == Sheet.NONE && !nav.active && pendingDests.isNotEmpty() && returnOffer == null && trackPrev == null) {
                    Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).clickable { vm.reopenPreview() }
                        .padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("🧭", fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(pendingDests.last().name + if (pendingDests.size > 1) " · +${pendingDests.size - 1}" else "",
                            color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(tr("Apri", "Open"), color = pal.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp, modifier = Modifier.padding(8.dp))
                        Icon(Icons.Filled.Close, null, tint = pal.textDim, modifier = Modifier.clickable { vm.cancelPreview() })
                    }
                }
                // luogo scelto e scheda chiusa per sbaglio: resta qui, con Naviga a portata
                selectedPlace?.takeIf { mode == Mode.MAP && sheet == Sheet.NONE && !nav.active && pendingDests.isEmpty() && returnOffer == null && trackPrev == null && poiCat == null }?.let { sp ->
                    Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).clickable { vm.reopenSelected() }
                        .padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("📍", fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(sp.title, color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f),
                            maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        Text(tr("Naviga", "Go"), color = pal.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.navigateTo(sp) }.padding(8.dp))
                        Icon(Icons.Filled.Close, null, tint = pal.textDim, modifier = Modifier.clickable { vm.dismissSelected() })
                    }
                }
                returnOffer?.takeIf { mode == Mode.MAP && !nav.active }?.let { rt ->
                    Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("↩", fontSize = 18.sp, color = pal.accent)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tr("Torna alla partenza", "Back to start"), color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(rt.origin.name, color = pal.textDim, fontSize = 12.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                        }
                        if (rt.stops.size > 1) Text(tr("Al contrario", "Reverse"), color = pal.accent, fontSize = 13.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.planReturn(reverse = true) }.padding(6.dp))
                        Text(tr("Torna", "Go"), color = pal.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.planReturn(reverse = false) }.padding(8.dp))
                        Icon(Icons.Filled.Close, null, tint = pal.textDim, modifier = Modifier.clickable { vm.returnOffer.value = null })
                    }
                }
                resumable?.takeIf { mode == Mode.MAP && !nav.active }?.let { rs ->
                    Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("🧭", fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tr("Riprendi la navigazione", "Resume navigation"), color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text(tr("verso ", "to ") + rs.name + tr(" · funziona anche senza rete", " · works offline"), color = pal.textDim, fontSize = 12.sp, maxLines = 1)
                        }
                        Text(tr("Riprendi", "Resume"), color = pal.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.navigateSaved(rs) }.padding(8.dp))
                        Icon(Icons.Filled.Close, null, tint = pal.textDim, modifier = Modifier.clickable {
                            Core.resumable.value = null
                            Core.scope.launch(kotlinx.coroutines.Dispatchers.IO) { com.tachionx.polaris.nav.RouteStore.clearActive() }
                        })
                    }
                }
                trackFollow?.let { tf ->
                    Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("🥾", fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        Column(Modifier.weight(1f)) {
                            Text(tf.track.name, color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Text(tr("Mancano ", "Remaining ") + Geo.formatDist(tf.remainingM) + " · " + tr("scarto ", "off ") + "${tf.offM.toInt()} m",
                                color = if (tf.offM > p.offTrackMeters) pal.danger else pal.textDim, fontSize = 12.sp)
                        }
                        Icon(Icons.Filled.Close, null, tint = pal.textDim, modifier = Modifier.clickable { vm.stopFollow() })
                    }
                }
                shownTrack?.takeIf { trackFollow == null && it.points.size > 1 && it.points.first().time != null }?.let { st ->
                    val an = remember(st.id, st.points.size, st.activity) { com.tachionx.polaris.track.Analysis.of(st) }
                    if (an.kmh != null) Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).clickable { vm.openTrack(st) }
                        .padding(horizontal = 14.dp, vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(st.icon, fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("lento", "slow"), color = pal.textDim, fontSize = 11.sp)
                        Spacer(Modifier.width(6.dp))
                        Box(Modifier.width(70.dp).height(8.dp).clip(RoundedCornerShape(4.dp))
                            .background(androidx.compose.ui.graphics.Brush.horizontalGradient((0..4).map { speedColor(it / 4f) })))
                        Spacer(Modifier.width(6.dp))
                        Text(tr("veloce", "fast") + " · max ${an.stats.maxKmh.toInt()} km/h", color = pal.text, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        Icon(Icons.Filled.Close, null, tint = pal.textDim, modifier = Modifier.clickable { vm.showTrack(null) })
                    }
                }
                liveSession?.let { ls ->
                    Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).clickable { vm.openShare(null) }.padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("📡", fontSize = 16.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(tr("Posizione live", "Live location") +
                            (ls.until?.let { " · " + tr("fino alle ", "until ") + Geo.formatClock(it) } ?: if (ls.untilArrival) tr(" · fino all'arrivo", " · until arrival") else tr(" · attiva", " · on")),
                            color = pal.text, fontSize = 13.sp, modifier = Modifier.weight(1f), maxLines = 1)
                        Icon(Icons.Filled.Close, tr("Interrompi", "Stop"), tint = pal.danger, modifier = Modifier.clickable { vm.stopLive() })
                    }
                }
                if (followingFriend) {
                    val fr = friend
                    Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(12.dp).clip(CircleShape).background(Color(0xFF7B4FD6)))
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f).clickable { fr?.let { vm.followUser.value = false; vm.map?.moveTo(it.ll, 15.5) } }) {
                            if (fr == null) Text(tr("In attesa della posizione dell'amico…", "Waiting for friend's location…"), color = pal.text, fontSize = 13.sp)
                            else {
                                val ageS = (System.currentTimeMillis() - fr.time) / 1000
                                Text(fr.name + if (!fr.active) tr(" · condivisione terminata", " · sharing ended") else "", color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                val parts = ArrayList<String>()
                                fix?.let { parts.add(Geo.formatDist(Geo.dist(it.ll, fr.ll)) + tr(" da te", " from you")) }
                                fr.etaMillis?.let { e ->
                                    val mins = ((e - System.currentTimeMillis()) / 60000).coerceAtLeast(0)
                                    parts.add(tr("arriva ", "arrives ") + Geo.formatClock(e) + " ($mins min)" + (fr.destName?.let { tr(" a ", " at ") + it } ?: ""))
                                }
                                if (fr.speedKmh > 3) parts.add("${fr.speedKmh.toInt()} km/h")
                                parts.add(if (ageS < 60) tr("ora", "now") else tr("${ageS / 60} min fa", "${ageS / 60} min ago"))
                                Text(parts.joinToString(" · "), color = pal.textDim, fontSize = 12.sp, maxLines = 2)
                            }
                        }
                        if (fr != null && friendRec == null) Text("REC", color = FriendColor, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.openRecord(friend = true) }.padding(8.dp))
                        if (fr != null) Text(tr("Vai", "Go"), color = pal.accent, fontWeight = FontWeight.Bold, fontSize = 14.sp,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.navigateToFriend() }.padding(8.dp))
                        Icon(Icons.Filled.Close, tr("Smetti di seguire", "Stop following"), tint = pal.textDim,
                            modifier = Modifier.clickable { com.tachionx.polaris.net.LiveShare.unfollow() })
                    }
                }
                if ((cadHint != null || cadBusy) && p.cadastre && (mode == Mode.MAP || mode == Mode.PLAN)) {
                    Row(Modifier.padding(top = 8.dp).satin(pal, RoundedCornerShape(14.dp)).clickable { vm.open(Sheet.LAYERS) }.padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("🗺", fontSize = 14.sp)
                        Spacer(Modifier.width(8.dp))
                        Text(cadHint ?: tr("Carico il catasto…", "Loading cadastral map…"), color = pal.text, fontSize = 12.sp, maxLines = 1)
                    }
                }
                if (fatigue) {
                    Row(Modifier.padding(top = 8.dp).clip(RoundedCornerShape(14.dp)).background(pal.warn).padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically) {
                        Text("☕ " + tr("È ora di una pausa", "Time for a break"), color = Color.Black, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Text(tr("Bar vicini", "Cafés"), color = Color.Black, fontSize = 13.sp, modifier = Modifier.clickable {
                            Core.fatigue.value = false; Overpass.categories.firstOrNull { it.id == "cafe" }?.let { vm.searchCategory(it) }
                        })
                        Spacer(Modifier.width(12.dp))
                        Icon(Icons.Filled.Close, null, tint = Color.Black, modifier = Modifier.clickable { Core.fatigue.value = false })
                    }
                }
            }

            // ---------------- DESTRA ----------------
            if (mode == Mode.MAP || mode == Mode.NAV || mode == Mode.PLAN) {
                // In navigazione i pulsanti stanno tutti tra il riquadro della svolta e la riga velocità/SOS (mai nascosti dietro);
                // su schermi piccoli la colonna scorre.
                val navCol = mode == Mode.NAV
                val bs = if (navCol) 42.dp else 48.dp
                val colBottom = with(LocalDensity.current) { vm.bottomPx.collectAsState().value.toDp() }
                val sideButtons: @Composable () -> Unit = {
                    // Bussola: ago verso il Nord della mappa. Tocco = alterna "Nord in alto" / "Direzione di marcia".
                    val navOn = mode == Mode.NAV
                    val travelUp = if (navOn) !navNorthUp else headingUp
                    Box(Modifier.size(if (navCol) 44.dp else 52.dp).satin(pal, CircleShape).combinedClickable(
                        onClick = {
                            if (navOn) {
                                // ciclo: direzione di marcia 3D → direzione di marcia 2D dall'alto → Nord in alto → …
                                when {
                                    navNorthUp -> { vm.navNorthUp.value = false; vm.settings.update { it.copy(tilt3d = true) }
                                        Core.toast(tr("Direzione di marcia · 3D", "Heading up · 3D")) }
                                    p.tilt3d -> { vm.settings.update { it.copy(tilt3d = false) }
                                        Core.toast(tr("Direzione di marcia · 2D", "Heading up · 2D")) }
                                    else -> { vm.navNorthUp.value = true; Core.toast(tr("Nord in alto", "North up")) }
                                }
                            } else if (!headingUp && Math.abs(mapBearing) > 1f && !follow) {
                                vm.map?.moveTo(vm.map!!.center(), bearing = 0.0, tilt = 0.0)
                            } else {
                                vm.headingUp.value = !headingUp
                                Core.toast(if (headingUp) tr("Nord in alto", "North up") else tr("Direzione di marcia", "Heading up"))
                            }
                            vm.followUser.value = true
                        },
                        onLongClick = { vm.open(Sheet.DASH) },
                    ), contentAlignment = Alignment.Center) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.rotate(-mapBearing)) {
                            Text("▲", color = pal.danger, fontSize = 16.sp, lineHeight = 16.sp)
                            Text("▼", color = pal.textDim, fontSize = 11.sp, lineHeight = 11.sp)
                        }
                        Text(if (navOn) (if (navNorthUp) "N" else if (p.tilt3d) "3D" else "2D") else if (travelUp) "↑" else "N", color = pal.text, fontSize = 9.sp, fontWeight = FontWeight.Bold,
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 7.dp))
                    }
                    RoundBtn(Icons.Filled.Layers, tr("Mappa", "Map"), size = bs) { vm.open(Sheet.LAYERS) }
                    // Segna un punto (checkpoint con nota e foto, oppure autovelox) dove sei: sempre disponibile sulla mappa
                    if (mode == Mode.MAP) Box(Modifier.size(bs).satin(pal, CircleShape).clickable { vm.markHere() }, contentAlignment = Alignment.Center) {
                        Text("📍", fontSize = 17.sp)
                        Text("+", color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Black,
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 4.dp, end = 8.dp))
                    }
                    // apre solo la scheda: la voce parte esclusivamente dal tasto "Dimmi dove sono" dentro la scheda
                    RoundBtn(Icons.Filled.Info, tr("Informazioni", "Info"), size = bs, onLong = { vm.open(Sheet.DASH) }) { vm.open(Sheet.DASH) }
                    if (mode == Mode.NAV) RoundBtn(Icons.Filled.Mic, tr("Aggiungi tappa a voce", "Add stop by voice"), size = bs) { dictateNav() }
                    if (mode == Mode.NAV) RoundBtn(if (p.voice) Icons.Filled.VolumeUp else Icons.Filled.VolumeOff, tr("Voce", "Voice"), size = bs) {
                        vm.settings.update { it.copy(voice = !it.voice) }
                    }
                    if (mode == Mode.NAV) RoundBtn(Icons.Filled.Share, tr("Condividi posizione live", "Share live location"), size = bs,
                        tint = if (liveSession != null) pal.accent else null) { vm.openShare(null) }
                    if (mode != Mode.PLAN || !follow) {
                        // Posizione attuale: sempre disponibile; evidenziato quando la mappa ti segue
                        val following = follow && !overview
                        RoundBtn(
                            if (following) Icons.Filled.MyLocation else Icons.Filled.LocationSearching,
                            tr("La mia posizione", "My location"), size = bs,
                            tint = if (following) pal.accent else pal.text,
                        ) {
                            vm.followUser.value = true; vm.overview.value = false
                            fix?.let { f ->
                                val z = vm.map?.map?.cameraPosition?.zoom ?: 16.0
                                vm.map?.moveTo(f.ll, if (mode == Mode.NAV) null else if (z < 14.5) 16.5 else null, durationMs = 600)
                            } ?: Core.toast(tr("In attesa del segnale GPS…", "Waiting for GPS signal…"))
                        }
                    }
                }
                if (land) {
                    // in orizzontale: in alto a destra, su più colonne se non stanno in altezza, sopra la riga SOS
                    val maxH = with(LocalDensity.current) { vm.rootPx.collectAsState().value.toDp() } - 84.dp
                    FlowColumn(
                        Modifier.align(Alignment.TopEnd).then(safeEnd).statusBarsPadding().padding(end = 10.dp, top = 6.dp).heightIn(max = maxH.coerceAtLeast(120.dp)),
                        verticalArrangement = Arrangement.spacedBy(6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) { sideButtons() }
                } else Column(
                    if (navCol) Modifier.align(Alignment.CenterEnd).padding(end = 12.dp, top = 224.dp, bottom = colBottom).verticalScroll(rememberScrollState())
                    else Modifier.align(Alignment.CenterEnd).padding(end = 12.dp, top = 40.dp),
                    verticalArrangement = Arrangement.spacedBy(if (navCol) 6.dp else 10.dp),
                ) { sideButtons() }
            }

            // ---------------- BASSO ----------------
            // Mirino al centro dell'area di mappa visibile (scelta punto, pianificatore)
            val rootPx by vm.rootPx.collectAsState()
            val bottomPx by vm.bottomPx.collectAsState()
            LaunchedEffect(bottomPx, ready) { vm.map?.focusBottomPx = bottomPx }
            val focusY = ((rootPx - bottomPx).coerceAtLeast(rootPx / 3)) / 2
            if (pick != null || (mode == Mode.PLAN && stake == null)) {
                val half = with(LocalDensity.current) { (if (pick != null) 64.dp else 22.dp).roundToPx() }
                Box(Modifier.align(Alignment.TopCenter).offset { androidx.compose.ui.unit.IntOffset(if (land) landLeftPx / 2 else 0, focusY - half) }) {
                    if (pick != null) PickCrosshair() else PlanCrosshair()
                }
            }

            // in orizzontale la barra di sistema può stare di lato: qui conta solo il margine in basso
            val navBottom = if (land) Modifier.windowInsetsPadding(WindowInsets.navigationBars.only(WindowInsetsSides.Bottom)) else Modifier.navigationBarsPadding()
            val speedPart: @Composable () -> Unit = {
                SpeedWidget(fix?.kmh ?: 0f, road?.limit, road?.inferred == true, over, p.knots || p.vehicle == Vehicle.BOAT) { vm.open(Sheet.DASH) }
            }
            // in viaggio: un tocco segna il punto esatto in cui sei (nome, nota, foto); poi SOS
            val markSos: @Composable () -> Unit = {
                // in navigazione sta qui accanto a SOS; sulla mappa normale è sempre nella colonna dei pulsanti a destra
                if (mode == Mode.NAV) {
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.requiredSize(54.dp).satin(pal, CircleShape).clickable { vm.markHere() }, contentAlignment = Alignment.Center) {
                        Text("📍", fontSize = 20.sp)
                        Text("+", color = pal.accent, fontSize = 15.sp, fontWeight = FontWeight.Black,
                            modifier = Modifier.align(Alignment.TopEnd).padding(top = 5.dp, end = 9.dp))
                    }
                }
                Spacer(Modifier.width(10.dp))
                Box(
                    Modifier.requiredSize(54.dp).clip(CircleShape).background(pal.danger)
                        .combinedClickable(
                            onClick = { Core.toast(tr("Tieni premuto per l'SOS", "Long-press for SOS")) },
                            onLongClick = { Core.voice.vibrate(); vm.open(Sheet.SOS) },
                        ),
                    contentAlignment = Alignment.Center,
                ) { Text("SOS", color = Color.White, fontWeight = FontWeight.Black, fontSize = 15.sp) }
            }
            val plainBottom = pick == null && stake == null && !((trackPrev != null || parcel != null) && mode == Mode.MAP)
            val scrollIfLand = if (land) Modifier.verticalScroll(rememberScrollState()) else Modifier
            Column(
                (if (landWide) Modifier.align(Alignment.BottomStart).then(safeStart)
                else if (land) Modifier.align(Alignment.BottomStart).then(safeStart).width(sideW).statusBarsPadding()
                else Modifier.align(Alignment.BottomCenter).fillMaxWidth())
                    .onGloballyPositioned {
                        landBarPx = (it.positionInRoot().x + it.size.width).toInt()
                        // in orizzontale i riquadri stanno a sinistra: sotto la mappa non c'è niente da compensare
                        if (land) { landBottomPx = it.size.height; vm.bottomPx.value = 0 } else { landBottomPx = 0; vm.bottomPx.value = it.size.height }
                    }) {
                if (pick != null) {
                    Box(navBottom.then(scrollIfLand)) { PickPanel(vm) }
                } else if (stake != null) {
                    Box(navBottom.then(scrollIfLand)) { StakePanel(vm) }
                } else if (parcel != null && mode == Mode.MAP) {
                    Box(navBottom.then(scrollIfLand)) { ParcelPanel(vm) }
                } else if (trackPrev != null && mode == Mode.MAP) {
                    Box(navBottom) { TrackPreviewPanel(vm) }
                } else {
                if ((mode == Mode.MAP || mode == Mode.NAV) && !land) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Bottom) {
                        speedPart()
                        // le registrazioni occupano lo spazio libero senza mai schiacciare il pulsante SOS
                        Box(Modifier.weight(1f).padding(start = 8.dp), contentAlignment = Alignment.BottomEnd) {
                            Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                // auto elettrica: carica stimata (e quella all'arrivo, in viaggio)
                                if (p.vehicle == Vehicle.ECAR) EvChip(vm)
                                if (recording) RecordingChip { vm.openRecord() }
                            }
                        }
                        markSos()
                    }
                }
                when (mode) {
                    Mode.MAP -> Row(
                        (if (land) Modifier else Modifier.fillMaxWidth()).then(navBottom).padding(horizontal = if (land) 10.dp else 12.dp).padding(bottom = if (land) 6.dp else 10.dp)
                            .satin(pal, RoundedCornerShape(24.dp)).padding(vertical = if (land) 2.dp else 6.dp, horizontal = if (land) 4.dp else 0.dp),
                        horizontalArrangement = if (land) Arrangement.spacedBy(2.dp) else Arrangement.SpaceEvenly,
                    ) {
                        // in orizzontale solo le icone: la barra occupa un angolo invece di mezza larghezza
                        BarItem(Icons.Filled.Route, tr("Tracce", "Tracks"), small = land) { vm.open(Sheet.TRACKS) }
                        BarItem(Icons.Filled.FiberManualRecord, if (recording) tr("In corso", "Recording") else tr("Registra", "Record"),
                            tint = if (recording) pal.danger else null, small = land) { vm.openRecord() }
                        BarItem(Icons.Filled.Edit, tr("Disegna", "Draw"), small = land) { vm.startPlanner() }
                        BarItem(null, "Head-up", label = "HUD", small = land) { vm.mode.value = Mode.HUD }
                        BarItem(Icons.Filled.Settings, tr("Opzioni", "Settings"), small = land) { vm.open(Sheet.SETTINGS) }
                    }
                    Mode.NAV -> Box(navBottom) {
                        NavBottomBar(
                            nav,
                            onAddStop = { vm.onQuery(""); vm.open(Sheet.ADD_STOP) },
                            onSkip = { Core.nav.skipNextStop() },
                            onOverview = {
                                val o = !overview
                                vm.overview.value = o
                                if (o) nav.route?.let { r -> vm.map?.fit(r.points.drop(nav.segIndex), bottomPx = 300) }
                                else vm.followUser.value = true
                            },
                            onHud = { vm.mode.value = Mode.HUD },
                            onEnd = { vm.endNav() },
                            onDash = { vm.open(Sheet.DASH) },
                            compact = land,
                            chargeMin = if (p.vehicle == Vehicle.ECAR) vm.ev.nav.collectAsState().value?.chargeMin ?: 0 else 0,
                        )
                    }
                    Mode.PREVIEW -> Box(navBottom) { PreviewPanel(vm) }
                    Mode.PLAN -> Box(navBottom.then(scrollIfLand)) { PlannerPanel(vm) }
                    else -> {}
                }
                }
            }
            // In orizzontale: tachimetro appena a destra dei riquadri, registrazione/segna punto/SOS in basso a destra
            if (land && plainBottom && (mode == Mode.MAP || mode == Mode.NAV)) {
                val leftDp = with(LocalDensity.current) { (if (landWide) landBarPx else landLeftPx).toDp() }
                Box(Modifier.align(Alignment.BottomStart).then(navBottom).padding(start = leftDp + 8.dp, bottom = 8.dp)) { speedPart() }
                Row(Modifier.align(Alignment.BottomEnd).then(safeEnd).then(navBottom).padding(end = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.Bottom) {
                    if (p.vehicle == Vehicle.ECAR) { EvChip(vm); Spacer(Modifier.width(8.dp)) }
                    if (recording) RecordingChip { vm.openRecord() }
                    markSos()
                }
            }

            // Avvisi brevi
            AnimatedVisibility(notice != null, Modifier.align(Alignment.Center), enter = fadeIn(), exit = fadeOut()) {
                Text(notice ?: "", color = pal.text, fontSize = 14.sp, modifier = Modifier.satin(pal, RoundedCornerShape(16.dp)).padding(horizontal = 18.dp, vertical = 12.dp))
            }
            }   // fine del ramo "schermo normale" (non finestra ridotta)
        }

        // ---------------- SCHEDE ----------------
        if (sheet != Sheet.NONE && !pip) {
            val state = rememberModalBottomSheetState(skipPartiallyExpanded = sheet in listOf(Sheet.SETTINGS, Sheet.DASH, Sheet.TRACK, Sheet.SEARCH, Sheet.ADD_STOP, Sheet.RECORD, Sheet.FITNESS))
            ModalBottomSheet(
                onDismissRequest = { vm.close() }, sheetState = state,
                containerColor = pal.surfaceHi, contentColor = pal.text,
                scrimColor = Color.Black.copy(alpha = 0.25f),
            ) {
                when (sheet) {
                    Sheet.SEARCH -> SearchSheet(vm)
                    Sheet.PLACE -> PlaceSheet(vm)
                    Sheet.POIS -> PoisSheet(vm)
                    Sheet.ADD_STOP -> AddStopSheet(vm)
                    Sheet.LAYERS -> LayersSheet(vm)
                    Sheet.DASH -> DashSheet(vm)
                    Sheet.WEATHER -> WeatherSheet(vm)
                    Sheet.FUEL -> FuelSheet(vm)
                    Sheet.TRACKS -> TracksSheet(vm)
                    Sheet.TRACK -> TrackSheet(vm)
                    Sheet.OFFLINE -> OfflineSheet(vm)
                    Sheet.SETTINGS -> SettingsSheet(vm)
                    Sheet.SOS -> SosSheet(vm)
                    Sheet.SHARE -> ShareSheet(vm)
                    Sheet.RECORD -> RecordSheet(vm)
                    Sheet.FITNESS -> FitnessSheet(vm)
                    Sheet.MYPLACES -> MyPlacesSheet(vm)
                    Sheet.NONE -> {}
                }
            }
        }

        // GPS spento o permesso negato: porta direttamente alle impostazioni giuste
        val gpsOn by vm.gpsEnabled.collectAsState()
        val denied by vm.locationDenied.collectAsState()
        var gpsDismissed by remember { mutableStateOf(false) }
        if ((!gpsOn || denied) && !gpsDismissed) {
            AlertDialog(
                onDismissRequest = { gpsDismissed = true },
                title = { Text(if (denied) tr("Permesso posizione negato", "Location permission denied") else tr("GPS spento", "GPS is off"), fontWeight = FontWeight.Bold) },
                text = {
                    Text(
                        if (denied) tr("Senza il permesso di posizione Polaris non può guidarti. Apri le impostazioni dell'app › Autorizzazioni › Posizione › \"Consenti solo mentre l'app è in uso\" e \"Posizione precisa\".",
                            "Without location permission Polaris can't guide you. Open app settings › Permissions › Location › \"Allow only while using the app\" and \"Precise location\".")
                        else tr("Per navigare dalla tua posizione attiva la Geolocalizzazione del telefono. Ti porto direttamente all'impostazione.",
                            "To navigate from your position, turn on the phone's Location. I'll take you straight to the setting.")
                    )
                },
                confirmButton = {
                    TextButton({
                        gpsDismissed = true
                        if (denied) Actions.openAppSettings(ctx) else Actions.openLocationSettings(ctx)
                    }) { Text(if (denied) tr("Apri impostazioni app", "Open app settings") else tr("Attiva GPS", "Turn on GPS"), fontWeight = FontWeight.Bold) }
                },
                dismissButton = { TextButton({ gpsDismissed = true }) { Text(tr("Più tardi", "Later")) } },
            )
        }
        LaunchedEffect(gpsOn, denied) { if (gpsOn && !denied) gpsDismissed = false }
        val gpsPrompt by vm.gpsPrompt.collectAsState()
        LaunchedEffect(gpsPrompt) { if (gpsPrompt > 0) gpsDismissed = false }

        // Possibile incidente: conto alla rovescia
        val camDel by vm.cameraToRemove.collectAsState()
        camDel?.let { cam ->
            AlertDialog(onDismissRequest = { vm.cameraToRemove.value = null },
                title = { Text("📷 " + tr("Autovelox segnalato da te", "Camera you reported"), fontWeight = FontWeight.Bold) },
                text = { Text((cam.maxspeed?.let { tr("Limite $it km/h. ", "Limit $it km/h. ") } ?: "") +
                    tr("Resta salvato e ti avvisa a ogni passaggio, finché non lo togli.", "It stays saved and warns you on every pass until you remove it.")) },
                confirmButton = { TextButton({ com.tachionx.polaris.data.MyCameras.remove(cam.id); vm.cameraToRemove.value = null }) { Text(tr("Rimuovi", "Remove"), color = pal.danger) } },
                dismissButton = { TextButton({ vm.cameraToRemove.value = null }) { Text(tr("Tieni", "Keep")) } })
        }
        if (crash != null) CrashDialog(
            onCancel = { Core.crash.value = null },
            onSend = {
                Core.crash.value = null
                Actions.sosMessage(ctx, auto = true)
                Actions.dial(ctx, p.emergencyNumber)
            },
        )
    }
}

/** Segnaposto fisso al centro: la punta indica esattamente il punto che verrà scelto. */
@Composable
fun PickCrosshair(modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    androidx.compose.foundation.Canvas(modifier.size(width = 64.dp, height = 128.dp)) {
        val cx = size.width / 2f
        val cy = size.height / 2f
        val sw = 2.dp.toPx()
        // mirino: anello + tacche
        drawCircle(Color.Black.copy(alpha = 0.25f), 9.dp.toPx(), androidx.compose.ui.geometry.Offset(cx, cy + 1.dp.toPx()))
        drawCircle(Color.White, 7.dp.toPx(), androidx.compose.ui.geometry.Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(sw * 2))
        drawCircle(pal.danger, 7.dp.toPx(), androidx.compose.ui.geometry.Offset(cx, cy), style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawCircle(pal.danger, 1.8.dp.toPx(), androidx.compose.ui.geometry.Offset(cx, cy))
        for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f)) {
            drawLine(pal.danger, androidx.compose.ui.geometry.Offset(cx + dx * 11.dp.toPx(), cy + dy * 11.dp.toPx()),
                androidx.compose.ui.geometry.Offset(cx + dx * 18.dp.toPx(), cy + dy * 18.dp.toPx()), strokeWidth = sw)
        }
        // goccia sopra il mirino, con la punta sul centro
        val w = 30.dp.toPx(); val r = w / 2f; val top = cy - 50.dp.toPx(); val tip = cy - 8.dp.toPx()
        val drop = androidx.compose.ui.graphics.Path().apply {
            moveTo(cx, tip)
            cubicTo(cx - r * 0.3f, tip - 8.dp.toPx(), cx - r, top + r * 1.6f, cx - r, top + r)
            arcTo(androidx.compose.ui.geometry.Rect(cx - r, top, cx + r, top + w), 180f, 180f, false)
            cubicTo(cx + r, top + r * 1.6f, cx + r * 0.3f, tip - 8.dp.toPx(), cx, tip)
            close()
        }
        drawPath(drop, pal.route)
        drawPath(drop, Color.White, style = androidx.compose.ui.graphics.drawscope.Stroke(sw))
        drawCircle(Color.White, r * 0.38f, androidx.compose.ui.geometry.Offset(cx, top + r))
        drawLine(pal.route, androidx.compose.ui.geometry.Offset(cx, tip), androidx.compose.ui.geometry.Offset(cx, cy - 7.dp.toPx()), strokeWidth = sw)
    }
}

/** Mirino discreto del pianificatore: dove verranno aggiunti o spostati i vertici. */
@Composable
fun PlanCrosshair(modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    androidx.compose.foundation.Canvas(modifier.size(44.dp)) {
        val c = androidx.compose.ui.geometry.Offset(size.width / 2, size.height / 2)
        val sw = 2.dp.toPx()
        for ((dx, dy) in listOf(1f to 0f, -1f to 0f, 0f to 1f, 0f to -1f)) {
            drawLine(Color.White, androidx.compose.ui.geometry.Offset(c.x + dx * 6.dp.toPx(), c.y + dy * 6.dp.toPx()),
                androidx.compose.ui.geometry.Offset(c.x + dx * 18.dp.toPx(), c.y + dy * 18.dp.toPx()), strokeWidth = sw * 2.2f)
            drawLine(pal.text, androidx.compose.ui.geometry.Offset(c.x + dx * 6.dp.toPx(), c.y + dy * 6.dp.toPx()),
                androidx.compose.ui.geometry.Offset(c.x + dx * 18.dp.toPx(), c.y + dy * 18.dp.toPx()), strokeWidth = sw)
        }
        drawCircle(pal.text, 2.dp.toPx(), c)
    }
}

@Composable
fun PickPanel(vm: MainVm) {
    val pal = LocalPal.current
    val target by vm.pick.collectAsState()
    val name by vm.centerName.collectAsState()
    val c by vm.centerLL.collectAsState()
    Panel(Modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) {
        Text(
            when (target) {
                PickTarget.ORIGIN -> tr("Punto di partenza", "Start point")
                PickTarget.DEST -> tr("Destinazione", "Destination")
                PickTarget.STOP -> tr("Nuova tappa", "New stop")
                PickTarget.PARKING -> tr("Posizione del veicolo", "Vehicle position")
                else -> tr("Posizione del punto", "Point position")
            },
            color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold,
        )
        Text(tr("Trascina la mappa: il punto è sotto il mirino rosso (o tocca la mappa per centrarla).",
            "Drag the map: the point is under the red crosshair (or tap the map to center it)."), color = pal.textDim, fontSize = 12.sp)
        Text(name ?: tr("Cerco l'indirizzo…", "Looking up address…"), color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 8.dp), maxLines = 2)
        c?.let { Text("${it}  ·  ${Geo.dms(it)}", color = pal.textDim, fontSize = 11.sp) }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn(tr("Annulla", "Cancel"), Modifier.weight(1f)) { vm.cancelPick() }
            PrimaryBtn(tr("Conferma punto", "Confirm point"), Modifier.weight(1.4f)) { vm.confirmPick() }
        }
    }
}

@Composable
private fun BarItem(icon: androidx.compose.ui.graphics.vector.ImageVector?, text: String, label: String? = null, tint: Color? = null, small: Boolean = false, onClick: () -> Unit) {
    val pal = LocalPal.current
    Column(
        Modifier.clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(horizontal = if (small) 12.dp else 10.dp, vertical = if (small) 9.dp else 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (icon != null) Icon(icon, text, tint = tint ?: pal.text, modifier = Modifier.size(24.dp))
        else Text(label ?: "", color = tint ?: pal.text, fontWeight = FontWeight.Black, fontSize = 14.sp, modifier = Modifier.padding(vertical = 3.dp))
        // small = schermo in orizzontale: solo l'icona (il nome resta come descrizione per chi usa l'assistente vocale)
        if (!small) Text(text, color = pal.textDim, fontSize = 11.sp)
    }
}

/** Finestra ridotta: sopra la mappa solo l'essenziale (prossima svolta e arrivo, oppure la velocità). */
@Composable
private fun PipOverlay(nav: com.tachionx.polaris.nav.NavState, kmh: Float, recording: Boolean, knots: Boolean) {
    val pal = LocalPal.current
    Box(Modifier.fillMaxSize()) {
        if (nav.active) {
            Row(Modifier.align(Alignment.TopCenter).fillMaxWidth().padding(6.dp).clip(RoundedCornerShape(14.dp)).background(pal.surface.copy(alpha = 0.94f)).padding(6.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(10.dp)).background(pal.accent), contentAlignment = Alignment.Center) {
                    ManeuverArrow(nav.next, pal.onAccent, size = 28.dp)
                }
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text(if (nav.rerouting) "…" else Geo.formatDist(nav.distToNext), color = pal.text, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    Text(nav.next?.streets?.ifBlank { null } ?: nav.next?.instruction ?: "", color = pal.textDim, fontSize = 10.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                }
            }
            Text(Geo.formatDuration(nav.remainingS) + " · " + Geo.formatDist(nav.remainingM), color = pal.text, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1,
                modifier = Modifier.align(Alignment.BottomCenter).padding(6.dp).clip(RoundedCornerShape(10.dp)).background(pal.surface.copy(alpha = 0.94f)).padding(horizontal = 8.dp, vertical = 4.dp))
        } else {
            Row(Modifier.align(Alignment.BottomStart).padding(6.dp).clip(RoundedCornerShape(10.dp)).background(pal.surface.copy(alpha = 0.94f)).padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically) {
                if (recording) { Box(Modifier.size(8.dp).clip(CircleShape).background(pal.danger)); Spacer(Modifier.width(6.dp)) }
                Text("${(if (knots) kmh / 1.852f else kmh).toInt()}", color = pal.text, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(if (knots) " kn" else " km/h", color = pal.textDim, fontSize = 10.sp)
            }
        }
    }
}

/** Registrazioni attive: un chip per ciascuna (rosso = io, viola = amico). Tocco = scheda Registra. */
@Composable
private fun RecordingChip(onClick: () -> Unit) {
    val pal = LocalPal.current
    val self by Core.recorder.self.collectAsState()
    val friend by Core.recorder.friend.collectAsState()
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(1000) } }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp), horizontalAlignment = Alignment.End) {
        listOfNotNull(friend, self).forEach { r ->
            val live by r.live.collectAsState()
            Row(
                Modifier.satin(pal, RoundedCornerShape(50)).clickable(onClick = onClick).padding(horizontal = 12.dp, vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(if (live.paused) pal.warn else if (r.isMe) pal.danger else FriendColor))
                Spacer(Modifier.width(6.dp))
                Text((if (r.isMe) "" else (r.subject?.take(8) ?: "") + " · ") + if (live.paused) tr("Pausa", "Paused")
                    else chrono(r.activeMs(now), tenths = false) + " · " + preciseDist(live.distanceM),
                    color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun CrashDialog(onCancel: () -> Unit, onSend: () -> Unit) {
    var left by remember { mutableIntStateOf(30) }
    LaunchedEffect(Unit) {
        Core.voice.alarm()
        Core.voice.say(tr("Rilevato un possibile incidente. Se stai bene, premi Sto bene.", "Possible crash detected. If you are fine, press I'm OK."), urgent = true, force = true)
        while (left > 0) { delay(1000); left-- }
        onSend()
    }
    AlertDialog(
        onDismissRequest = {},
        title = { Text(tr("Possibile incidente", "Possible crash"), fontWeight = FontWeight.Bold) },
        text = { Text(tr("Invio SOS ai contatti e chiamata al numero di emergenza tra $left secondi.", "Sending SOS to contacts and calling emergency in $left seconds.")) },
        confirmButton = { TextButton(onSend) { Text(tr("Invia ora", "Send now"), color = Color(0xFFD32F2F)) } },
        dismissButton = { TextButton(onCancel) { Text(tr("Sto bene", "I'm OK"), fontWeight = FontWeight.Bold) } },
    )
}

@Suppress("unused")
@Composable
private fun Unused() { BoxWithConstraints {} }
