package com.tachionx.polaris.ui

import android.Manifest
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.fitness.Fitness
import com.tachionx.polaris.fitness.Steps
import com.tachionx.polaris.track.TrackKind
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

private fun fmtInt(n: Long) = "%,d".format(n).replace(',', '.')

/**
 * Fitness facoltativo: passi, km, calorie, minuti attivi per giorno/settimana/mese/anno,
 * obiettivi e sessioni registrate. Tutto spento finché non lo attivi; spegnendolo non consuma nulla.
 */
@Composable
fun FitnessSheet(vm: MainVm) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val p by vm.settings.state.collectAsState()
    val ver by Steps.version.collectAsState()
    val tracks by Core.store.all.collectAsState()
    var period by remember { mutableIntStateOf(0) } // 0 giorno · 1 settimana · 2 mese · 3 anno
    var offset by remember { mutableIntStateOf(0) }  // 0 = attuale, -1 = precedente…
    var editProfile by remember { mutableStateOf(false) }
    var note by remember { mutableStateOf<String?>(null) }
    val sensor = remember { Steps.available(ctx) }

    fun enable() {
        vm.settings.update { it.copy(fitnessOn = true) }
        Steps.schedule(ctx, true)
        if (vm.settings.value.fitnessLive) com.tachionx.polaris.fitness.FitnessService.start(ctx)
        Core.toast(tr("Fitness attivo", "Fitness on"))
    }
    val perm = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { res ->
        if (Build.VERSION.SDK_INT < 29 || res[Manifest.permission.ACTIVITY_RECOGNITION] == true || Steps.permitted(ctx)) enable()
        else note = tr("Senza il permesso \"Attività fisica\" il telefono non fornisce i passi.", "Without the \"Physical activity\" permission the phone won't share steps.")
    }
    // in tempo reale mentre la scheda è aperta (ogni passo)
    androidx.compose.runtime.DisposableEffect(p.fitnessOn) {
        if (p.fitnessOn) { Steps.readOnce(ctx); Steps.acquire(ctx, "ui") }
        onDispose { Steps.release(ctx, "ui") }
    }

    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp).verticalScroll(rememberScrollState())) {
        Text("Fitness", color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        if (!p.fitnessOn) {
            Text(
                tr("Facoltativo. Usa il contapassi dedicato del telefono (consumo minimo), che conta ogni passo anche ad app chiusa. Qui vedi passi, km e calorie in tempo reale; con il monitoraggio continuo anche in una notifica sempre aggiornata. Lo spegni quando vuoi.",
                    "Optional. Uses the phone's dedicated step counter (minimal power), which counts every step even with the app closed. Here you see steps, km and calories live; with continuous monitoring also in an always-updated notification. Turn it off any time."),
                color = pal.textDim, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp),
            )
            if (!sensor) Text(tr("Questo telefono non ha un contapassi: restano disponibili calorie e statistiche delle sessioni registrate.",
                "This phone has no step counter: calories and stats of recorded sessions are still available."), color = pal.warn, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            PrimaryBtn(tr("Attiva fitness", "Turn on fitness"), Modifier.fillMaxWidth().padding(top = 12.dp)) {
                val req = buildList {
                    if (Build.VERSION.SDK_INT >= 29) add(Manifest.permission.ACTIVITY_RECOGNITION)
                    if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
                }
                if (req.isEmpty()) enable() else perm.launch(req.toTypedArray())
            }
            note?.let { Text(it, color = pal.danger, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp)) }
            SectionTitle(tr("Profilo (facoltativo)", "Profile (optional)"))
            ProfileSummary(p) { editProfile = true }
        } else {
            Row(Modifier.padding(top = 8.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(tr("Giorno", "Day"), tr("Settimana", "Week"), tr("Mese", "Month"), tr("Anno", "Year")).forEachIndexed { i, l ->
                    Pill(l, selected = period == i) { period = i; offset = 0 }
                }
            }
            val (from, to, label) = remember(period, offset, ver) { range(period, offset) }
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text("‹", color = pal.accent, fontSize = 28.sp, modifier = Modifier.clickable { offset-- }.padding(horizontal = 10.dp))
                Text(label, color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
                Text("›", color = if (offset < 0) pal.accent else pal.line, fontSize = 28.sp, modifier = Modifier.clickable(enabled = offset < 0) { offset++ }.padding(horizontal = 10.dp))
            }
            val s = remember(from, to, ver) { Steps.between(from, to) }
            val walk = s[0] - s[1]
            val km = Fitness.kmFromSteps(p, walk, s[1])
            val stepKcal = Fitness.kcalFromSteps(p, walk, s[1])
            val sessions = remember(tracks, from, to) {
                tracks.filter { it.kind == TrackKind.RECORDED && it.subject == null && it.created in from until to && it.points.size > 1 }
            }
            val sessKcal = remember(sessions, p) { sessions.sumOf { t -> Fitness.kcalSession(p, t.act ?: com.tachionx.polaris.track.Activity.AUTO, t.stats()) } }
            val days = ((to - from) / 86_400_000.0).coerceAtLeast(1.0)
            val goalSteps = (p.goalSteps.toLong() * if (period == 0) 1 else days.toLong()).coerceAtLeast(1)

            Row(Modifier.padding(top = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                GoalRing((s[0].toFloat() / goalSteps).coerceIn(0f, 1f), fmtInt(s[0]), tr("passi", "steps"))
                Spacer(Modifier.width(18.dp))
                Column(Modifier.weight(1f)) {
                    Stat("Km", String.format(Locale.ITALY, "%.2f", km))
                    Spacer(Modifier.height(6.dp))
                    Stat(tr("Kcal attive", "Active kcal"), "${(stepKcal + sessKcal).toInt()}")
                    Spacer(Modifier.height(6.dp))
                    Stat(tr("Minuti attivi", "Active minutes"), "~${s[0] / 100}")
                }
            }
            if (period > 0) Text(tr("Media giornaliera: ", "Daily average: ") + fmtInt((s[0] / days).toLong()) + tr(" passi · ", " steps · ") +
                String.format(Locale.ITALY, "%.1f km", km / days), color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
            if (s[1] > 0) Text(tr("Di cui di corsa: ", "Running: ") + fmtInt(s[1]) + tr(" passi", " steps"), color = pal.textDim, fontSize = 12.sp)
            if (sessKcal > 0) Text(tr("Kcal attive = passi + sessioni registrate (", "Active kcal = steps + recorded sessions (") + "${sessKcal.toInt()} kcal)", color = pal.textDim, fontSize = 12.sp)

            SectionTitle(when (period) { 0 -> tr("Passi per ora", "Steps per hour"); 3 -> tr("Passi per mese", "Steps per month"); else -> tr("Passi per giorno", "Steps per day") })
            val bars = remember(from, to, period, ver) { buckets(period, from, to) }
            BarChart(bars.map { it.second.toFloat() }, bars.map { it.first }, if (period in 1..2) p.goalSteps.toFloat() else null)

            if (period == 0 && offset == 0) {
                val streak = remember(ver, p.goalSteps) { Steps.streak(p.goalSteps) }
                Text(
                    tr("Obiettivo: ", "Goal: ") + fmtInt(p.goalSteps.toLong()) + tr(" passi", " steps") +
                        (if (p.goalKm > 0) " · ${p.goalKm} km" else "") + (if (streak > 0) tr(" · serie: $streak giorni 🔥", " · streak: $streak days 🔥") else ""),
                    color = pal.text, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp),
                )
            }
            Fitness.bmr(p)?.let { b ->
                Text(tr("Metabolismo basale: ", "Basal metabolic rate: ") + "${b.toInt()} kcal/" + tr("giorno", "day") +
                    (if (period == 0) tr(" · consumo totale stimato: ", " · estimated total burn: ") +
                        "${(b * fractionOfDay(from, to) + stepKcal + sessKcal).toInt()} kcal" else ""), color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 6.dp))
            }

            if (sessions.isNotEmpty()) {
                SectionTitle(tr("Sessioni registrate", "Recorded sessions") + " (${sessions.size})")
                sessions.take(30).forEach { t ->
                    val st = remember(t.id) { t.stats() }
                    val kcal = Fitness.kcalSession(p, t.act ?: com.tachionx.polaris.track.Activity.AUTO, st)
                    Row(Modifier.fillMaxWidth().clickable { vm.openTrack(t) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(t.icon, fontSize = 18.sp)
                        Spacer(Modifier.width(10.dp))
                        Column(Modifier.weight(1f)) {
                            Text(t.sport?.label ?: t.name, color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                            Text(SimpleDateFormat("EEE d MMM HH:mm", Locale.ITALY).format(java.util.Date(t.created)) + " · " + preciseDist(st.distanceM) + " · " + hms(st.elapsedS) +
                                (if (kcal > 0) " · ${kcal.toInt()} kcal" else ""), color = pal.textDim, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                }
            }

            SectionTitle(tr("Profilo e obiettivi", "Profile & goals"))
            ProfileSummary(p) { editProfile = true }
            Toggle(tr("Monitoraggio continuo in tempo reale", "Continuous live monitoring"),
                if (p.fitnessLive) tr("Attivo: passi, km, calorie e obiettivo in una notifica sempre aggiornata, anche ad app chiusa. Spegnilo per risparmiare risorse.",
                    "On: steps, km, calories and goal in an always-updated notification, even with the app closed. Turn off to save resources.")
                else tr("Spento: tempo reale solo con l'app aperta; ad app chiusa lo storico si aggiorna ogni mezz'ora (consumo quasi nullo).",
                    "Off: live only with the app open; with the app closed the history updates every half hour (almost no power)."),
                p.fitnessLive) { v ->
                vm.settings.update { it.copy(fitnessLive = v) }
                if (v) com.tachionx.polaris.fitness.FitnessService.start(ctx) else com.tachionx.polaris.fitness.FitnessService.stop(ctx)
            }
            Toggle(tr("Notifiche obiettivi e record", "Goal and record notifications"), null, p.goalNotify) { v -> vm.settings.update { it.copy(goalNotify = v) } }
            SecondaryBtn(tr("Disattiva fitness", "Turn off fitness"), Modifier.fillMaxWidth().padding(top = 8.dp)) {
                vm.settings.update { it.copy(fitnessOn = false) }
                com.tachionx.polaris.fitness.FitnessService.stop(ctx)
                Steps.schedule(ctx, false)
                Core.toast(tr("Fitness spento: nessun monitoraggio in background", "Fitness off: no background monitoring"))
            }
            Text(tr("Lo storico resta sul telefono, non viene inviato a nessuno.", "History stays on the phone and is never sent anywhere."),
                color = pal.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        }
    }
    if (editProfile) ProfileDialog(vm) { editProfile = false }
}

@Composable
private fun ProfileSummary(p: com.tachionx.polaris.data.Prefs, onEdit: () -> Unit) {
    val pal = LocalPal.current
    val parts = listOfNotNull(
        when (p.sex) { "M" -> tr("Uomo", "Male"); "F" -> tr("Donna", "Female"); else -> null },
        p.age.takeIf { it > 0 }?.let { "$it " + tr("anni", "yrs") },
        p.heightCm.takeIf { it > 0 }?.let { "$it cm" },
        p.weightKg.takeIf { it > 0 }?.let { "$it kg" },
        tr("obiettivo ", "goal ") + fmtInt(p.goalSteps.toLong()) + tr(" passi", " steps") + if (p.goalKm > 0) " / ${p.goalKm} km" else "",
    )
    Row(Modifier.fillMaxWidth().clickable(onClick = onEdit).padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(parts.joinToString(" · "), color = pal.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
        Text(tr("Modifica", "Edit"), color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
}

@Composable
private fun ProfileDialog(vm: MainVm, onClose: () -> Unit) {
    val p = vm.settings.value
    var sex by remember { mutableStateOf(p.sex) }
    var age by remember { mutableStateOf(p.age.takeIf { it > 0 }?.toString() ?: "") }
    var h by remember { mutableStateOf(p.heightCm.takeIf { it > 0 }?.toString() ?: "") }
    var w by remember { mutableStateOf(p.weightKg.takeIf { it > 0 }?.toString() ?: "") }
    var gs by remember { mutableStateOf(p.goalSteps.toString()) }
    var gk by remember { mutableStateOf(p.goalKm.takeIf { it > 0 }?.toString() ?: "") }
    val num = KeyboardOptions(keyboardType = KeyboardType.Number)
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(tr("Profilo fitness", "Fitness profile")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(tr("Tutto facoltativo: serve solo a stimare meglio calorie, metabolismo e lunghezza del passo.", "All optional: only used to estimate calories, metabolism and stride."), fontSize = 12.sp)
                Row(Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Pill(tr("Uomo", "Male"), selected = sex == "M") { sex = "M" }
                    Pill(tr("Donna", "Female"), selected = sex == "F") { sex = "F" }
                    Pill("—", selected = sex == "") { sex = "" }
                }
                OutlinedTextField(age, { age = it.filter(Char::isDigit).take(3) }, label = { Text(tr("Età", "Age")) }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(h, { h = it.filter(Char::isDigit).take(3) }, label = { Text(tr("Altezza (cm)", "Height (cm)")) }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(w, { w = it.filter(Char::isDigit).take(3) }, label = { Text(tr("Peso (kg)", "Weight (kg)")) }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(gs, { gs = it.filter(Char::isDigit).take(6) }, label = { Text(tr("Obiettivo passi al giorno", "Daily step goal")) }, singleLine = true, keyboardOptions = num)
                OutlinedTextField(gk, { gk = it.filter(Char::isDigit).take(3) }, label = { Text(tr("Obiettivo km al giorno (facoltativo)", "Daily km goal (optional)")) }, singleLine = true, keyboardOptions = num)
            }
        },
        confirmButton = {
            TextButton({
                vm.settings.update {
                    it.copy(sex = sex, age = age.toIntOrNull() ?: 0, heightCm = h.toIntOrNull() ?: 0, weightKg = w.toIntOrNull() ?: 0,
                        goalSteps = (gs.toIntOrNull() ?: 8000).coerceIn(500, 100_000), goalKm = gk.toIntOrNull() ?: 0)
                }
                onClose()
            }) { Text(tr("Salva", "Save")) }
        },
        dismissButton = { TextButton(onClose) { Text(tr("Annulla", "Cancel")) } },
    )
}

@Composable
private fun GoalRing(fraction: Float, value: String, label: String) {
    val pal = LocalPal.current
    Box(Modifier.size(128.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(128.dp)) {
            val sw = 12.dp.toPx()
            drawArc(pal.surfaceLo, -90f, 360f, false, style = Stroke(sw), topLeft = Offset(sw / 2, sw / 2), size = Size(size.width - sw, size.height - sw))
            drawArc(if (fraction >= 1f) pal.good else pal.accent, -90f, 360f * fraction, false, style = Stroke(sw, cap = StrokeCap.Round),
                topLeft = Offset(sw / 2, sw / 2), size = Size(size.width - sw, size.height - sw))
        }
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(value, color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = Num)
            Text(label + if (fraction >= 1f) " ✓" else " · ${(fraction * 100).toInt()}%", color = pal.textDim, fontSize = 11.sp)
        }
    }
}

@Composable
private fun BarChart(values: List<Float>, labels: List<String>, goal: Float?) {
    val pal = LocalPal.current
    val max = maxOf(values.maxOrNull() ?: 0f, goal ?: 0f, 1f)
    Column {
        Canvas(Modifier.fillMaxWidth().height(120.dp)) {
            val n = values.size.coerceAtLeast(1)
            val bw = size.width / n
            values.forEachIndexed { i, v ->
                val bh = v / max * size.height
                drawRoundRect(if (goal != null && v >= goal) pal.good else pal.accent, Offset(i * bw + bw * 0.15f, size.height - bh),
                    Size(bw * 0.7f, bh), CornerRadius(bw * 0.2f))
            }
            goal?.let { g -> val y = size.height - g / max * size.height; drawLine(pal.warn, Offset(0f, y), Offset(size.width, y), strokeWidth = 1.5.dp.toPx()) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            val step = (labels.size / 6).coerceAtLeast(1)
            labels.forEachIndexed { i, l -> if (i % step == 0) Text(l, color = pal.textDim, fontSize = 10.sp) }
        }
    }
}

/** Intervallo [da, a) e titolo del periodo scelto. */
private fun range(period: Int, offset: Int): Triple<Long, Long, String> {
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    val loc = if (com.tachionx.polaris.data.Lang.english) Locale.UK else Locale.ITALY
    return when (period) {
        0 -> { c.add(Calendar.DAY_OF_YEAR, offset); val a = c.timeInMillis; c.add(Calendar.DAY_OF_YEAR, 1)
            Triple(a, c.timeInMillis, if (offset == 0) tr("Oggi", "Today") else SimpleDateFormat("EEEE d MMMM", loc).format(java.util.Date(a))) }
        1 -> { c.firstDayOfWeek = Calendar.MONDAY; c.set(Calendar.DAY_OF_WEEK, Calendar.MONDAY); c.add(Calendar.WEEK_OF_YEAR, offset); val a = c.timeInMillis
            c.add(Calendar.DAY_OF_YEAR, 7); Triple(a, c.timeInMillis, SimpleDateFormat("d MMM", loc).format(java.util.Date(a)) + " – " + SimpleDateFormat("d MMM", loc).format(java.util.Date(c.timeInMillis - 1))) }
        2 -> { c.set(Calendar.DAY_OF_MONTH, 1); c.add(Calendar.MONTH, offset); val a = c.timeInMillis; c.add(Calendar.MONTH, 1)
            Triple(a, c.timeInMillis, SimpleDateFormat("MMMM yyyy", loc).format(java.util.Date(a))) }
        else -> { c.set(Calendar.DAY_OF_YEAR, 1); c.add(Calendar.YEAR, offset); val a = c.timeInMillis; c.add(Calendar.YEAR, 1)
            Triple(a, c.timeInMillis, SimpleDateFormat("yyyy", loc).format(java.util.Date(a))) }
    }
}

/** Barre: ore (giorno), giorni (settimana/mese) o mesi (anno). */
private fun buckets(period: Int, from: Long, to: Long): List<Pair<String, Long>> {
    val out = ArrayList<Pair<String, Long>>()
    val c = Calendar.getInstance().apply { timeInMillis = from }
    while (c.timeInMillis < to) {
        val a = c.timeInMillis
        val label = when (period) {
            0 -> "${c.get(Calendar.HOUR_OF_DAY)}"
            3 -> SimpleDateFormat("MMM", Locale.ITALY).format(java.util.Date(a)).take(3)
            else -> "${c.get(Calendar.DAY_OF_MONTH)}"
        }
        when (period) { 0 -> c.add(Calendar.HOUR_OF_DAY, 1); 3 -> c.add(Calendar.MONTH, 1); else -> c.add(Calendar.DAY_OF_YEAR, 1) }
        out.add(label to Steps.between(a, minOf(c.timeInMillis, to))[0])
    }
    return out
}

/** Parte di giornata trascorsa nel periodo (per il metabolismo basale "fin qui"). */
private fun fractionOfDay(from: Long, to: Long): Double {
    val now = System.currentTimeMillis()
    val end = minOf(now, to)
    return ((end - from).coerceAtLeast(0) / 86_400_000.0)
}
