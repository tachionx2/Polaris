package com.tachionx.polaris.ui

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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.ev.Charger
import com.tachionx.polaris.net.Overpass
import com.tachionx.polaris.util.Geo
import kotlin.math.roundToInt

private fun stopsText(n: Int) = if (n == 1) tr("1 sosta", "1 stop") else tr("$n soste", "$n stops")

/** Riquadro dell'auto elettrica nell'anteprima: carica alla partenza, carica all'arrivo, viaggi proposti e soste di ricarica. */
@Composable
fun EvPreviewCard(vm: MainVm) {
    val pal = LocalPal.current
    val card by vm.ev.card.collectAsState()
    val p by vm.settings.state.collectAsState()
    val c = card ?: return
    Column(
        Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(16.dp)).background(pal.surfaceLo.copy(alpha = 0.6f))
            .border(1.dp, pal.line, RoundedCornerShape(16.dp)).padding(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("🔋 " + tr("Carica alla partenza", "Charge at start"), color = pal.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Step("−", "btn:evminus") { vm.ev.setSoc(p.evSoc - 5) }
            Text("${p.evSoc}%", color = pal.accent, fontSize = 17.sp, fontWeight = FontWeight.Bold, style = Num,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.ev.dialog.value = true }.testTag("btn:evsoc").padding(horizontal = 10.dp, vertical = 4.dp))
            Step("+", "btn:evplus") { vm.ev.setSoc(p.evSoc + 5) }
        }
        if (c.busy != null) {
            Row(Modifier.padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                Text("  " + c.busy, color = pal.textDim, fontSize = 13.sp)
            }
            return@Column
        }
        c.arrive?.let { a ->
            Text(
                (if (a > 0 && c.stops.none { it.arrive <= 0 }) tr("Arrivo con il $a%", "Arrive with $a%") else tr("La carica non basta per arrivare", "Not enough charge to arrive")) +
                    "  ·  " + String.format(java.util.Locale.ITALY, if (c.kwh < 10) "%.1f kWh" else "%.0f kWh", c.kwh),
                color = if (c.low) pal.danger else pal.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 6.dp),
            )
        }
        if (c.options.size > 1) Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            c.options.forEach { o ->
                Pill("${o.kind.label} · ${stopsText(o.stops.size)} · ${o.chargeMin.roundToInt()} min", selected = o.kind == c.chosen, emoji = o.kind.emoji) { vm.ev.choose(o.kind) }
            }
        }
        c.stops.forEach { s ->
            Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(10.dp)).clickable { vm.map?.moveTo(s.ll, 15.0) }, verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(24.dp).clip(CircleShape).background(pal.good), contentAlignment = Alignment.Center) { Text("⚡", fontSize = 12.sp) }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(s.name, color = pal.text, fontSize = 14.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        (if (s.arrive <= 0) tr("non ci arrivi con la carica attuale", "out of reach with the current charge")
                        else tr("arrivo ${s.arrive}% → ${s.depart}% · ${s.minutes} min", "arrive ${s.arrive}% → ${s.depart}% · ${s.minutes} min")) + " · " +
                            Charger.kwText(s.kw) + " " + s.plug + (if (s.known) "" else tr(" (potenza stimata)", " (estimated power)")),
                        color = if (s.arrive < p.evMinPct) pal.danger else pal.textDim, fontSize = 12.sp,
                    )
                    s.live?.let { Text(tr("adesso: ", "now: ") + it, color = pal.textDim, fontSize = 12.sp) }
                }
            }
        }
        if (c.stops.isNotEmpty()) Text(
            tr("Guida ", "Driving ") + Geo.formatDuration(c.driveS) + " + " + tr("ricariche ", "charging ") + "${c.chargeMin} min = " +
                Geo.formatDuration(c.driveS + c.chargeMin * 60.0) + " · " + tr("arrivo ", "arrive ") + Geo.formatClock(System.currentTimeMillis() + ((c.driveS + c.chargeMin * 60.0) * 1000).toLong()),
            color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
        )
        c.note?.let { Text(it, color = pal.warn, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
        if (c.manual || (c.low && c.options.isEmpty())) Row(Modifier.padding(top = 8.dp)) {
            Pill(tr("Ricalcola soste", "Recompute stops"), emoji = "↻") { vm.ev.recompute() }
        }
    }
}

@Composable
private fun Step(sign: String, tag: String, onClick: () -> Unit) {
    val pal = LocalPal.current
    Box(Modifier.size(34.dp).clip(CircleShape).background(pal.surfaceLo).border(1.dp, pal.line, CircleShape).clickable(onClick = onClick).testTag(tag), contentAlignment = Alignment.Center) {
        Text(sign, color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.Bold)
    }
}

/** Batteria in basso sulla mappa: carica stimata adesso e, in viaggio, quella all'arrivo alla prossima tappa. Un tocco apre i dettagli. */
@Composable
fun EvChip(vm: MainVm, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    val p by vm.settings.state.collectAsState()
    val n by vm.ev.nav.collectAsState()
    val low = n?.low == true
    Row(
        modifier.satin(pal, RoundedCornerShape(50)).clip(RoundedCornerShape(50)).clickable { vm.ev.dialog.value = true }.testTag("btn:evchip")
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // in viaggio su due righe (carica ora, carica all'arrivo alla prossima tappa): resta stretta accanto agli altri pulsanti
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("🔋 ${n?.soc ?: p.evSoc}%", color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Bold, style = Num, maxLines = 1, softWrap = false)
            n?.next?.let { a -> Text("${if (n?.nextCharge == true) "⚡" else "→"} $a%", color = if (low) pal.danger else pal.textDim, fontSize = 12.sp, fontWeight = FontWeight.Medium, style = Num, maxLines = 1, softWrap = false) }
        }
        if (n?.busy == true) { Spacer(Modifier.width(6.dp)); CircularProgressIndicator(Modifier.size(14.dp), strokeWidth = 2.dp) }
    }
}

/** Carica attuale (da correggere quando serve), autonomia, previsioni in viaggio e ricerca di un'altra colonnina. */
@Composable
fun EvDialog(vm: MainVm) {
    val pal = LocalPal.current
    val p by vm.settings.state.collectAsState()
    val n by vm.ev.nav.collectAsState()
    var soc by remember { mutableStateOf((n?.soc ?: p.evSoc).toFloat()) }
    fun close(apply: Boolean) {
        if (apply && soc.roundToInt() != (n?.soc ?: p.evSoc)) vm.ev.setSoc(soc.roundToInt())
        vm.ev.dialog.value = false
    }
    AlertDialog(
        onDismissRequest = { close(false) },
        title = { Text("🔋 " + tr("Carica della batteria", "Battery charge")) },
        text = {
            Column {
                Row {
                    Text(tr("Carica attuale", "Current charge"), color = pal.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                    Text("${soc.roundToInt()}%", color = pal.accent, fontSize = 17.sp, fontWeight = FontWeight.Bold, style = Num)
                }
                Slider(soc, { soc = it }, valueRange = 1f..100f, modifier = Modifier.testTag("btn:evslider"),
                    colors = androidx.compose.material3.SliderDefaults.colors(thumbColor = pal.accent, activeTrackColor = pal.accent))
                Text(tr("Polaris non legge la batteria dell'auto: imposta qui il valore del cruscotto. In viaggio la carica cala da sola secondo i consumi stimati.",
                    "Polaris can't read the car's battery: set the dashboard value here. While driving it decreases by itself following the estimated consumption."),
                    color = pal.textDim, fontSize = 12.sp)
                Text(tr("Autonomia stimata: circa ${vm.ev.rangeKm()} km", "Estimated range: about ${vm.ev.rangeKm()} km"), color = pal.text, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
                val x = n
                if (x != null) {
                    x.next?.let { a -> if (x.nextName != null) Text((if (x.nextCharge) "⚡ " else "📍 ") + x.nextName + tr(": arrivo con il $a%", ": arrive with $a%"),
                        color = if (a < p.evMinPct) pal.danger else pal.text, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp)) }
                    x.live?.let { Text(it.text, color = pal.textDim, fontSize = 13.sp) }
                    x.dest?.let { a -> Text(tr("Destinazione: arrivo con il $a%", "Destination: arrive with $a%"), color = if (a < p.evMinPct) pal.danger else pal.text, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp)) }
                    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (x.nextCharge) Pill(tr("Altra colonnina", "Another charger"), emoji = "🔁") { close(true); vm.ev.replan(skipNext = true) }
                        Pill(tr("Ricalcola soste", "Recompute stops"), emoji = "↻") { close(true); vm.ev.replan(skipNext = false) }
                    }
                } else {
                    Toggle(tr("Autonomia sulla mappa", "Range on the map"),
                        tr("Cerchio verde: fin dove arrivi tenendo la riserva. Tratteggiato: a batteria vuota. In linea d'aria, indicativo.",
                            "Green circle: how far you get keeping the reserve. Dashed: with an empty battery. Straight-line, indicative."),
                        p.evRange) { v -> vm.settings.update { it.copy(evRange = v) } }
                    Row(Modifier.padding(top = 6.dp)) {
                        Pill(tr("Colonnine vicine", "Chargers nearby"), emoji = "🔌") {
                            close(true); Overpass.categories.firstOrNull { it.id == "charge" }?.let { vm.searchCategory(it) }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ close(true) }) { Text("OK") } },
        dismissButton = { TextButton({ close(false) }) { Text(tr("Annulla", "Cancel")) } },
    )
}

/** Filtri dell'elenco colonnine. */
@Composable
fun EvFilterRow(vm: MainVm) {
    val f by vm.ev.filter.collectAsState()
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Pill(tr("Tutte", "All"), selected = f == "all") { vm.setEvFilter("all") }
        if (vm.ev.on) Pill(tr("Per la mia auto", "For my car"), emoji = "✅", selected = f == "ok") { vm.setEvFilter("ok") }
        Pill(tr("Rapide", "Fast"), emoji = "⚡", selected = f == "fast") { vm.setEvFilter("fast") }
        Pill(tr("Ultra ≥ 150 kW", "Ultra ≥ 150 kW"), emoji = "🚀", selected = f == "ultra") { vm.setEvFilter("ultra") }
    }
}

/** Nella scheda di una colonnina: posti liberi (se disponibili) e cosa c'è nei dintorni per la sosta. */
@Composable
fun EvPlaceExtras(vm: MainVm, place: com.tachionx.polaris.net.Place) {
    val pal = LocalPal.current
    val p by vm.settings.state.collectAsState()
    val ch = remember(place) { com.tachionx.polaris.ev.Chargers.byId(place.tags["ev"]) }
    var live by remember(place) { mutableStateOf<com.tachionx.polaris.ev.Live?>(null) }
    androidx.compose.runtime.LaunchedEffect(place, p.tomtomKey) { if (ch != null && p.tomtomKey.isNotBlank()) live = com.tachionx.polaris.ev.Chargers.live(ch, p.tomtomKey) }
    live?.let { Text(it.text, color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp)) }
    if (ch != null && vm.ev.on) {
        val use = remember(place, p.evPlugs, p.evDcKw, p.evAcKw, p.evTesla) { ch.usable(com.tachionx.polaris.ev.EvCar.of(p)) }
        Text(if (use != null) tr("✅ Adatta alla tua auto: ", "✅ Fits your car: ") + use.plug.label + tr(" fino a ", " up to ") + Charger.kwText(use.kw)
            else if (ch.unknown) tr("❔ Prese non indicate nei dati: da verificare sul posto", "❔ Plugs not stated in the data: check on site")
            else tr("⛔ Nessuna presa adatta alla tua auto", "⛔ No plug matching your car"),
            color = if (use != null) pal.good else if (ch.unknown) pal.textDim else pal.danger, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
    }
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(tr("Durante la sosta:", "While charging:"), color = pal.textDim, fontSize = 12.sp)
        listOf("cafe", "food", "toilet", "super").forEach { id ->
            Overpass.categories.firstOrNull { it.id == id }?.let { c -> Pill(c.label, emoji = c.emoji) { vm.close(); vm.searchCategory(c, here = true) } }
        }
    }
}
