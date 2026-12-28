package com.tachionx.polaris.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.track.Activity
import com.tachionx.polaris.track.Analysis
import com.tachionx.polaris.track.Split
import com.tachionx.polaris.track.Track
import com.tachionx.polaris.util.Geo
import kotlin.math.sqrt

private val SpeedColors = listOf(Color(0xFF2F6FDB), Color(0xFF2FB36B), Color(0xFFF2C230), Color(0xFFE0402F))

/** Colore della scala velocità (0 lento … 1 veloce), lo stesso usato sulla mappa. */
fun speedColor(x: Float): Color {
    val v = x.coerceIn(0f, 1f) * 3
    val i = v.toInt().coerceAtMost(2)
    return lerp(SpeedColors[i], SpeedColors[i + 1], v - i)
}

fun hms(sec: Double): String {
    val s = sec.toLong().coerceAtLeast(0)
    val h = s / 3600; val m = (s % 3600) / 60; val x = s % 60
    return if (h > 0) "%d:%02d:%02d".format(h, m, x) else "%d:%02d".format(m, x)
}

/** Statistiche complete e diagnostica tecnica di una traccia registrata o importata. */
@Composable
fun TrackAnalysisView(track: Track, profile: List<Pair<Double, Double>>, onChangeSport: (() -> Unit)? = null) {
    val pal = LocalPal.current
    val a = remember(track.id, track.points.size, track.laps.size, track.activity) { Analysis.of(track) }
    val st = a.stats
    val act = a.activity
    val sport = track.act != null

    if (sport || track.subject != null || (onChangeSport != null && st.hasTime)) Row(
        Modifier.padding(top = 6.dp).clip(RoundedCornerShape(12.dp))
            .then(if (onChangeSport != null) Modifier.clickable { onChangeSport() } else Modifier)
            .background(pal.surfaceLo).padding(horizontal = 10.dp, vertical = 6.dp),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        Text(
            listOfNotNull(track.sport?.let { it.emoji + " " + it.label } ?: tr("➕ Indica l'attività", "➕ Set activity"),
                track.subject?.let { "👤 " + tr("registrato: ", "recorded: ") + it }).joinToString(" · "),
            color = pal.text, fontSize = 13.sp,
        )
        if (onChangeSport != null) Text("  ✎", color = pal.accent, fontSize = 13.sp)
    }
    StatRow {
        Stat(tr("Distanza", "Distance"), preciseDist(st.distanceM), Modifier.weight(1f), big = true)
        Stat(tr("Tempo totale", "Total time"), if (st.elapsedS > 0) hms(st.elapsedS) else "—", Modifier.weight(1f), big = true)
    }
    // giro chiuso (si torna al punto di partenza): superficie racchiusa dal tracciato
    val loopArea = remember(track.id, track.points.size) {
        val l = track.lls.let { if (it.size > 1500) Geo.simplify(it, 1.0) else it }
        if (Geo.isClosed(l)) Geo.area(l) else 0.0
    }
    if (loopArea >= 1.0) Text("⬠ " + tr("Area racchiusa dal giro: ", "Area enclosed by the loop: ") + Geo.formatArea(loopArea),
        color = pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 6.dp))
    if (st.hasTime) {
        StatRow {
            Stat(tr("In movimento", "Moving"), hms(st.movingS), Modifier.weight(1f))
            Stat(tr("Fermo", "Stopped"), hms((st.durationS - st.movingS).coerceAtLeast(0.0)), Modifier.weight(1f))
            Stat(tr("Pause", "Paused"), if (st.pausedS > 0) hms(st.pausedS) else "—", Modifier.weight(1f))
        }
        SectionTitle(if (act.pace) tr("Passo e velocità", "Pace & speed") else tr("Velocità", "Speed"))
        if (act.pace) StatRow {
            Stat(tr("Passo medio", "Avg pace"), Activity.pace(st.avgMovingKmh) + "/km", Modifier.weight(1f))
            Stat(tr("Km migliore", "Best km"), a.splits.filter { it.distM > act.splitM * 0.9 }.maxByOrNull { it.avgKmh }?.let { Activity.pace(it.avgKmh) + "/km" } ?: "—", Modifier.weight(1f))
            Stat(tr("Max", "Max"), "${f1(st.maxKmh)} km/h", Modifier.weight(1f))
        }
        StatRow {
            Stat(tr("Max", "Max"), "${f1(st.maxKmh)} km/h", Modifier.weight(1f))
            Stat(tr("Media mov.", "Moving avg"), "${f1(st.avgMovingKmh)} km/h", Modifier.weight(1f))
            Stat(tr("Media", "Average"), "${f1(st.avgKmh)} km/h", Modifier.weight(1f))
        }
        StatRow {
            Stat(tr("Minima (in moto)", "Min (moving)"), "${f1(st.minKmh)} km/h", Modifier.weight(1f))
            Stat(tr("Punti GPS", "GPS points"), "${a.n}", Modifier.weight(1f))
            Stat(tr("Campionamento", "Sampling"), if (st.durationS > 0) "${f1(st.durationS / a.n.coerceAtLeast(1))} s" else "—", Modifier.weight(1f))
        }
        val sp = remember(a) { a.speedProfile() }
        if (sp.size > 2) {
            SectionTitle(tr("Velocità lungo il percorso", "Speed along the route"))
            SpeedChart(sp, st.maxKmh)
            Text(tr("Sulla mappa la traccia ha gli stessi colori; il pallino viola è il punto più veloce.", "The map uses the same colours; the purple dot marks top speed."),
                color = pal.textDim, fontSize = 11.sp)
        }
    }
    // Fitness (se attivo): calorie e passi della sessione
    val prefs = com.tachionx.polaris.Core.settings.value
    if (prefs.fitnessOn && st.hasTime && track.subject == null) {
        val kcal = com.tachionx.polaris.fitness.Fitness.kcalSession(prefs, act, st)
        val est = com.tachionx.polaris.fitness.Fitness.stepsEstimate(prefs, act, st.distanceM, st.avgMovingKmh)
        val steps = track.steps ?: est
        SectionTitle(tr("Fitness", "Fitness"))
        StatRow {
            Stat(tr("Calorie", "Calories"), if (kcal > 0) "${kcal.toInt()} kcal" else "—", Modifier.weight(1f))
            Stat(tr("Passi", "Steps"), steps?.let { (if (track.steps == null) "~" else "") + "%,d".format(it).replace(',', '.') } ?: "—", Modifier.weight(1f))
            Stat(tr("Cadenza", "Cadence"), steps?.takeIf { st.movingS > 60 }?.let { "${(it / (st.movingS / 60)).toInt()} p/min" } ?: "—", Modifier.weight(1f))
        }
        if (!com.tachionx.polaris.fitness.Fitness.profileSet(prefs)) Text(tr("Stime con valori medi: inserisci peso e altezza in Opzioni → Fitness per renderle tue.",
            "Estimates use average values: set weight and height in Settings → Fitness."), color = pal.textDim, fontSize = 11.sp)
    }
    SectionTitle(tr("Altitudine", "Elevation"))
    StatRow {
        Stat("Max", st.eleMax?.let { "${it.toInt()} m" } ?: "—", Modifier.weight(1f))
        Stat("Min", st.eleMin?.let { "${it.toInt()} m" } ?: "—", Modifier.weight(1f))
        Stat(tr("Media", "Avg"), st.eleAvg?.let { "${it.toInt()} m" } ?: "—", Modifier.weight(1f))
    }
    StatRow {
        Stat(tr("Salita", "Ascent"), "+${st.ascent.toInt()} m", Modifier.weight(1f))
        Stat(tr("Discesa", "Descent"), "−${st.descent.toInt()} m", Modifier.weight(1f))
        if (act.gravity) Stat(tr("Discese", "Runs"), "${st.descents}", Modifier.weight(1f))
        else Stat(tr("Dislivello", "Range"), if (st.eleMax != null && st.eleMin != null) "${(st.eleMax - st.eleMin).toInt()} m" else "—", Modifier.weight(1f))
    }
    ElevationProfile(profile, Modifier.padding(top = 8.dp))

    if (a.laps.isNotEmpty()) {
        SectionTitle(tr("Giri", "Laps") + " (${a.laps.size})")
        val best = a.laps.firstOrNull { it.index == a.bestLap }
        val times = a.laps.map { it.timeS }
        val mean = times.average()
        val sd = sqrt(times.map { (it - mean) * (it - mean) }.average())
        StatRow {
            Stat(tr("Migliore", "Best"), best?.let { Analysis.fmtLap(it.timeS) } ?: "—", Modifier.weight(1f))
            Stat(tr("Media", "Average"), Analysis.fmtLap(mean), Modifier.weight(1f))
            Stat(tr("Costanza", "Consistency"), "±" + f1(sd) + " s", Modifier.weight(1f))
        }
        SplitTable(a.laps, act, best?.timeS, lap = true)
    }
    if (a.splits.size > 1) {
        SectionTitle(tr("Parziali ogni ", "Splits every ") + Geo.formatDist(act.splitM))
        SplitTable(a.splits, act, null, lap = false)
    }
    if (a.zones.isNotEmpty() && a.zones.sumOf { it.seconds } > 0) {
        SectionTitle(tr("Tempo per fascia di velocità", "Time in speed zones"))
        val tot = a.zones.sumOf { it.seconds }
        a.zones.forEachIndexed { i, z ->
            Row(Modifier.padding(vertical = 3.dp), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                Text("${z.fromKmh.toInt()}–${z.toKmh.toInt()}", color = pal.textDim, fontSize = 12.sp, modifier = Modifier.width(64.dp))
                Box(Modifier.weight(1f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(pal.surfaceLo)) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth((z.seconds / tot).toFloat().coerceIn(0f, 1f)).clip(RoundedCornerShape(7.dp))
                        .background(speedColor(i / 4f)))
                }
                Text(" " + hms(z.seconds) + " · ${(z.seconds / tot * 100).toInt()}%", color = pal.text, fontSize = 12.sp, modifier = Modifier.width(104.dp))
            }
        }
        Text(tr("Fasce in km/h rispetto alla tua velocità massima.", "Zones in km/h relative to your top speed."), color = pal.textDim, fontSize = 11.sp)
    }
}

/** Tabella di giri o parziali: il più veloce in verde, il più lento in rosso. */
@Composable
private fun SplitTable(rows: List<Split>, act: Activity, best: Double?, lap: Boolean) {
    val pal = LocalPal.current
    val full = rows.filter { lap || it.distM > act.splitM * 0.9 }
    val fastest = full.maxByOrNull { it.avgKmh }?.index
    val slowest = full.minByOrNull { it.avgKmh }?.index.takeIf { full.size > 2 }
    Row(Modifier.padding(vertical = 2.dp)) {
        listOf("#" to 0.5f, tr("Tempo", "Time") to 1.2f, (if (act.pace) tr("Passo", "Pace") else "km/h") to 1f,
            "Max" to 0.8f, (if (lap) tr("Distanza", "Dist.") else "Δ m") to 1f).forEach { (h, w) ->
            Text(h, color = pal.textDim, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(w))
        }
    }
    rows.take(200).forEach { s ->
        val col = when (s.index) { fastest -> pal.good; slowest -> pal.danger; else -> pal.text }
        Row(Modifier.padding(vertical = 2.dp)) {
            Text("${s.index}" + if (lap && best != null && s.timeS == best) " 🏆" else "", color = pal.textDim, fontSize = 13.sp, modifier = Modifier.weight(0.5f))
            Text(if (lap) Analysis.fmtLap(s.timeS) else hms(s.timeS), color = col, fontSize = 13.sp,
                fontWeight = if (s.index == fastest) FontWeight.Bold else FontWeight.Normal, modifier = Modifier.weight(1.2f))
            Text(if (act.pace) Activity.pace(s.avgKmh) else f1(s.avgKmh), color = col, fontSize = 13.sp, modifier = Modifier.weight(1f))
            Text("${s.maxKmh.toInt()}", color = pal.text, fontSize = 13.sp, modifier = Modifier.weight(0.8f))
            Text(if (lap) preciseDist(s.distM) else s.eleDelta?.let { (if (it >= 0) "+" else "") + it.toInt() } ?: "—",
                color = pal.textDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
        }
    }
}

/** Grafico velocità/distanza con i colori della scala lento → veloce. */
@Composable
fun SpeedChart(profile: List<Pair<Double, Double>>, maxKmh: Double, modifier: Modifier = Modifier, height: Dp = 110.dp) {
    val pal = LocalPal.current
    val total = profile.last().first.coerceAtLeast(1.0)
    val top = maxKmh.coerceAtLeast(1.0) * 1.08
    val sorted = remember(profile) { profile.map { it.second }.sorted() }
    val lo = sorted[(sorted.size * 0.05).toInt()]
    val hi = maxOf(sorted[(sorted.size * 0.95).toInt().coerceAtMost(sorted.size - 1)], lo + 1)
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val w = size.width; val h = size.height
            fun x(d: Double) = (d / total * w).toFloat()
            fun y(v: Double) = (h - v / top * h).toFloat()
            val fill = Path().apply { moveTo(0f, h); profile.forEach { lineTo(x(it.first), y(it.second)) }; lineTo(w, h); close() }
            drawPath(fill, Brush.verticalGradient(listOf(pal.accent.copy(alpha = 0.25f), pal.accent.copy(alpha = 0.02f))))
            for (i in 1 until profile.size) {
                val (d0, v0) = profile[i - 1]; val (d1, v1) = profile[i]
                drawLine(speedColor((((v0 + v1) / 2 - lo) / (hi - lo)).toFloat()), Offset(x(d0), y(v0)), Offset(x(d1), y(v1)),
                    strokeWidth = 2.5.dp.toPx(), cap = StrokeCap.Round)
            }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text("0–${maxKmh.toInt()} km/h", color = pal.textDim, fontSize = 11.sp)
            Text(Geo.formatDist(total), color = pal.textDim, fontSize = 11.sp)
        }
    }
}

private fun f1(v: Double) = String.format(java.util.Locale.ITALY, "%.1f", v)
