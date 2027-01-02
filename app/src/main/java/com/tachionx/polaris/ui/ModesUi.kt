package com.tachionx.polaris.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Undo
import androidx.compose.material.icons.filled.AddLocationAlt
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Flag
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.MapLayer
import com.tachionx.polaris.data.RouteMode
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.util.Geo
import kotlinx.coroutines.launch
import java.util.Locale

/** Schermata di anteprima: tappe, alternative, opzioni di percorso, costo stimato, avvio. */
@Composable
fun PreviewPanel(vm: MainVm, modifier: Modifier = Modifier) {
    val turn by vm.turnPreview.collectAsState()
    if (turn != null) { TurnsPanel(vm, turn!!, modifier); return }
    PreviewPanelMain(vm, modifier)
}

/** Anteprima delle svolte: una alla volta sulla mappa, con elenco completo. Funziona anche senza GPS. */
@Composable
private fun TurnsPanel(vm: MainVm, k: Int, modifier: Modifier) {
    val pal = LocalPal.current
    val routes by vm.routes.collectAsState()
    val idx by vm.routeIndex.collectAsState()
    val r = routes.getOrNull(idx) ?: run { vm.closeTurns(); return }
    val ms = r.maneuvers
    val m = ms.getOrNull(k) ?: return
    androidx.activity.compose.BackHandler { vm.closeTurns() }
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    LaunchedEffect(k) { list.animateScrollToItem((k - 1).coerceAtLeast(0)) }
    Panel(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Svolta ${k + 1} di ${ms.size}", "Turn ${k + 1} of ${ms.size}"), color = pal.textDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Icon(Icons.Filled.Close, tr("Chiudi", "Close"), Modifier.size(24.dp).clickable { vm.closeTurns() }, tint = pal.textDim)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            ManeuverArrow(m, pal.accent, size = 52.dp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(m.instruction, color = pal.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(tr("a ", "at ") + Geo.formatDist(r.cum.getOrElse(m.begin) { 0.0 }) + tr(" dalla partenza", " from start") +
                    (if (m.lengthM > 0 && !isArrival(m.type)) " · " + tr("poi ", "then ") + Geo.formatDist(m.lengthM) else ""),
                    color = pal.textDim, fontSize = 12.sp)
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn("◀ " + tr("Indietro", "Back"), Modifier.weight(1f)) { if (k > 0) vm.showTurn(k - 1) }
            PrimaryBtn(tr("Avanti", "Next") + " ▶", Modifier.weight(1f), color = if (k < ms.lastIndex) null else pal.textDim) { if (k < ms.lastIndex) vm.showTurn(k + 1) }
        }
        androidx.compose.foundation.lazy.LazyColumn((if ((androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)) Modifier.weight(1f, fill = false) else Modifier.heightIn(max = 170.dp)).padding(top = 8.dp), state = list) {
            items(ms.size) { i ->
                val x = ms[i]
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (i == k) pal.accent.copy(alpha = 0.14f) else androidx.compose.ui.graphics.Color.Transparent)
                    .clickable { vm.showTurn(i) }.padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    ManeuverArrow(x, if (i == k) pal.accent else pal.textDim, size = 22.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(x.instruction, color = pal.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Text(Geo.formatDist(r.cum.getOrElse(x.begin) { 0.0 }), color = pal.textDim, fontSize = 12.sp)
                }
            }
        }
    }
}

@Composable
private fun PreviewPanelMain(vm: MainVm, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    val routes by vm.routes.collectAsState()
    val idx by vm.routeIndex.collectAsState()
    val busy by vm.routing.collectAsState()
    val err by vm.routeError.collectAsState()
    val dests by vm.destinations.collectAsState()
    val origin by vm.origin.collectAsState()
    val cost by vm.tripCost.collectAsState()
    val p by vm.settings.state.collectAsState()
    var save by remember { mutableStateOf(false) }
    val ctx = androidx.compose.ui.platform.LocalContext.current

    Panel(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) {
        Column((if ((androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)) Modifier.weight(1f, fill = false) else Modifier.heightIn(max = 470.dp)).verticalScroll(rememberScrollState())) {
            // Tappe
            StopLine("●", origin?.name ?: tr("La mia posizione", "My location"), pal.good, onClick = {
                vm.openSearch(SearchFor.ORIGIN)
            }, trailing = {
                if (origin != null) Icon(Icons.Filled.Close, null, Modifier.size(18.dp).clickable { vm.startFromMyPosition() }, tint = pal.textDim)
            })
            dests.forEachIndexed { i, s ->
                val chargeStop = s.emoji == Ev.CHARGE && i < dests.lastIndex
                StopLine(if (i == dests.lastIndex) "◆" else if (chargeStop) Ev.CHARGE else "${i + 1}", s.name,
                    if (i == dests.lastIndex) pal.danger else if (chargeStop) pal.good else pal.accent, onClick = {}, trailing = {
                    Row {
                        if (i > 0) Icon(Icons.Filled.ArrowUpward, null, Modifier.size(20.dp).clickable { vm.moveDestination(i, true) }, tint = pal.textDim)
                        if (i < dests.lastIndex) Icon(Icons.Filled.ArrowDownward, null, Modifier.size(20.dp).clickable { vm.moveDestination(i, false) }, tint = pal.textDim)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Filled.Close, null, Modifier.size(20.dp).clickable { vm.removeDestination(i) }, tint = pal.textDim)
                    }
                })
            }
            Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (routes.isNotEmpty() && !busy) Pill(tr("Svolte", "Turns"), emoji = "↱") { vm.showTurn(0) }
                Pill(tr("Tappa", "Stop"), emoji = "＋") { vm.pick.value = null; vm.openSearch(SearchFor.STOP) }
                Pill(tr("Dalla mappa", "From map"), emoji = "🎯") { vm.startPick(PickTarget.STOP) }
                RoundBtn(Icons.Filled.SwapVert, tr("Inverti", "Reverse"), size = 38.dp) { vm.reverseItinerary() }
                Pill(tr("Andata e ritorno", "Round trip"), selected = p.autoReturn, emoji = "↩") { vm.settings.update { it.copy(autoReturn = !it.autoReturn) } }
                Pill("Offline", emoji = "⬇️") { vm.open(Sheet.OFFLINE) }
            }

            // Mezzo e preferenze
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Vehicle.entries.forEach { v ->
                    Pill(v.label, selected = p.vehicle == v, emoji = v.emoji) { vm.settings.update { it.copy(vehicle = v) }; vm.planRoute() }
                }
            }
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                RouteMode.entries.forEach { m -> Pill(m.label, selected = p.routeMode == m) { vm.settings.update { it.copy(routeMode = m) }; vm.planRoute() } }
                Pill(tr("No autostrade", "No motorways"), selected = p.avoidHighways) { vm.settings.update { it.copy(avoidHighways = !it.avoidHighways) }; vm.planRoute() }
                Pill(tr("No pedaggi", "No tolls"), selected = p.avoidTolls) { vm.settings.update { it.copy(avoidTolls = !it.avoidTolls) }; vm.planRoute() }
                Pill(tr("No traghetti", "No ferries"), selected = p.avoidFerries) { vm.settings.update { it.copy(avoidFerries = !it.avoidFerries) }; vm.planRoute() }
                Pill(tr("No sterrato", "No unpaved"), selected = p.avoidUnpaved) { vm.settings.update { it.copy(avoidUnpaved = !it.avoidUnpaved) }; vm.planRoute() }
            }

            // Alternative
            if (busy) Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(22.dp), strokeWidth = 2.dp)
                Text(tr("  Calcolo del percorso…", "  Computing route…"), color = pal.textDim)
            }
            err?.let { Text(it, color = pal.danger, fontSize = 13.sp, modifier = Modifier.padding(vertical = 10.dp)) }
            // auto elettrica con soste: durata e orario di arrivo comprendono le ricariche
            val evCard by vm.ev.card.collectAsState()
            val chargeS = if (p.vehicle == Vehicle.ECAR) (evCard?.chargeMin ?: 0) * 60.0 else 0.0
            if (!busy) routes.forEachIndexed { i, r ->
                val sel = i == idx
                Row(
                    Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(16.dp))
                        .background(if (sel) pal.accent.copy(alpha = 0.16f) else pal.surfaceLo.copy(alpha = 0.6f))
                        .border(if (sel) 2.dp else 1.dp, if (sel) pal.accent else pal.line, RoundedCornerShape(16.dp))
                        .clickable { vm.selectRoute(i) }.padding(12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(Geo.formatDuration(r.timeS + chargeS), color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = Num)
                        Text(
                            Geo.formatDist(r.lengthM) + " · " + tr("arrivo ", "arrive ") + Geo.formatClock(System.currentTimeMillis() + ((r.timeS + chargeS) * 1000).toLong()) +
                                (if (chargeS > 0) tr(" · di cui ⚡ ", " · incl. ⚡ ") + "${(chargeS / 60).toInt()} min" else ""),
                            color = pal.textDim, fontSize = 13.sp,
                        )
                    }
                    Column(horizontalAlignment = Alignment.End) {
                        if (r.hasToll) Text(tr("💶 pedaggio", "💶 toll"), color = pal.textDim, fontSize = 12.sp)
                        if (r.hasHighway) Text(tr("🛣️ autostrada", "🛣️ motorway"), color = pal.textDim, fontSize = 12.sp)
                        if (r.hasFerry) Text(tr("⛴️ traghetto", "⛴️ ferry"), color = pal.textDim, fontSize = 12.sp)
                    }
                }
            }
            if (p.vehicle == Vehicle.ECAR) EvPreviewCard(vm)
            cost?.let { c ->
                val unit = if (p.vehicle == Vehicle.ECAR) "kWh" else when (p.fuel) { com.tachionx.polaris.data.Fuel.ELETTRICO -> "kWh"; com.tachionx.polaris.data.Fuel.METANO -> "kg"; else -> "l" }
                Text(
                    tr("Costo stimato ", "Estimated cost ") + String.format(Locale.ITALY, "€ %.2f", c.total) + "  ·  " +
                        String.format(Locale.ITALY, "%.1f %s × €%.3f", c.liters, unit, c.pricePerUnit) +
                        (if (c.tollEur > 0) String.format(Locale.ITALY, " + " + tr("pedaggi", "tolls") + " ≈ €%.2f", c.tollEur) else "") +
                        (if (c.priceFromStations) tr(" (prezzo medio zona)", " (local avg price)") else ""),
                    color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp),
                )
            }
        }
        // Pulsanti sempre visibili (fuori dallo scorrimento)
        val gpsOn by vm.gpsEnabled.collectAsState()
        val ready = routes.isNotEmpty() && !busy
        if (!gpsOn && origin == null) {
            Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(12.dp)).background(pal.warn.copy(alpha = 0.18f))
                .clickable { Actions.openLocationSettings(ctx) }.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("📡 " + tr("GPS spento: tocca per attivarlo", "GPS off: tap to turn it on"), color = pal.text, fontSize = 13.sp, fontWeight = FontWeight.Medium)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn(tr("Annulla", "Cancel"), Modifier.weight(0.8f)) { vm.cancelPreview() }
            SecondaryBtn(tr("Salva", "Save"), Modifier.weight(0.8f)) { save = true }
            // condividi il tragitto (collegamento o file): sempre in vista accanto ad "Avvia"
            RoundBtn(Icons.Filled.Share, tr("Condividi tragitto", "Share route"), size = 46.dp) { vm.openShare(null) }
            PrimaryBtn(
                when {
                    busy -> tr("Calcolo…", "Computing…")
                    ready -> tr("Avvia", "Start")
                    else -> tr("Riprova", "Retry")
                },
                Modifier.weight(1.2f),
                color = if (ready) null else pal.textDim,
            ) { if (ready) vm.startNav() else if (!busy) vm.planRoute() }
        }
    }
    if (save) {
        var name by remember { mutableStateOf(dests.lastOrNull()?.name ?: tr("Itinerario", "Itinerary")) }
        AlertDialog(onDismissRequest = { save = false },
            title = { Text(tr("Salva itinerario", "Save itinerary")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton({ vm.saveItinerary(name); save = false }) { Text(tr("Salva", "Save")) } },
            dismissButton = { TextButton({ save = false }) { Text(tr("Annulla", "Cancel")) } })
    }
}

@Composable
private fun StopLine(badge: String, name: String, color: androidx.compose.ui.graphics.Color, onClick: () -> Unit, trailing: @Composable () -> Unit) {
    val pal = LocalPal.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(color), contentAlignment = Alignment.Center) {
            Text(badge, color = androidx.compose.ui.graphics.Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold)
        }
        Spacer(Modifier.width(10.dp))
        Text(name, color = pal.text, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        trailing()
    }
}

/** Pianificatore off-road: tocca la mappa per disegnare, aggancia ai sentieri, profilo e pendenze. */
@Composable
fun PlannerPanel(vm: MainVm, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    val anchors by vm.planAnchors.collectAsState()
    val snap by vm.planSnap.collectAsState()
    val busy by vm.planBusy.collectAsState()
    val prof by vm.planProfile.collectAsState()
    val wps by vm.planWaypoints.collectAsState()
    val editing by vm.planEditing.collectAsState()
    val p by vm.settings.state.collectAsState()
    val segs by vm.planSegments.collectAsState()
    val sel by vm.planSelected.collectAsState()
    var save by remember { mutableStateOf(false) }
    val line = remember(segs, anchors) { vm.planLine() }
    // misure sull'ellissoide (la distanza "da navigatore" arrotonda e può sbagliare di qualche decimetro ogni 100 m)
    val dist = remember(line) { Geo.pathLengthE(line) }
    val closed = remember(line, dist) { Geo.isClosed(line, dist) }
    val area = remember(line, closed) { if (closed) Geo.area(line) else 0.0 }
    var asc = 0.0
    var desc = 0.0
    for (i in 1 until prof.size) { val d = prof[i].second - prof[i - 1].second; if (d > 0) asc += d else desc -= d }

    Panel(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (editing != null) tr("Modifica percorso", "Edit route") else tr("Disegna percorso", "Draw route"), color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (anchors.isEmpty()) tr("Tocca la mappa o premi ＋ per mettere un punto al mirino", "Tap the map or press ＋ to drop a point at the crosshair")
                    else "${Geo.formatLen(dist)} · +${asc.toInt()} m / −${desc.toInt()} m · ${anchors.size} " + tr("punti", "points") +
                        (if (anchors.size >= 3 && !closed) tr(" · ultimo tratto ", " · last leg ") + Geo.formatLen(Geo.distE(anchors[anchors.lastIndex - 1], anchors.last())) else ""),
                    color = pal.textDim, fontSize = 13.sp,
                )
                // figura chiusa (o quasi): perimetro e superficie racchiusa
                if (closed && area >= 1.0) Text("⬠ " + tr("Area ", "Area ") + Geo.formatArea(area) + tr(" · perimetro ", " · perimeter ") + Geo.formatLen(dist),
                    color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 2.dp))
            }
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        if (prof.size >= 2 && sel == null) ElevationProfile(prof, Modifier.padding(top = 6.dp), height = 52.dp)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (anchors.size >= 3 && !closed) Pill(tr("Chiudi figura (area)", "Close shape (area)"), emoji = "⬠") { vm.planClose() }
            Pill(tr("Linea libera", "Free line"), selected = !snap, emoji = "📏") { vm.planSnap.value = false }
            Pill(tr("Segui sentieri/strade", "Follow trails/roads"), selected = snap, emoji = "🥾") { vm.planSnap.value = true }
            Pill(tr("Satellite", "Satellite"), selected = p.layer == MapLayer.SATELLITE, emoji = "🛰️") { vm.settings.update { it.copy(layer = MapLayer.SATELLITE) } }
            Pill(tr("Rilievo", "Relief"), selected = p.layer == MapLayer.TOPO, emoji = "⛰️") { vm.settings.update { it.copy(layer = MapLayer.TOPO) } }
            Pill(tr("Strade", "Roads"), selected = p.layer == MapLayer.STREET, emoji = "🛣️") { vm.settings.update { it.copy(layer = MapLayer.STREET) } }
        }
        if (wps.isNotEmpty() && sel == null) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            wps.forEachIndexed { i, w -> Pill(w.name.take(18) + if (w.photos.isNotEmpty()) " 📷" else "", emoji = w.emoji) { vm.planEditWaypoint(i) } }
        }
        if (anchors.size >= 2) Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            LegendDot(androidx.compose.ui.graphics.Color(0xFF2E9E57)); Text(tr(" Partenza   ", " Start   "), color = pal.textDim, fontSize = 11.sp)
            LegendDot(androidx.compose.ui.graphics.Color(0xFFD8473F)); Text(tr(" Arrivo   ", " End   "), color = pal.textDim, fontSize = 11.sp)
            Text(tr("Tocca un vertice per modificarlo", "Tap a vertex to edit it"), color = pal.textDim, fontSize = 11.sp)
        }
        val selIdx = sel
        if (selIdx != null && selIdx in anchors.indices) {
            // Barra di modifica del vertice selezionato
            Row(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(14.dp)).background(pal.surfaceLo).padding(10.dp),
                verticalAlignment = Alignment.CenterVertically) {
                Text(
                    when (selIdx) { 0 -> tr("Partenza", "Start"); anchors.lastIndex -> tr("Arrivo", "End"); else -> tr("Vertice", "Vertex") + " ${selIdx + 1}" } +
                        tr(": trascina la mappa sotto il mirino e premi \"Sposta qui\". 🚩 lo rende un checkpoint con nota e foto.", ": drag the map under the crosshair and press \"Move here\". 🚩 makes it a checkpoint with note and photos."),
                    color = pal.text, fontSize = 12.sp, modifier = Modifier.weight(1f),
                )
                // guida fino a questo punto sul terreno (distanza, direzione, alta precisione)
                Text("🎯 " + tr("Raggiungi", "Go to"), color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.padding(start = 8.dp).clip(RoundedCornerShape(10.dp)).clickable { vm.planStake() }.padding(horizontal = 8.dp, vertical = 10.dp))
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                PrimaryBtn(tr("Sposta qui", "Move here"), Modifier.weight(1f)) { vm.planMoveSelectedToCenter() }
                RoundBtn(Icons.Filled.AddLocationAlt, tr("Inserisci un punto dopo", "Insert point after"), size = 46.dp) { vm.planInsertAfterSelected() }
                // il vertice può diventare anche un checkpoint (nome, nota, foto); se lo è già, si apre per modificarlo
                RoundBtn(Icons.Filled.Flag, tr("Rendi checkpoint", "Make checkpoint"), size = 46.dp,
                    tint = if (wps.any { w -> anchors.getOrNull(selIdx)?.let { Geo.dist(it, w.ll) < 2.0 } == true }) pal.accent else pal.text) { vm.planVertexWaypoint() }
                RoundBtn(Icons.Filled.Delete, tr("Elimina vertice", "Delete vertex"), size = 46.dp, tint = pal.danger) { vm.planDeleteSelected() }
                RoundBtn(Icons.Filled.Check, tr("Fine", "Done"), size = 46.dp) { vm.planSelect(null) }
            }
        } else {
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundBtn(Icons.Filled.Close, tr("Esci", "Exit"), size = 46.dp) { vm.exitPlanner() }
                RoundBtn(Icons.AutoMirrored.Filled.Undo, tr("Annulla", "Undo"), size = 46.dp) { vm.planUndo() }
                RoundBtn(null, tr("Aggiungi al mirino", "Add at crosshair"), size = 46.dp, label = "＋", bg = pal.accent, tint = pal.onAccent) { vm.planAddAtCenter() }
                SecondaryBtn("📍＋", Modifier.weight(0.7f)) { vm.planNewWaypoint() }
                PrimaryBtn(tr("Salva", "Save"), Modifier.weight(1f)) { save = true }
            }
        }
    }
    if (save) {
        var name by remember { mutableStateOf(editing?.name ?: tr("Percorso off-road", "Off-road route")) }
        AlertDialog(onDismissRequest = { save = false },
            title = { Text(tr("Salva percorso", "Save route")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = { TextButton({ vm.savePlan(name); save = false }) { Text(tr("Salva", "Save")) } },
            dismissButton = { TextButton({ save = false }) { Text(tr("Annulla", "Cancel")) } })
    }
}

@Composable
private fun LegendDot(c: androidx.compose.ui.graphics.Color) {
    Box(Modifier.size(10.dp).clip(CircleShape).background(c))
}

