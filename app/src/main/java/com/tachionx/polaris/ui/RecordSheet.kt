package com.tachionx.polaris.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.LiveShare
import com.tachionx.polaris.track.Activity
import com.tachionx.polaris.track.Sport
import com.tachionx.polaris.track.Sports
import com.tachionx.polaris.track.Analysis
import com.tachionx.polaris.track.RecSession
import kotlinx.coroutines.delay

val FriendColor = Color(0xFF7B4FD6)

/** Formato cronometro: h:mm:ss oppure m:ss.d sotto l'ora. */
fun chrono(ms: Long, tenths: Boolean = true): String {
    val s = ms / 1000
    val h = s / 3600; val m = (s % 3600) / 60; val sec = s % 60
    return when {
        h > 0 -> "%d:%02d:%02d".format(h, m, sec)
        tenths -> "%d:%02d.%d".format(m, sec, (ms % 1000) / 100)
        else -> "%d:%02d".format(m, sec)
    }
}

fun preciseDist(m: Double): String = if (m < 1000) "${m.toInt()} m" else String.format(java.util.Locale.ITALY, "%.2f km", m / 1000)

/** Velocità nel formato dello sport: passo (min/km) per corsa e cammino, km/h per gli altri. */
fun speedText(kmh: Double, act: Activity): String = if (act.pace) Activity.pace(kmh) + " /km" else "${kmh.toInt()} km/h"

/**
 * Scheda Registra: chi registrare (me / l'amico che mi condivide la posizione), sport, traguardo automatico;
 * con le registrazioni attive mostra cronometro, giri, pausa e stop per ciascuna, ben separate.
 */
@Composable
fun RecordSheet(vm: MainVm) {
    val pal = LocalPal.current
    val self by Core.recorder.self.collectAsState()
    val friendRec by Core.recorder.friend.collectAsState()
    val following by LiveShare.following.collectAsState()
    val friend by LiveShare.friend.collectAsState()
    val forFriend by vm.recForFriend.collectAsState()
    val p by vm.settings.state.collectAsState()
    var act by remember { mutableStateOf(vm.recActivity()) }
    var gate by remember { mutableStateOf(p.recGate) }
    var picking by remember { mutableStateOf(false) }
    val allTracks by Core.store.all.collectAsState()
    if (picking) SportPicker(act.id, onDismiss = { picking = false }) { act = it; picking = false }

    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
        Text(tr("Registra", "Record"), color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)

        self?.let { SessionCard(vm, it) }
        friendRec?.let { SessionCard(vm, it) }

        val canSelf = self == null
        val canFriend = friendRec == null && following
        if (canSelf || canFriend) {
            SectionTitle(if (self != null || friendRec != null) tr("Avvia un'altra registrazione", "Start another recording") else tr("Chi vuoi registrare?", "Who do you want to record?"))
            val target = if (!canSelf) true else if (!canFriend) false else forFriend
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                WhoCard("📱", tr("Me stesso", "Myself"), tr("GPS di questo telefono", "This phone's GPS"),
                    selected = !target, enabled = canSelf, Modifier.weight(1f)) { vm.recForFriend.value = false }
                WhoCard("👤", friend?.name ?: tr("Un amico", "A friend"),
                    when {
                        friendRec != null -> tr("già in registrazione", "already recording")
                        following -> tr("dalla sua posizione live", "from their live location")
                        else -> tr("apri il suo link live", "open their live link")
                    },
                    selected = target, enabled = canFriend, Modifier.weight(1f), accent = FriendColor) { vm.recForFriend.value = true }
            }
            if (!following && canSelf) Text(
                tr("Per registrare un amico (es. allenatore → pilota): lui condivide la posizione live da Polaris, possibilmente in modalità gara, e tu apri il suo link.",
                    "To record a friend (e.g. coach → rider): they share their live location from Polaris, ideally in race mode, and you open their link."),
                color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp),
            )

            SectionTitle(tr("Attività", "Activity"))
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(pal.surfaceLo)
                    .border(1.dp, pal.line, RoundedCornerShape(16.dp)).clickable { picking = true }
                    .testTag("sport:pick").padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(act.emoji, fontSize = 22.sp)
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(act.label, color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (act.id == com.tachionx.polaris.track.Sports.AUTO.id) tr("Registra qualsiasi cosa: lo sport si riconosce alla fine", "Records anything: the sport is detected at the end")
                        else tr("Filtri e statistiche per ", "Filters & stats tuned for ") + act.profile.label.lowercase(),
                        color = pal.textDim, fontSize = 12.sp, maxLines = 2,
                    )
                }
                Text(tr("Cambia", "Change"), color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            }
            val recent = remember(allTracks) { allTracks.mapNotNull { it.sport }.filter { it.group >= 0 }.distinctBy { it.id }.take(4) }
            if (recent.isNotEmpty()) Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                (listOf(com.tachionx.polaris.track.Sports.AUTO) + recent).distinctBy { it.id }.take(4).forEach { sp ->
                    Pill(sp.label, selected = sp.id == act.id, emoji = sp.emoji) { act = sp }
                }
            }
            Toggle(tr("Giro automatico al traguardo", "Auto lap at the finish line"),
                tr("Facoltativo, solo per circuiti e anelli: il punto di partenza diventa il traguardo. Per percorsi da A a B lascialo spento. Il pulsante Giro resta comunque a disposizione.",
                    "Optional, for circuits and loops only: the start point becomes the finish line. Leave it off for A-to-B routes. The Lap button is always available anyway."),
                gate) { gate = it }
            PrimaryBtn(
                if (target) tr("Registra ", "Record ") + (friend?.name ?: tr("l'amico", "friend")) else tr("Avvia registrazione", "Start recording"),
                Modifier.fillMaxWidth().padding(top = 8.dp), color = if (target) FriendColor else null,
            ) {
                if (target) vm.startRecFriend(act, gate) else vm.startRecSelf(act, gate)
            }
        }
    }
}

@Composable
private fun WhoCard(emoji: String, title: String, sub: String, selected: Boolean, enabled: Boolean, modifier: Modifier, accent: Color? = null, onClick: () -> Unit) {
    val pal = LocalPal.current
    val c = accent ?: pal.accent
    Column(
        modifier.clip(RoundedCornerShape(16.dp))
            .background(if (selected && enabled) c.copy(alpha = 0.16f) else pal.surfaceLo)
            .border(if (selected && enabled) 2.dp else 1.dp, if (selected && enabled) c else pal.line, RoundedCornerShape(16.dp))
            .clickable(enabled = enabled, onClick = onClick)
            .testTag("who:$title")
            .padding(12.dp),
    ) {
        Text(emoji, fontSize = 22.sp)
        Text(title, color = if (enabled) pal.text else pal.textDim, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        Text(sub, color = pal.textDim, fontSize = 11.sp, maxLines = 2)
    }
}

/** Una registrazione attiva: cronometro, giro in corso, ultimi giri, pausa, giro, stop. */
@Composable
private fun SessionCard(vm: MainVm, r: RecSession) {
    val pal = LocalPal.current
    val live by r.live.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(r.id) { while (true) { now = System.currentTimeMillis(); delay(100) } }
    var confirmStop by remember { mutableStateOf(false) }
    val c = if (r.isMe) pal.danger else FriendColor
    val lapStart = live.laps.lastOrNull() ?: r.startedAt
    Column(
        Modifier.padding(top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(pal.surfaceLo)
            .border(1.5.dp, c.copy(alpha = 0.6f), RoundedCornerShape(18.dp)).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(10.dp).clip(CircleShape).background(if (live.paused) pal.warn else c))
            Spacer(Modifier.width(8.dp))
            Text((if (r.isMe) tr("Tu", "You") else "👤 " + r.subject) + " · " + r.sport.emoji + " " + r.sport.label,
                color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f), maxLines = 1)
            if (live.paused) Text(tr("IN PAUSA", "PAUSED"), color = pal.warn, fontSize = 12.sp, fontWeight = FontWeight.Bold)
        }
        if (!r.isMe) {
            val age = if (live.lastAt > 0) (now - live.lastAt) / 1000 else -1
            Text(if (age < 0) tr("In attesa della prima posizione…", "Waiting for first position…") else if (age > 15) tr("⚠️ nessun dato da ${age}s", "⚠️ no data for ${age}s") else tr("Segnale live ok", "Live signal ok"),
                color = if (age in 0..15) pal.textDim else pal.warn, fontSize = 11.sp)
        }
        Text(chrono(r.activeMs(now), tenths = false), color = pal.text, fontSize = 44.sp, fontWeight = FontWeight.Bold, style = Num)
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Stat(tr("Distanza", "Distance"), preciseDist(live.distanceM), Modifier.weight(1f))
            Stat(if (r.activity.pace) tr("Passo", "Pace") else tr("Velocità", "Speed"), speedText(live.curKmh, r.activity), Modifier.weight(1f))
            Stat("Max", "${live.maxKmh.toInt()} km/h", Modifier.weight(0.8f))
        }
        if (live.laps.isNotEmpty() || r.gate != null) {
            Spacer(Modifier.height(6.dp))
            val laps = (listOf(r.startedAt) + live.laps).zipWithNext { a, b -> (b - a) / 1000.0 }
            val best = laps.minOrNull()
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(tr("Giro ", "Lap ") + (live.laps.size + 1), color = pal.textDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
                Text(chrono(now - lapStart), color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, style = Num)
            }
            laps.withIndex().toList().takeLast(4).reversed().forEach { (i, s) ->
                val prev = laps.getOrNull(i - 1)
                Row(Modifier.padding(vertical = 1.dp)) {
                    Text("${i + 1}", color = pal.textDim, fontSize = 13.sp, modifier = Modifier.width(28.dp))
                    Text(Analysis.fmtLap(s), color = if (s == best) pal.good else pal.text, fontSize = 14.sp,
                        fontWeight = if (s == best) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1f))
                    if (prev != null) Text((if (s - prev >= 0) "+" else "−") + Analysis.fmtLap(kotlin.math.abs(s - prev)),
                        color = if (s <= prev) pal.good else pal.danger, fontSize = 12.sp)
                    if (s == best) Text("  🏆", fontSize = 12.sp)
                }
            }
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PrimaryBtn(tr("⏱ Giro", "⏱ Lap"), Modifier.weight(1.3f), color = if (r.isMe) null else FriendColor) { vm.lap(r) }
            SecondaryBtn(if (live.paused) tr("Riprendi", "Resume") else tr("Pausa", "Pause"), Modifier.weight(1f)) { r.togglePause() }
            PrimaryBtn(tr("Stop", "Stop"), Modifier.weight(1f), color = pal.danger) { confirmStop = true }
        }
    }
    if (confirmStop) AlertDialog(
        onDismissRequest = { confirmStop = false },
        title = { Text(tr("Fermare e salvare?", "Stop and save?")) },
        text = { Text((if (r.isMe) tr("La tua registrazione", "Your recording") else tr("La registrazione di ", "Recording of ") + r.subject) +
            tr(" viene salvata in Tracce con tutte le statistiche.", " is saved in Tracks with all statistics.")) },
        confirmButton = { TextButton({ confirmStop = false; vm.stopRec(r) }) { Text(tr("Ferma e salva", "Stop & save"), color = pal.danger) } },
        dismissButton = { TextButton({ confirmStop = false }) { Text(tr("Continua", "Keep going")) } },
    )
}

/** Scelta dello sport: ricerca + elenco per gruppi. Un'unica finestra, nessun pulsante in più sullo schermo. */
@Composable
fun SportPicker(current: String?, onDismiss: () -> Unit, onPick: (Sport) -> Unit) {
    val pal = LocalPal.current
    var q by remember { mutableStateOf("") }
    val list = remember(q) { Sports.search(q) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(tr("Che attività?", "Which activity?")) },
        text = {
            Column {
                androidx.compose.material3.OutlinedTextField(q, { q = it }, singleLine = true, placeholder = { Text(tr("Cerca: sci, kayak, cavallo…", "Search: ski, kayak, horse…")) },
                    modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(14.dp))
                androidx.compose.foundation.lazy.LazyColumn(Modifier.padding(top = 8.dp).height(380.dp)) {
                    var lastGroup = -2
                    list.forEach { sp ->
                        if (sp.group != lastGroup && q.isBlank()) {
                            val g = sp.group
                            lastGroup = g
                            if (g >= 0) item(key = "g$g") { SectionTitle(Sports.groupLabel(g)) }
                        }
                        item(key = sp.id) {
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                                    .background(if (sp.id == current) pal.accent.copy(alpha = 0.15f) else Color.Transparent)
                                    .clickable { onPick(sp) }.testTag("sport:${sp.id}").padding(horizontal = 8.dp, vertical = 10.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(sp.emoji, fontSize = 20.sp, modifier = Modifier.width(34.dp))
                                Text(sp.label, color = pal.text, fontSize = 15.sp, modifier = Modifier.weight(1f))
                                if (sp.id == Sports.AUTO.id) Text(tr("consigliata", "default"), color = pal.textDim, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(tr("Chiudi", "Close")) } },
    )
}
