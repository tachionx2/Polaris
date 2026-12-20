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
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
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

    Panel(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) {
        Column(Modifier.heightIn(max = 560.dp).verticalScroll(rememberScrollState())) {
            // Tappe
            StopLine("●", origin?.name ?: tr("La mia posizione", "My location"), pal.good, onClick = {
                vm.pick.value = PickTarget.ORIGIN; Core.toast(tr("Tocca la mappa per la partenza (o cerca)", "Tap the map for the start (or search)"))
            }, trailing = {
                if (origin != null) Icon(Icons.Filled.Close, null, Modifier.size(18.dp).clickable { vm.startFromMyPosition() }, tint = pal.textDim)
            })
            dests.forEachIndexed { i, s ->
                StopLine(if (i == dests.lastIndex) "◆" else "${i + 1}", s.name, if (i == dests.lastIndex) pal.danger else pal.accent, onClick = {}, trailing = {
                    Row {
                        if (i > 0) Icon(Icons.Filled.ArrowUpward, null, Modifier.size(20.dp).clickable { vm.moveDestination(i, true) }, tint = pal.textDim)
                        if (i < dests.lastIndex) Icon(Icons.Filled.ArrowDownward, null, Modifier.size(20.dp).clickable { vm.moveDestination(i, false) }, tint = pal.textDim)
                        Spacer(Modifier.width(6.dp))
                        Icon(Icons.Filled.Close, null, Modifier.size(20.dp).clickable { vm.removeDestination(i) }, tint = pal.textDim)
                    }
                })
            }
            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(tr("Tappa", "Stop"), emoji = "＋") { vm.pick.value = null; vm.open(Sheet.SEARCH) }
                Pill(tr("Dalla mappa", "From map"), emoji = "🎯") { vm.pick.value = PickTarget.STOP; Core.toast(tr("Tocca la mappa per aggiungere una tappa", "Tap the map to add a stop")) }
                RoundBtn(Icons.Filled.SwapVert, tr("Inverti", "Reverse"), size = 38.dp) { vm.reverseItinerary() }
            }

            // Mezzo e preferenze
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Vehicle.entries.filter { it != Vehicle.BOAT }.forEach { v ->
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
                        Text(Geo.formatDuration(r.timeS), color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = Num)
                        Text(
                            Geo.formatDist(r.lengthM) + " · " + tr("arrivo ", "arrive ") + Geo.formatClock(System.currentTimeMillis() + (r.timeS * 1000).toLong()),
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
            cost?.let { c ->
                val unit = when (p.fuel) { com.tachionx.polaris.data.Fuel.ELETTRICO -> "kWh"; com.tachionx.polaris.data.Fuel.METANO -> "kg"; else -> "l" }
                Text(
                    tr("Costo stimato ", "Estimated cost ") + String.format(Locale.ITALY, "€ %.2f", c.total) + "  ·  " +
                        String.format(Locale.ITALY, "%.1f %s × €%.3f", c.liters, unit, c.pricePerUnit) +
                        (if (c.tollEur > 0) String.format(Locale.ITALY, " + " + tr("pedaggi", "tolls") + " ≈ €%.2f", c.tollEur) else "") +
                        (if (c.priceFromStations) tr(" (prezzo medio zona)", " (local avg price)") else ""),
                    color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp),
                )
            }
            Row(Modifier.fillMaxWidth().padding(top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryBtn(tr("Annulla", "Cancel"), Modifier.weight(0.8f)) { vm.cancelPreview() }
                SecondaryBtn(tr("Salva", "Save"), Modifier.weight(0.8f)) { save = true }
                PrimaryBtn(tr("Avvia", "Start"), Modifier.weight(1.2f)) { vm.startNav() }
            }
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
    var save by remember { mutableStateOf(false) }
    var addWp by remember { mutableStateOf(false) }
    val line = remember(segs, anchors) { vm.planLine() }
    val dist = remember(line) { Geo.pathLength(line) }
    var asc = 0.0
    var desc = 0.0
    for (i in 1 until prof.size) { val d = prof[i].second - prof[i - 1].second; if (d > 0) asc += d else desc -= d }

    Panel(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (editing != null) tr("Modifica percorso", "Edit route") else tr("Disegna percorso", "Draw route"), color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    if (anchors.isEmpty()) tr("Tocca la mappa per iniziare", "Tap the map to start")
                    else "${Geo.formatDist(dist)} · +${asc.toInt()} m / −${desc.toInt()} m · ${anchors.size} " + tr("punti", "points"),
                    color = pal.textDim, fontSize = 13.sp,
                )
            }
            if (busy) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        if (prof.size >= 2) ElevationProfile(prof, Modifier.padding(top = 8.dp), height = 80.dp)
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(tr("Linea libera", "Free line"), selected = !snap, emoji = "📏") { vm.planSnap.value = false }
            Pill(tr("Segui sentieri/strade", "Follow trails/roads"), selected = snap, emoji = "🥾") { vm.planSnap.value = true }
            Pill(tr("Satellite", "Satellite"), selected = p.layer == MapLayer.SATELLITE, emoji = "🛰️") { vm.settings.update { it.copy(layer = MapLayer.SATELLITE) } }
            Pill(tr("Rilievo", "Relief"), selected = p.layer == MapLayer.TOPO, emoji = "⛰️") { vm.settings.update { it.copy(layer = MapLayer.TOPO) } }
            Pill(tr("Strade", "Roads"), selected = p.layer == MapLayer.STREET, emoji = "🛣️") { vm.settings.update { it.copy(layer = MapLayer.STREET) } }
        }
        Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            RoundBtn(Icons.Filled.Close, tr("Esci", "Exit"), size = 46.dp) { vm.exitPlanner() }
            RoundBtn(Icons.AutoMirrored.Filled.Undo, tr("Annulla", "Undo"), size = 46.dp) { vm.planUndo() }
            SecondaryBtn("📍 " + tr("Punto", "Point") + if (wps.isNotEmpty()) " (${wps.size})" else "", Modifier.weight(1f)) { addWp = true }
            PrimaryBtn(tr("Salva", "Save"), Modifier.weight(1f)) { save = true }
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
    if (addWp) WaypointDialog(onDismiss = { addWp = false }) { n, d, photo, e -> vm.planAddWaypoint(n, d, photo, e); addWp = false }
}

@Composable
fun WaypointDialog(onDismiss: () -> Unit, onSave: (String, String, String?, String) -> Unit) {
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf("") }
    var desc by remember { mutableStateOf("") }
    var photo by remember { mutableStateOf<String?>(null) }
    var emoji by remember { mutableStateOf("📍") }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch { photo = Core.store.importPhoto(uri) }
    }
    AlertDialog(onDismissRequest = onDismiss,
        title = { Text(tr("Punto di interesse", "Point of interest")) },
        text = {
            Column {
                Text(tr("Verrà posizionato sull'ultimo punto disegnato", "Placed on the last drawn point"), fontSize = 12.sp)
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("📍", "📸", "⛰️", "💧", "⛺", "⚠️", "🍴", "⛽", "🅿️", "🏁").forEach { e -> Pill(e, selected = emoji == e) { emoji = e } }
                }
                OutlinedTextField(name, { name = it }, label = { Text(tr("Nome", "Name")) }, singleLine = true)
                OutlinedTextField(desc, { desc = it }, label = { Text(tr("Note", "Notes")) })
                TextButton({ picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }) {
                    Text(if (photo != null) tr("✓ Foto aggiunta", "✓ Photo added") else tr("Aggiungi foto", "Add photo"))
                }
            }
        },
        confirmButton = { TextButton({ onSave(name, desc, photo, emoji) }) { Text(tr("Aggiungi", "Add")) } },
        dismissButton = { TextButton(onDismiss) { Text(tr("Annulla", "Cancel")) } })
}
