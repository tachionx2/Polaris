package com.tachionx.polaris.ui

import android.content.Context
import android.location.GnssStatus
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.Cadastre
import com.tachionx.polaris.util.Geo
import kotlin.math.abs

/** Satelliti del GPS del telefono: usati per la posizione / visti. */
data class Sats(val used: Int, val seen: Int)

/** Ascolta lo stato dei satelliti solo finché il riquadro che lo mostra è aperto. */
@Composable
fun rememberSats(): Sats? {
    val ctx = LocalContext.current
    var sats by remember { mutableStateOf<Sats?>(null) }
    DisposableEffect(Unit) {
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val cb = object : GnssStatus.Callback() {
            override fun onSatelliteStatusChanged(status: GnssStatus) {
                var u = 0
                for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) u++
                sats = Sats(u, status.satelliteCount)
            }
        }
        val ok = runCatching { lm.registerGnssStatusCallback(cb, Handler(Looper.getMainLooper())) }.getOrDefault(false)
        onDispose { if (ok) runCatching { lm.unregisterGnssStatusCallback(cb) } }
    }
    return sats
}

private fun accText(acc: Float): String = if (acc < 1f) "±${(acc * 100).toInt().coerceAtLeast(1)} cm" else "±" + String.format(java.util.Locale.ITALY, "%.1f", acc) + " m"

/** Riga breve sullo stato del GPS (precisione, satelliti, ricevitore esterno). */
@Composable
fun GpsStatusText(modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    val fix by Core.location.fix.collectAsState()
    val sats = rememberSats()
    val f = fix
    val txt = when {
        f == null -> tr("In attesa del GPS…", "Waiting for GPS…")
        f.external -> tr("GPS esterno · ", "External GPS · ") + accText(f.accuracy)
        !f.gps -> tr("Posizione dalla rete (GPS non agganciato) · ", "Network position (no GPS fix) · ") + accText(f.accuracy)
        else -> tr("GPS del telefono · ", "Phone GPS · ") + accText(f.accuracy) + (sats?.let { " · ${it.used}/${it.seen} " + tr("satelliti", "satellites") } ?: "")
    }
    Text(txt, color = pal.textDim, fontSize = 12.sp, modifier = modifier)
}

/** Catasto nella scheda Mappa: opacità e due righe di spiegazione, solo quando è acceso. */
@Composable
fun CadastreControls(vm: MainVm) {
    val pal = LocalPal.current
    val p by vm.settings.state.collectAsState()
    if (!p.cadastre) return
    Column(Modifier.fillMaxWidth().padding(top = 10.dp).clip(RoundedCornerShape(14.dp)).then(Modifier).padding(horizontal = 2.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Catasto · opacità", "Cadastre · opacity"), color = pal.text, fontSize = 14.sp, modifier = Modifier.weight(1f))
            Text("${p.cadastreOpacity}%", color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }
        Slider(p.cadastreOpacity.toFloat(), { v ->
            vm.settings.update { it.copy(cadastreOpacity = (v / 5).toInt() * 5) }
            vm.map?.setCadastreOpacity(v / 100f)
        }, valueRange = 20f..100f)
        Text(tr("Avvicina la mappa per vedere particelle e numeri. Tocca una particella per foglio, numero, superficie e vertici. " +
            "Mappa indicativa, senza valore legale. ", "Zoom in to see parcels and numbers. Tap a parcel for sheet, number, area and vertices. " +
            "Indicative map, no legal value. ") + Cadastre.ATTRIBUTION, color = pal.textDim, fontSize = 11.sp)
    }
}

/** Particella catastale toccata: dati e avvio della guida ai vertici. */
@Composable
fun ParcelPanel(vm: MainVm, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    val p = vm.survey.parcel.collectAsState().value ?: return
    val town by vm.survey.parcelTown.collectAsState()
    Panel(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Particella ", "Parcel ") + p.numero, color = pal.text, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                Text(tr("Foglio ", "Sheet ") + p.foglio + (if (p.allegato.isNotEmpty()) tr(" · allegato ", " · annex ") + p.allegato else "") +
                    " · " + (town?.let { "$it (${p.comune})" } ?: tr("Comune ", "Municipality ") + p.comune), color = pal.textDim, fontSize = 13.sp)
            }
            RoundBtn(Icons.Filled.Close, tr("Chiudi", "Close"), size = 42.dp) { vm.survey.closeParcel() }
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            Stat(tr("Superficie", "Area"), Geo.formatArea(p.area), Modifier.weight(1.5f))
            Stat(tr("Perimetro", "Perimeter"), Geo.formatLen(p.perimeter), Modifier.weight(1f))
        }
        Text(tr("Misure calcolate sulla mappa catastale: indicative, senza valore legale. ", "Measured on the cadastral map: indicative, no legal value. ") + Cadastre.ATTRIBUTION,
            color = pal.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn(tr("Disegna", "Draw"), Modifier.weight(0.8f)) { vm.parcelToPlanner() }
            PrimaryBtn(tr("Raggiungi i vertici", "Go to corners") + " (${p.outline.size})", Modifier.weight(1.6f)) {
                vm.survey.startStake(p.outline, 0, tr("Particella ", "Parcel ") + p.numero)
            }
        }
    }
}

/** Guida fino a un punto preciso: distanza, direzione, precisione; con "Alta precisione" la posizione è la media da fermi. */
@Composable
fun StakePanel(vm: MainVm, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    val s = vm.survey.stake.collectAsState().value ?: return
    val est by vm.survey.est.collectAsState()
    val precise by vm.survey.precise.collectAsState()
    val heading by Core.compass.heading.collectAsState()
    val sats = rememberSats()
    val target = s.pts[s.i]
    Panel(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(if (s.pts.size > 1) tr("Vertice ", "Corner ") + "${s.i + 1} " + tr("di", "of") + " ${s.pts.size}" else tr("Punto da raggiungere", "Target point"),
                    color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(s.title, color = pal.textDim, fontSize = 12.sp, maxLines = 1)
            }
            if (s.pts.size > 1) {
                RoundBtn(Icons.AutoMirrored.Filled.ArrowBack, tr("Vertice precedente", "Previous corner"), size = 42.dp) { vm.survey.stakeStep(-1) }
                Spacer(Modifier.width(8.dp))
                RoundBtn(Icons.AutoMirrored.Filled.ArrowForward, tr("Vertice successivo", "Next corner"), size = 42.dp) { vm.survey.stakeStep(1) }
                Spacer(Modifier.width(8.dp))
            }
            RoundBtn(Icons.Filled.Close, tr("Chiudi guida", "Close guide"), size = 42.dp) { vm.survey.stopStake() }
        }
        val e = est
        if (e == null) {
            Row(Modifier.padding(vertical = 18.dp), verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text(tr("  In attesa del GPS…", "  Waiting for GPS…"), color = pal.textDim, fontSize = 14.sp)
            }
        } else {
            val d = Geo.distE(e.ll, target)
            val brg = Geo.bearing(e.ll, target)
            val (east, north) = Geo.toLocal(target, e.ll)
            val fine = e.acc < 1f
            val onIt = d <= e.acc.coerceAtLeast(0.05f)
            Row(Modifier.padding(top = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(84.dp), contentAlignment = Alignment.Center) {
                    val col = if (onIt) pal.good else pal.accent
                    val ring = pal.textDim
                    Canvas(Modifier.size(84.dp)) { drawCircle(ring.copy(alpha = 0.35f), radius = size.minDimension / 2 - 2f, style = Stroke(2f)) }
                    if (onIt) Text("✓", color = col, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                    else Canvas(Modifier.size(84.dp).rotate((brg - (heading ?: 0f)).toFloat())) {
                        val w = size.width; val h = size.height
                        val path = Path().apply {
                            moveTo(w / 2, h * 0.12f); lineTo(w * 0.76f, h * 0.80f); lineTo(w / 2, h * 0.64f); lineTo(w * 0.24f, h * 0.80f); close()
                        }
                        drawPath(path, col)
                        drawCircle(col, radius = 3f, center = Offset(w / 2, h / 2))
                    }
                }
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(Geo.formatLen(d, cm = fine), color = if (onIt) pal.good else pal.text, fontSize = 38.sp, fontWeight = FontWeight.Bold, style = Num)
                    Text(if (onIt) tr("Sei sul punto, entro il margine d'errore", "You are on the point, within the error margin")
                        else tr("verso ", "towards ") + Geo.cardinalName(brg) + " · ${brg.toInt()}°" + if (heading == null) tr(" (freccia riferita al nord)", " (arrow relative to north)") else "",
                        color = if (onIt) pal.good else pal.textDim, fontSize = 13.sp)
                    if (!onIt && d < 200) Text(
                        Geo.formatLen(abs(north), fine) + (if (north >= 0) tr(" a nord", " north") else tr(" a sud", " south")) + " · " +
                            Geo.formatLen(abs(east), fine) + (if (east >= 0) tr(" a est", " east") else tr(" a ovest", " west")),
                        color = pal.textDim, fontSize = 13.sp)
                }
            }
            val src = when {
                e.external -> tr("GPS esterno", "External GPS")
                !e.gps -> tr("Posizione dalla rete: GPS non agganciato", "Network position: no GPS fix")
                else -> tr("GPS del telefono", "Phone GPS") + (sats?.let { " · ${it.used}/${it.seen} sat" } ?: "")
            }
            Text(
                if (precise && e.n > 1) tr("Media di ", "Average of ") + "${e.n} " + tr("misure in ", "readings in ") + "${e.secs} s · ≈ " + accText(e.acc) + " · " + src
                else tr("Precisione ", "Accuracy ") + accText(e.acc) + " · " + src,
                color = if (e.acc > 8f || !e.gps) pal.warn else pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp))
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Pill(tr("Alta precisione", "High precision"), selected = precise, emoji = "🎯") { vm.survey.togglePrecise() }
            Spacer(Modifier.width(10.dp))
            Text(if (precise) tr("Resta fermo sul punto: più aspetti, più la media è precisa. Se ti sposti riparte da sola.",
                "Stand still on the spot: the longer you wait, the better the average. It restarts when you move.")
                else tr("Da fermo fa la media delle posizioni: più lento, ma più preciso.", "Averages positions while you stand still: slower but more precise."),
                color = pal.textDim, fontSize = 11.sp, modifier = Modifier.weight(1f).clickable { vm.survey.togglePrecise() })
        }
    }
}
