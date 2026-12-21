package com.tachionx.polaris.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.map.OfflinePack
import com.tachionx.polaris.map.OfflineShapes
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Mappe offline, due modi:
 * · Area: inquadratura (rettangolo) o cerchio attorno al centro della mappa.
 * · Lungo il percorso: solo una fascia di ±2/5/10 km attorno al tragitto (anziché il rettangolo che lo contiene),
 *   con il percorso e tutte le svolte memorizzati per navigare senza rete.
 * Anteprima tratteggiata sulla mappa e stima dello spazio prima di scaricare.
 */
@Composable
fun OfflineSheet(vm: MainVm) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val packs by vm.offline.packs.collectAsState()
    val err by vm.offline.error.collectAsState()
    val tick by vm.cameraTick.collectAsState()
    val density = LocalDensity.current.density
    val src = remember { vm.corridorSource() }
    var mode by remember { mutableStateOf(if (src != null) 1 else 0) }
    var circle by remember { mutableStateOf(false) }
    var radiusKm by remember { mutableStateOf(10) }
    var detail by remember { mutableStateOf(true) }
    var bufKm by remember { mutableStateOf(5) }
    var askName by remember { mutableStateOf(false) }
    var confirmDel by remember { mutableStateOf<OfflinePack?>(null) }
    LaunchedEffect(Unit) { vm.offline.refresh() }

    // anteprima della forma sulla mappa (si aggiorna spostando la mappa)
    val preview: List<List<LL>> = remember(mode, circle, radiusKm, bufKm, tick, src) {
        val m = vm.map
        when {
            mode == 1 && src != null -> OfflineShapes.corridor(src.line, bufKm * 1000.0)
            mode == 0 && m != null && circle -> listOf(OfflineShapes.circle(m.center(), radiusKm * 1000.0))
            mode == 0 && m != null -> m.visibleBounds().let { b ->
                listOf(listOf(LL(b.latitudeSouth, b.longitudeWest), LL(b.latitudeSouth, b.longitudeEast), LL(b.latitudeNorth, b.longitudeEast),
                    LL(b.latitudeNorth, b.longitudeWest), LL(b.latitudeSouth, b.longitudeWest)))
            }
            else -> emptyList()
        }
    }
    LaunchedEffect(preview) { vm.map?.setOfflinePreview(preview) }
    DisposableEffect(Unit) { onDispose { vm.map?.setOfflinePreview(emptyList()) } }
    // inquadra tutta la forma (fascia del percorso o cerchio) nella parte di mappa visibile sopra la scheda
    val bottom = (ctx.resources.displayMetrics.heightPixels * 0.55).toInt()
    LaunchedEffect(mode, bufKm, src) {
        if (mode == 1 && src != null) vm.map?.fit(OfflineShapes.corridor(src.line, bufKm * 1000.0).flatten(), padPx = 60, bottomPx = bottom)
    }
    LaunchedEffect(mode, circle, radiusKm) {
        val m = vm.map
        if (mode == 0 && circle && m != null) m.fit(OfflineShapes.circle(m.center(), radiusKm * 1000.0), padPx = 60, bottomPx = bottom)
    }

    val tiles = remember(preview, detail, mode) {
        when {
            preview.isEmpty() -> 0L
            mode == 1 && src != null -> OfflineShapes.countTiles(preview, 11, 14) +
                OfflineShapes.countTiles(OfflineShapes.corridor(src.line, maxOf(25_000.0, bufKm * 3000.0)), 5, 10)
            else -> OfflineShapes.countTiles(preview, 5, if (detail) 14 else 13)
        }
    }
    val tooBig = tiles > 240_000

    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 22.dp).verticalScroll(rememberScrollState())) {
        Text(tr("Mappe offline", "Offline maps"), color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(tr("Area", "Area"), selected = mode == 0, emoji = "🗺️") { mode = 0 }
            Pill(tr("Lungo il percorso", "Along a route"), selected = mode == 1, emoji = "🛣️") { mode = 1 }
        }
        if (mode == 0) {
            Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(tr("Inquadratura", "Visible area"), selected = !circle, emoji = "▭") { circle = false }
                Pill(tr("Cerchio", "Circle"), selected = circle, emoji = "◯") { circle = true }
            }
            if (circle) Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(2, 5, 10, 25, 50, 100).forEach { r -> Pill("$r km", selected = radiusKm == r) { radiusKm = r } }
            }
            Text(if (circle) tr("Centro = centro della mappa: spostala per scegliere la zona.", "Centre = map centre: pan to choose.")
                else tr("Sposta e ingrandisci la mappa sopra per scegliere l'area.", "Pan and zoom the map above to choose the area."),
                color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(tr("Strade e luoghi", "Roads & places"), selected = !detail) { detail = false }
                Pill(tr("Massimo dettaglio", "Full detail"), selected = detail) { detail = true }
            }
        } else {
            if (src == null) Text(
                tr("Calcola prima un percorso (Dove vuoi andare?) o apri una traccia salvata, poi torna qui: verrà scaricata solo la fascia attorno al tragitto, con percorso e svolte per navigare senza rete.",
                    "First plan a route (Where to?) or open a saved track, then come back: only the strip around it is downloaded, with route and turns for offline navigation."),
                color = pal.textDim, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp),
            ) else {
                Text("🛣️ " + src.title + " · " + Geo.formatDist(Geo.pathLength(src.line)), color = pal.text, fontSize = 15.sp,
                    fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp), maxLines = 2)
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(2, 5, 10).forEach { k -> Pill("± $k km", selected = bufKm == k) { bufKm = k } }
                }
                Text(tr("Dettaglio completo nella fascia, contesto leggero fino a 25 km. ", "Full detail inside the strip, light context up to 25 km. ") +
                    (if (src.saved != null) tr("Percorso e svolte salvati: navighi anche senza rete.", "Route and turns saved: navigate without network.") else ""),
                    color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }
        }
        if (mode == 0 || src != null) {
            Text(
                if (tooBig) tr("Troppo grande: riduci l'area o il dettaglio", "Too large: shrink the area or detail")
                else "≈ " + OfflineShapes.estimateMb(tiles) + " MB · $tiles tile",
                color = if (tooBig) pal.danger else pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 10.dp),
            )
            PrimaryBtn(tr("Scarica", "Download"), Modifier.fillMaxWidth().padding(top = 6.dp)) {
                if (tooBig) Core.toast(tr("Area troppo grande", "Area too large"))
                else if (mode == 1 && src != null) vm.downloadCorridor(src, bufKm * 1000.0, density)
                else askName = true
            }
        }
        err?.let { Text(it, color = pal.danger, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp).clickable { vm.offline.clearError() }) }

        SectionTitle(tr("Le tue mappe offline", "Your offline maps") + if (packs.isNotEmpty()) " (${packs.size})" else "")
        if (packs.isEmpty()) Text(tr("Nessuna mappa scaricata.", "No maps downloaded yet."), color = pal.textDim, fontSize = 13.sp)
        packs.forEach { p -> PackRow(vm, p) { confirmDel = p } }
        Text(tr("Senza rete funzionano: mappa, ricerca di luoghi e indirizzi, calcolo e ricalcolo dei percorsi, navigazione, registrazione. Satellite e topografica: restano disponibili le zone già viste (i fornitori non consentono lo scaricamento in blocco).",
            "Offline you get: map, place and address search, routing and rerouting, navigation, recording. Satellite and topo: areas you've already viewed stay available (providers don't allow bulk download)."),
            color = pal.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
    }

    if (askName) {
        var name by remember { mutableStateOf(Core.where.value?.municipality ?: tr("Area", "Area")) }
        AlertDialog(onDismissRequest = { askName = false },
            title = { Text(tr("Nome della mappa", "Map name")) },
            text = { OutlinedTextField(name, { name = it }, singleLine = true) },
            confirmButton = {
                TextButton({ vm.downloadArea(name.ifBlank { tr("Area", "Area") }, circle, radiusKm * 1000.0, if (detail) 14 else 13, density); askName = false }) { Text(tr("Scarica", "Download")) }
            },
            dismissButton = { TextButton({ askName = false }) { Text(tr("Annulla", "Cancel")) } })
    }
    confirmDel?.let { p ->
        AlertDialog(onDismissRequest = { confirmDel = null },
            title = { Text(tr("Eliminare \"${p.name}\"?", "Delete \"${p.name}\"?")) },
            text = { Text(tr("Libera ", "Frees ") + "${p.bytes / 1_048_576} MB.") },
            confirmButton = { TextButton({ vm.offline.deletePack(p); confirmDel = null }) { Text(tr("Elimina", "Delete"), color = pal.danger) } },
            dismissButton = { TextButton({ confirmDel = null }) { Text(tr("Annulla", "Cancel")) } })
    }
}

@Composable
private fun PackRow(vm: MainVm, p: OfflinePack, onDelete: () -> Unit) {
    val pal = LocalPal.current
    val (icon, label) = when (p.kind) {
        "route" -> "🛣️" to tr("Percorso", "Route") + (p.meta?.optDouble("buf")?.takeIf { !it.isNaN() }?.let { " ±${(it / 1000).toInt()} km" } ?: "")
        "circle" -> "◯" to tr("Area circolare", "Circle area")
        else -> "▭" to tr("Area", "Area")
    }
    Column(Modifier.padding(vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(pal.surfaceLo).padding(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(icon, fontSize = 18.sp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(p.name, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                Text(label + " · ${p.bytes / 1_048_576} MB · " +
                    (if (p.complete) tr("pronta", "ready") else "${(p.progress * 100).toInt()}%") + " · " +
                    SimpleDateFormat("dd/MM/yy", Locale.ITALY).format(Date(p.created)), color = pal.textDim, fontSize = 12.sp, maxLines = 1)
            }
        }
        if (!p.complete) LinearProgressIndicator(progress = { p.progress }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp))
        // percorsi e ricerca senza rete (strade e luoghi OSM)
        val ds by com.tachionx.polaris.offline.OfflineData.status.collectAsState()
        ds[p.id]?.let { d ->
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "🧭 " + when {
                        d.done -> tr("Percorsi e ricerca offline pronti · ", "Offline routing & search ready · ") + d.level
                        d.error != null -> tr("Percorsi offline: ", "Offline routing: ") + d.error
                        else -> tr("Strade e luoghi per l'uso offline… ", "Roads & places for offline use… ") + "${(d.progress * 100).toInt()}%"
                    },
                    color = if (d.error != null && !d.done) pal.danger else pal.textDim, fontSize = 12.sp, modifier = Modifier.weight(1f), maxLines = 2,
                )
                if (d.error != null && !d.done && !d.running) Text(tr("Riprova", "Retry"), color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.clickable { com.tachionx.polaris.offline.OfflineData.retry(p.id) }.padding(start = 8.dp))
            }
        }
        Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Text(tr("Mostra", "Show"), color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { vm.showPack(p) })
            if (p.kind == "route") Text(tr("Naviga", "Navigate"), color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { vm.navigatePack(p) })
            Spacer(Modifier.weight(1f))
            Text(tr("Elimina", "Delete"), color = pal.danger, fontSize = 14.sp, modifier = Modifier.clickable(onClick = onDelete))
        }
    }
}
