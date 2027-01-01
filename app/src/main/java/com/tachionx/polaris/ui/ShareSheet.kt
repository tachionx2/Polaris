package com.tachionx.polaris.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.LiveShare
import com.tachionx.polaris.util.Geo
import kotlinx.coroutines.delay

/** Scheda "Condividi": posizione in tempo reale (con ETA e itinerario), posizione attuale, luogo scelto. */
@Composable
fun ShareSheet(vm: MainVm) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val session by LiveShare.session.collectAsState()
    val lastSent by LiveShare.lastSent.collectAsState()
    val place by vm.sharePlace.collectAsState()
    val nav by Core.nav.state.collectAsState()
    val p by vm.settings.state.collectAsState()
    var minutes by remember { mutableStateOf<Int?>(if (nav.active) null else 60) }
    var untilArrival by remember { mutableStateOf(nav.active) }
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(5000); tick++ } }

    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
        Text(tr("Condividi", "Share"), color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)

        // Tragitto in preparazione o in corso: tappe in ordine, da riaprire in Polaris o in Google Maps
        val routeStops = remember(nav.active, nav.stops, vm.destinations.collectAsState().value) { vm.shareableRoute()?.second }
        if (!routeStops.isNullOrEmpty()) {
            SectionTitle("🧭 " + tr("Questo tragitto", "This route") + " · " + routeStops.size + " " +
                (if (routeStops.size == 1) tr("destinazione", "destination") else tr("tappe", "stops")))
            Text(tr("Chi lo riceve apre le stesse tappe nello stesso ordine, in Polaris o in Google Maps, e parte dalla propria posizione. " +
                "Il file contiene anche il tracciato esatto calcolato ora.",
                "The receiver opens the same stops in the same order, in Polaris or Google Maps, starting from their own position. " +
                "The file also holds the exact line computed now."), color = pal.textDim, fontSize = 12.sp)
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryBtn(tr("Link · WhatsApp", "Link · WhatsApp"), Modifier.weight(1f)) { vm.routeShareText()?.let { Actions.whatsappText(ctx, it) } }
                SecondaryBtn(tr("Link · altre app", "Link · other apps"), Modifier.weight(1f)) { vm.routeShareText()?.let { Actions.shareText(ctx, it, tr("Tragitto", "Route")) } }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryBtn(tr("File GPX", "GPX file"), Modifier.weight(1f)) { vm.routeShareFile("gpx")?.let { Actions.shareFile(ctx, it, "application/gpx+xml") } }
                SecondaryBtn(tr("File KML (Google)", "KML file (Google)"), Modifier.weight(1f)) { vm.routeShareFile("kml")?.let { Actions.shareFile(ctx, it, "application/vnd.google-earth.kml+xml") } }
            }
        }

        SectionTitle("📡 " + tr("Posizione in tempo reale", "Live location"))
        val s = session
        if (s == null) {
            Text(
                tr("Chi riceve il link vede sulla mappa dove sei, aggiornato di continuo, con orario d'arrivo e distanza se stai navigando. Funziona nel browser (anche senza Polaris) e in Polaris. Posizioni cifrate end-to-end.",
                    "Whoever gets the link sees where you are on a live map, with arrival time and distance while navigating. Works in any browser (no Polaris needed) and in Polaris. End-to-end encrypted."),
                color = pal.textDim, fontSize = 12.sp,
            )
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (nav.active) Pill(tr("Fino all'arrivo", "Until arrival"), selected = untilArrival, emoji = "🏁") { untilArrival = true; minutes = null }
                listOf(15, 60, 180).forEach { m ->
                    Pill(if (m < 60) "$m min" else "${m / 60} " + tr(if (m == 60) "ora" else "ore", if (m == 60) "hour" else "hours"), selected = !untilArrival && minutes == m) { untilArrival = false; minutes = m }
                }
                Pill(tr("Finché la fermo", "Until I stop"), selected = !untilArrival && minutes == null) { untilArrival = false; minutes = null }
            }
            OutlinedTextField(
                p.shareName, { v -> vm.settings.update { it.copy(shareName = v.take(30)) } },
                label = { Text(tr("Il tuo nome (visibile a chi ti segue)", "Your name (shown to followers)")) },
                singleLine = true, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp),
            )
            FastToggle(p.shareFast) { on -> vm.settings.update { it.copy(shareFast = on) } }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryBtn("WhatsApp", Modifier.weight(1f)) {
                    vm.startLive(minutes, untilArrival)?.let { Actions.whatsappText(ctx, vm.liveMessage(it)) }
                }
                SecondaryBtn(tr("Altre app", "Other apps"), Modifier.weight(1f)) {
                    vm.startLive(minutes, untilArrival)?.let { Actions.shareText(ctx, vm.liveMessage(it), tr("Posizione in tempo reale", "Live location")) }
                }
            }
        } else {
            val elapsed = (System.currentTimeMillis() - s.startedAt) / 1000.0 + tick * 0
            Text(tr("🟢 Condivisione attiva da ", "🟢 Sharing for ") + Geo.formatDuration(elapsed), color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
            Text(
                when {
                    s.untilArrival -> tr("Si ferma all'arrivo", "Stops on arrival")
                    s.until != null -> tr("Si ferma alle ", "Stops at ") + Geo.formatClock(s.until)
                    else -> tr("Finché non la interrompi", "Until you stop it")
                } + (lastSent?.let { tr(" · ultimo invio ", " · last sent ") + Geo.formatClock(it) } ?: tr(" · connessione…", " · connecting…")),
                color = pal.textDim, fontSize = 12.sp,
            )
            FastToggle(s.fast) { on -> LiveShare.setFast(on); vm.settings.update { it.copy(shareFast = on) } }
            Row(Modifier.fillMaxWidth().padding(top = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryBtn(tr("Reinvia link", "Resend link"), Modifier.weight(1f)) { Actions.shareText(ctx, vm.liveMessage(s)) }
                PrimaryBtn(tr("Interrompi", "Stop"), Modifier.weight(1f), color = pal.danger) { vm.stopLive() }
            }
        }

        SectionTitle("📍 " + tr("Posizione attuale (una volta)", "Current location (once)"))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn("WhatsApp", Modifier.weight(1f)) { Actions.whatsappPosition(ctx) }
            SecondaryBtn(tr("Altre app", "Other apps"), Modifier.weight(1f)) { Actions.sharePosition(ctx) }
        }
        place?.let { pl ->
            SectionTitle("🏷️ " + pl.title)
            SecondaryBtn(tr("Condividi questo luogo", "Share this place"), Modifier.fillMaxWidth()) {
                Actions.shareText(ctx, "${pl.title}\n${pl.detail}\nhttps://maps.google.com/?q=${pl.ll}\n${Geo.dms(pl.ll)}".replace("\n\n", "\n"))
            }
        }
    }
}

@Composable
private fun FastToggle(on: Boolean, onChange: (Boolean) -> Unit) = Toggle(
    "⚡ " + tr("Modalità gara / allenamento", "Race / training mode"),
    tr("Aggiorna ogni secondo: chi ti segue (es. l'allenatore) può registrarti con tempi sul giro precisi. Usa un po' più batteria e dati.",
        "Updates every second: followers (e.g. your coach) can record you with precise lap times. Uses a bit more battery and data."),
    on, onChange,
)
