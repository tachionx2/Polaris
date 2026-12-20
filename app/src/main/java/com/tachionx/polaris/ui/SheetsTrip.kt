package com.tachionx.polaris.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.Fuel
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.map.MapStyles
import com.tachionx.polaris.map.OfflineMaps
import com.tachionx.polaris.net.Place
import com.tachionx.polaris.net.Weather
import com.tachionx.polaris.track.TrackKind
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.Sun
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private fun f1(v: Double) = String.format(Locale.ITALY, "%.1f", v)
private fun f0(v: Double) = "${v.toInt()}"

@Composable
fun DashSheet(vm: MainVm) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val fix by Core.location.fix.collectAsState()
    val heading by Core.compass.heading.collectAsState()
    val live by Core.recorder.live.collectAsState()
    val rec by Core.recorder.recording.collectAsState()
    val where by Core.where.collectAsState()
    val wx by Core.weather.collectAsState()
    val road by Core.road.collectAsState()
    val p by vm.settings.state.collectAsState()
    val anchor by Core.anchor.collectAsState()
    var tick by remember { mutableStateOf(0) }
    LaunchedEffect(Unit) { Core.compass.start(); while (true) { delay(1000); tick++ } }
    androidx.compose.runtime.DisposableEffect(Unit) { onDispose { Core.compass.stop() } }
    val knots = p.knots || p.vehicle == Vehicle.BOAT
    fun sp(kmh: Double) = if (knots) "${f1(kmh / 1.852)} kn" else "${f0(kmh)} km/h"

    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                val v = (fix?.kmh ?: 0f).toDouble()
                Text(if (knots) f1(v / 1.852) else f0(v), color = pal.text, fontSize = 64.sp, fontWeight = FontWeight.Bold, style = Num)
                Text(if (knots) tr("nodi", "knots") else "km/h", color = pal.textDim, fontSize = 13.sp)
                road?.let { r ->
                    Text(listOfNotNull(r.ref, r.name).joinToString(" · ").ifBlank { r.highway ?: "" }, color = pal.textDim, fontSize = 13.sp, maxLines = 1)
                    r.limit?.let { Text(tr("Limite ", "Limit ") + "$it km/h" + if (r.inferred) tr(" (stimato)", " (estimated)") else "", color = pal.text, fontSize = 13.sp) }
                    r.surface?.let { Text(tr("Fondo: ", "Surface: ") + it, color = pal.textDim, fontSize = 12.sp) }
                }
            }
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val h = heading ?: fix?.bearing
                CompassRose(h, size = 120.dp)
                Text(h?.let { "${Geo.cardinal(it.toDouble())} ${it.toInt()}°" } ?: "—", color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            }
        }

        SectionTitle(tr("Dove sono", "Where am I"))
        Text(where?.municipality ?: tr("Comune in caricamento…", "Locating…"), color = pal.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
        Text(listOfNotNull(where?.road, where?.province, where?.region, where?.country).joinToString(" · "), color = pal.textDim, fontSize = 13.sp)
        where?.nearestCity?.let { Text(tr("Città vicina: ", "Nearest city: ") + "$it (${f0(where?.nearestCityKm ?: 0.0)} km)", color = pal.textDim, fontSize = 13.sp) }
        fix?.let { f ->
            Text(Geo.dms(f.ll), color = pal.text, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp).clickable { Actions.copy(ctx, f.ll.toString()) })
            Text("UTM ${Geo.utm(f.ll)}", color = pal.textDim, fontSize = 12.sp)
            Text("${f.ll}  ±${f.accuracy.toInt()} m", color = pal.textDim, fontSize = 12.sp)
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(tr("Dimmi dove sono", "Tell me where I am"), emoji = "🔊") { Core.speakWhereAmI() }
            Pill(tr("Condividi", "Share"), emoji = "📤") { Actions.sharePosition(ctx) }
        }

        SectionTitle(tr("Viaggio", "Trip"))
        StatRow {
            Stat(tr("Distanza", "Distance"), Geo.formatDist(live.distanceM), Modifier.weight(1f))
            Stat(tr("Tempo", "Time"), Geo.formatDuration(live.elapsedS), Modifier.weight(1f))
            Stat(tr("In moto", "Moving"), Geo.formatDuration(live.movingS), Modifier.weight(1f))
        }
        StatRow {
            Stat(tr("Max", "Max"), sp(live.maxKmh), Modifier.weight(1f))
            Stat(tr("Media", "Avg"), sp(live.avgMovingKmh), Modifier.weight(1f))
            Stat(tr("Min", "Min"), sp(live.minMovingKmh), Modifier.weight(1f))
        }
        StatRow {
            Stat(tr("Quota", "Altitude"), fix?.altitude?.let { "${it.toInt()} m" } ?: "—", Modifier.weight(1f))
            Stat("Min / Max", if (live.eleMin != null) "${live.eleMin!!.toInt()} / ${live.eleMax!!.toInt()} m" else "—", Modifier.weight(1f))
            Stat(tr("Media", "Avg"), live.eleAvg?.let { "${it.toInt()} m" } ?: "—", Modifier.weight(1f))
        }
        StatRow {
            Stat(tr("Salita", "Ascent"), "+${live.ascent.toInt()} m", Modifier.weight(1f))
            Stat(tr("Discesa", "Descent"), "−${live.descent.toInt()} m", Modifier.weight(1f))
            Stat(tr("Frenate brusche", "Hard brakes"), "${live.hardBrakes}", Modifier.weight(1f))
        }
        if (p.vehicle in listOf(Vehicle.CAR, Vehicle.MOTO, Vehicle.OFFROAD, Vehicle.BOAT)) {
            val units = live.distanceM / 1000 * p.consumption / 100
            StatRow {
                Stat(tr("Consumo stimato", "Est. consumption"), "${f1(units)} ${if (p.fuel == Fuel.ELETTRICO) "kWh" else if (p.fuel == Fuel.METANO) "kg" else "l"}", Modifier.weight(1f))
                Stat(tr("Costo", "Cost"), "€ ${f1(units * p.fuelPrice)}", Modifier.weight(1f))
                Stat(tr("Media", "Rate"), "${f1(p.consumption.toDouble())}/100km", Modifier.weight(1f))
            }
        }
        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(if (rec) tr("Ferma e salva", "Stop & save") else tr("Registra percorso", "Record track"), selected = rec, emoji = "⏺️") { vm.toggleRecording() }
            Pill(tr("Azzera", "Reset"), emoji = "↺") { Core.recorder.reset() }
            Pill(tr("Segna parcheggio", "Mark parking"), emoji = "🅿️") { vm.saveParking() }
            if (p.vehicle == Vehicle.BOAT || p.seamarks) Pill(if (anchor != null) tr("Togli ancora", "Anchor off") else tr("Allarme ancora", "Anchor alarm"), selected = anchor != null, emoji = "⚓") { vm.toggleAnchor() }
        }

        SectionTitle(tr("Meteo e strada", "Weather & road"))
        wx?.let { w ->
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable { vm.open(Sheet.WEATHER) }) {
                Text(w.emoji, fontSize = 34.sp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text("${w.tempC.toInt()}°C · ${w.description}", color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
                    Text(tr("Vento ", "Wind ") + "${w.windKmh.toInt()} km/h ${Geo.cardinal(w.windDir)} · " + tr("raffiche ", "gusts ") + "${w.gustKmh.toInt()}", color = pal.textDim, fontSize = 12.sp)
                    Text(w.roadCondition, color = pal.text, fontSize = 13.sp)
                }
                Text("›", color = pal.textDim, fontSize = 24.sp)
            }
        } ?: Text(tr("Meteo in caricamento…", "Loading weather…"), color = pal.textDim, fontSize = 13.sp)
        fix?.let { f ->
            val st = Sun.times(f.ll)
            val now = System.currentTimeMillis()
            val txt = buildString {
                st.sunrise?.let { append("🌅 ${Geo.formatClock(it)}   ") }
                st.sunset?.let {
                    append("🌇 ${Geo.formatClock(it)}")
                    if (it > now) append(tr("  · luce ancora per ", "  · daylight left ") + Geo.formatDuration((it - now) / 1000.0))
                }
            }
            Text(txt, color = pal.textDim, fontSize = 13.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
}

@Composable
fun WeatherSheet(vm: MainVm) {
    val pal = LocalPal.current
    val wx by Core.weather.collectAsState()
    val marine by vm.marine.collectAsState()
    val p by vm.settings.state.collectAsState()
    LaunchedEffect(Unit) { vm.refreshWeather(); if (p.vehicle == Vehicle.BOAT || p.seamarks) vm.loadMarine() }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
        val w = wx ?: run { CircularProgressIndicator(); return@Column }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(w.emoji, fontSize = 48.sp)
            Spacer(Modifier.width(12.dp))
            Column {
                Text("${w.tempC.toInt()}°C", color = pal.text, fontSize = 36.sp, fontWeight = FontWeight.Bold, style = Num)
                Text(w.description, color = pal.textDim, fontSize = 14.sp)
            }
        }
        Text(w.roadCondition, color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
        StatRow {
            Stat(tr("Vento", "Wind"), "${w.windKmh.toInt()} km/h ${Geo.cardinal(w.windDir)}", Modifier.weight(1f))
            Stat(tr("Raffiche", "Gusts"), "${w.gustKmh.toInt()} km/h", Modifier.weight(1f))
            Stat(tr("Umidità", "Humidity"), "${w.humidity.toInt()}%", Modifier.weight(1f))
        }
        StatRow {
            Stat(tr("Pioggia", "Rain"), "${f1(w.precipMm)} mm", Modifier.weight(1f))
            Stat(tr("Visibilità", "Visibility"), w.visibilityM?.let { Geo.formatDist(it) } ?: "—", Modifier.weight(1f))
            Spacer(Modifier.weight(1f))
        }
        marine?.let { m ->
            SectionTitle(tr("Mare", "Sea"))
            StatRow {
                Stat(tr("Onde", "Waves"), m.waveM?.let { "${f1(it)} m" } ?: "—", Modifier.weight(1f))
                Stat(tr("Periodo", "Period"), m.wavePeriod?.let { "${f1(it)} s" } ?: "—", Modifier.weight(1f))
                Stat(tr("Da", "From"), m.waveDir?.let { Geo.cardinal(it) } ?: "—", Modifier.weight(1f))
            }
            StatRow {
                Stat(tr("Onda lunga", "Swell"), m.swellM?.let { "${f1(it)} m" } ?: "—", Modifier.weight(1f))
                Stat(tr("Acqua", "Water"), m.seaTempC?.let { "${f1(it)}°C" } ?: "—", Modifier.weight(1f))
                Spacer(Modifier.weight(1f))
            }
        }
        SectionTitle(tr("Prossime ore", "Next hours"))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            w.hourly.forEach { h ->
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(h.time, color = pal.textDim, fontSize = 12.sp)
                    Text(Weather.emoji(h.code), fontSize = 22.sp)
                    Text("${h.tempC.toInt()}°", color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("${h.precipProb}%", color = pal.textDim, fontSize = 11.sp)
                }
            }
        }
        SectionTitle(tr("Prossimi giorni", "Next days"))
        w.daily.forEach { d ->
            Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(d.date.substring(5).replace('-', '/'), color = pal.textDim, fontSize = 13.sp, modifier = Modifier.width(56.dp))
                Text(Weather.emoji(d.code), fontSize = 20.sp, modifier = Modifier.width(36.dp))
                Text(Weather.describe(d.code), color = pal.text, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text("${d.min.toInt()}° / ${d.max.toInt()}°", color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        Text(tr("Dati Open-Meteo", "Data: Open-Meteo"), color = pal.textDim, fontSize = 10.sp, modifier = Modifier.padding(top = 10.dp))
    }
}

@Composable
fun FuelSheet(vm: MainVm) {
    val pal = LocalPal.current
    val st by vm.stations.collectAsState()
    val fb by vm.fuelFallback.collectAsState()
    val loading by vm.stationsLoading.collectAsState()
    val p by vm.settings.state.collectAsState()
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("⛽ " + tr("Distributori vicini", "Nearby fuel"), color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Fuel.entries.filter { it != Fuel.ELETTRICO }.forEach { f -> Pill(f.label, selected = p.fuel == f) { vm.settings.update { it.copy(fuel = f) }; vm.loadFuel() } }
        }
        if (loading && st.isEmpty()) Text(tr("Scarico i prezzi ufficiali del giorno (MIMIT)…", "Downloading today's official prices (MIMIT)…"), color = pal.textDim, fontSize = 12.sp)
        LazyColumn(Modifier.heightIn(max = 460.dp)) {
            items(st) { s ->
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { vm.showPlace(Place(s.name, s.address, s.ll, "fuel")) }.padding(vertical = 9.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(s.brand.ifBlank { s.name }, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${s.address} · ${Geo.formatDist(s.distanceM)}", color = pal.textDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    Text(s.priceFor(p.fuel)?.let { String.format(Locale.ITALY, "€ %.3f", it) } ?: "—", color = pal.accent, fontSize = 17.sp, fontWeight = FontWeight.Bold, style = Num)
                }
            }
            if (st.isEmpty() && !loading) {
                item { Text(tr("Prezzi disponibili solo in Italia. Distributori OSM nella zona:", "Prices available only in Italy. OSM stations nearby:"), color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(vertical = 6.dp)) }
                items(fb) { pl -> PlaceRow(pl, vm.myLL) { vm.showPlace(pl) } }
            }
        }
        if (st.isNotEmpty()) Text(tr("Prezzi self-service comunicati al MIMIT (Osservaprezzi carburanti)", "Self-service prices reported to MIMIT (Italy)"), color = pal.textDim, fontSize = 10.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

@Composable
fun TracksSheet(vm: MainVm) {
    val pal = LocalPal.current
    val all by Core.store.all.collectAsState()
    var filter by remember { mutableStateOf<TrackKind?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> if (uri != null) vm.importUri(uri, null) }
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 20.dp)) {
        Text(tr("Tracce e itinerari", "Tracks & itineraries"), color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(tr("Tutte", "All"), selected = filter == null) { filter = null }
            TrackKind.entries.forEach { k -> Pill(k.label, selected = filter == k, emoji = k.emoji) { filter = k } }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryBtn(tr("Nuovo percorso", "New route"), Modifier.weight(1f)) { vm.startPlanner() }
            SecondaryBtn(tr("Importa file", "Import file"), Modifier.weight(1f)) { picker.launch(arrayOf("*/*")) }
        }
        val list = all.filter { filter == null || it.kind == filter }
        LazyColumn(Modifier.heightIn(max = 460.dp).padding(top = 8.dp)) {
            items(list, key = { it.id }) { t ->
                val st = remember(t.id, t.points.size) { t.stats() }
                Row(
                    Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { vm.openTrack(t) }.padding(vertical = 10.dp, horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(t.kind.emoji, fontSize = 20.sp)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(t.name, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(
                            SimpleDateFormat("dd/MM/yy", Locale.ITALY).format(Date(t.created)) + " · " +
                                (if (t.points.size > 1) Geo.formatDist(st.distanceM) else "${t.waypoints.size} " + tr("tappe", "stops")) +
                                (if (st.durationS > 0) " · " + Geo.formatDuration(st.durationS) else "") +
                                (if (t.waypoints.isNotEmpty() && t.points.size > 1) " · ${t.waypoints.size} 📍" else ""),
                            color = pal.textDim, fontSize = 12.sp,
                        )
                    }
                }
            }
            if (list.isEmpty()) item {
                Text(
                    tr("Nessuna traccia. Registra un viaggio, disegna un percorso off-road o importa un GPX da Komoot/Wikiloc.",
                        "No tracks yet. Record a trip, draw an off-road route or import a GPX from Komoot/Wikiloc."),
                    color = pal.textDim, fontSize = 13.sp, modifier = Modifier.padding(16.dp),
                )
            }
        }
    }
}

@Composable
fun TrackSheet(vm: MainVm) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val t by vm.selectedTrack.collectAsState()
    val prof by vm.trackProfile.collectAsState()
    var rename by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    val track = t ?: return
    val st = remember(track.id, track.points.size) { track.stats() }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
        Text("${track.kind.emoji} ${track.name}", color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { rename = true })
        Text(SimpleDateFormat("EEEE d MMMM yyyy, HH:mm", if (com.tachionx.polaris.data.Lang.english) Locale.UK else Locale.ITALY).format(Date(track.created)), color = pal.textDim, fontSize = 12.sp)
        if (track.points.size > 1) {
            StatRow {
                Stat(tr("Distanza", "Distance"), Geo.formatDist(st.distanceM), Modifier.weight(1f), big = true)
                Stat(tr("Durata", "Duration"), if (st.durationS > 0) Geo.formatDuration(st.durationS) else "—", Modifier.weight(1f), big = true)
            }
            if (st.durationS > 0) StatRow {
                Stat(tr("Max", "Max"), "${st.maxKmh.toInt()} km/h", Modifier.weight(1f))
                Stat(tr("Media", "Avg"), "${st.avgMovingKmh.toInt()} km/h", Modifier.weight(1f))
                Stat(tr("Min", "Min"), "${st.minKmh.toInt()} km/h", Modifier.weight(1f))
            }
            StatRow {
                Stat(tr("Salita", "Ascent"), "+${st.ascent.toInt()} m", Modifier.weight(1f))
                Stat(tr("Discesa", "Descent"), "−${st.descent.toInt()} m", Modifier.weight(1f))
                Stat(tr("Quota", "Altitude"), if (st.eleMin != null) "${st.eleMin.toInt()}–${st.eleMax!!.toInt()} m" else "—", Modifier.weight(1f))
            }
            if (st.movingS > 0 || track.fuelLiters != null) StatRow {
                Stat(tr("In moto", "Moving"), Geo.formatDuration(st.movingS), Modifier.weight(1f))
                Stat(tr("Quota media", "Avg alt."), st.eleAvg?.let { "${it.toInt()} m" } ?: "—", Modifier.weight(1f))
                Stat(tr("Carburante", "Fuel"), track.fuelLiters?.let { "${f1(it)} l" } ?: "—", Modifier.weight(1f))
            }
            ElevationProfile(prof, Modifier.padding(top = 8.dp))
        }
        if (track.waypoints.isNotEmpty()) {
            SectionTitle(tr("Punti", "Waypoints") + " (${track.waypoints.size})")
            track.waypoints.take(30).forEach { w ->
                Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(w.emoji, fontSize = 16.sp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(w.name, color = pal.text, fontSize = 14.sp)
                        if (w.desc.isNotBlank()) Text(w.desc, color = pal.textDim, fontSize = 12.sp, maxLines = 2)
                    }
                    if (w.photo != null) PhotoThumb(Core.store.photoFile(w.photo))
                }
            }
        }
        SectionTitle(tr("Azioni", "Actions"))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (track.kind == TrackKind.ITINERARY) PrimaryBtn(tr("Naviga itinerario", "Navigate itinerary"), Modifier.weight(1f)) { vm.loadItinerary(track) }
            else PrimaryBtn(tr("Segui traccia", "Follow track"), Modifier.weight(1f)) { vm.followTrack(track, false) }
            SecondaryBtn(tr("Mostra", "Show"), Modifier.weight(0.7f)) { vm.showTrack(track); vm.close() }
        }
        Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (track.kind != TrackKind.ITINERARY) SecondaryBtn(tr("Al contrario", "Reversed"), Modifier.weight(1f)) { vm.followTrack(track, true) }
            SecondaryBtn(tr("Vai all'inizio", "Go to start"), Modifier.weight(1f)) { vm.navigateToTrackStart(track) }
            if (track.kind != TrackKind.ITINERARY) SecondaryBtn(tr("Modifica", "Edit"), Modifier.weight(1f)) { vm.startPlanner(track) }
        }
        SectionTitle(tr("Esporta e condividi", "Export & share"))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn("GPX", Modifier.weight(1f)) { Actions.shareFile(ctx, Core.store.exportFile(track, "gpx"), "application/gpx+xml") }
            SecondaryBtn("KML", Modifier.weight(1f)) { Actions.shareFile(ctx, Core.store.exportFile(track, "kml"), "application/vnd.google-earth.kml+xml") }
            SecondaryBtn(".polaris", Modifier.weight(1f)) { Actions.shareFile(ctx, Core.store.exportFile(track, "polaris"), "application/zip") }
        }
        Text(tr("GPX: per Komoot, Wikiloc, Garmin, Strava. KML: Google Earth / My Maps. .polaris: tutto incluse le foto.",
            "GPX: Komoot, Wikiloc, Garmin, Strava. KML: Google Earth / My Maps. .polaris: everything incl. photos."),
            color = pal.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn(tr("Rinomina", "Rename"), Modifier.weight(1f)) { rename = true }
            SecondaryBtn(tr("Elimina", "Delete"), Modifier.weight(1f)) { confirmDelete = true }
        }
    }
    if (rename) {
        var name by remember { mutableStateOf(track.name) }
        AlertDialog(onDismissRequest = { rename = false },
            title = { Text(tr("Rinomina", "Rename")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton({ vm.renameTrack(track, name.ifBlank { track.name }); rename = false }) { Text("OK") } },
            dismissButton = { TextButton({ rename = false }) { Text(tr("Annulla", "Cancel")) } })
    }
    if (confirmDelete) {
        AlertDialog(onDismissRequest = { confirmDelete = false },
            title = { Text(tr("Eliminare \"${track.name}\"?", "Delete \"${track.name}\"?")) },
            text = { Text(tr("L'operazione non si può annullare.", "This cannot be undone.")) },
            confirmButton = { TextButton({ vm.deleteTrack(track); confirmDelete = false }) { Text(tr("Elimina", "Delete"), color = pal.danger) } },
            dismissButton = { TextButton({ confirmDelete = false }) { Text(tr("Annulla", "Cancel")) } })
    }
}

@Composable
fun OfflineSheet(vm: MainVm) {
    val pal = LocalPal.current
    val areas by vm.offline.areas.collectAsState()
    val err by vm.offline.error.collectAsState()
    val density = LocalDensity.current.density
    var askName by remember { mutableStateOf(false) }
    var detail by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { vm.offline.refresh() }
    val b = vm.map?.visibleBounds()
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 22.dp)) {
        Text(tr("Mappe offline", "Offline maps"), color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Text(tr("Mappe vettoriali compatte: scarica l'area inquadrata. Funzionano senza rete (ricerca e calcolo percorso richiedono internet).",
            "Compact vector maps of the visible area. They work without network (search and routing need internet)."), color = pal.textDim, fontSize = 12.sp)
        val maxZ = if (detail) 15 else 13
        val tiles = b?.let { OfflineMaps.estimateTiles(it, 5, maxZ) } ?: 0
        Text(tr("Area inquadrata: ~", "Visible area: ~") + "${tiles} tile · ~${(tiles * 18 / 1024).coerceAtLeast(1)} MB", color = pal.text, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
        Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(tr("Regione (fino a z13)", "Region (to z13)"), selected = !detail) { detail = false }
            Pill(tr("Dettaglio città (z15)", "City detail (z15)"), selected = detail) { detail = true }
        }
        PrimaryBtn(tr("Scarica quest'area", "Download this area"), Modifier.fillMaxWidth()) {
            if (tiles > 240_000) Core.toast(tr("Area troppo grande: avvicina lo zoom", "Area too large: zoom in")) else askName = true
        }
        err?.let { Text(it, color = pal.danger, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp).clickable { vm.offline.clearError() }) }
        LazyColumn(Modifier.heightIn(max = 360.dp).padding(top = 10.dp)) {
            items(areas, key = { it.id }) { a ->
                Column(Modifier.padding(vertical = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(a.name, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                            Text("${a.bytes / 1_048_576} MB" + if (!a.complete) " · ${(a.progress * 100).toInt()}%" else " · " + tr("pronta", "ready"), color = pal.textDim, fontSize = 12.sp)
                        }
                        TextButton({ vm.offline.delete(a) }) { Text(tr("Elimina", "Delete"), color = pal.danger) }
                    }
                    if (!a.complete) LinearProgressIndicator(progress = { a.progress }, modifier = Modifier.fillMaxWidth())
                }
            }
        }
    }
    val maxZ = if (detail) 15 else 13
    if (askName && b != null) {
        var name by remember { mutableStateOf(Core.where.value?.municipality ?: tr("Area", "Area")) }
        AlertDialog(onDismissRequest = { askName = false },
            title = { Text(tr("Nome dell'area", "Area name")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton({
                    vm.offline.download("$name · " + tr("giorno", "day"), b, MapStyles.LIGHT_URL, 5.0, maxZ.toDouble(), density)
                    vm.offline.download("$name · " + tr("notte", "night"), b, MapStyles.DARK_URL, 5.0, maxZ.toDouble(), density)
                    askName = false
                }) { Text(tr("Scarica", "Download")) }
            },
            dismissButton = { TextButton({ askName = false }) { Text(tr("Annulla", "Cancel")) } })
    }
}

@Composable
fun PhotoThumb(file: java.io.File) {
    val bmp = remember(file.path) {
        runCatching {
            val o = android.graphics.BitmapFactory.Options().apply { inSampleSize = 8 }
            android.graphics.BitmapFactory.decodeFile(file.path, o)?.asImageBitmap()
        }.getOrNull()
    }
    if (bmp != null) androidx.compose.foundation.Image(bmp, null, Modifier.size(44.dp).clip(RoundedCornerShape(8.dp)),
        contentScale = androidx.compose.ui.layout.ContentScale.Crop)
}
