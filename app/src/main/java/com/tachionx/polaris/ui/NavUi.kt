package com.tachionx.polaris.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.ZoomOutMap
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.CameraAlert
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.nav.NavState
import com.tachionx.polaris.net.Maneuver
import com.tachionx.polaris.util.Geo
import kotlin.math.cos
import kotlin.math.sin

/** Angolo di svolta (gradi, positivo = destra) per tipo di manovra Valhalla. */
fun turnAngle(type: Int): Float = when (type) {
    9, 23, 37 -> 35f      // leggermente a destra / tieni destra / immettiti a destra
    10, 2, 5 -> 90f       // destra
    11 -> 135f            // stretta a destra
    12 -> 180f            // inversione a destra
    13 -> -180f
    14 -> -135f
    15, 3, 6 -> -90f
    16, 24, 38 -> -35f
    18, 20 -> 40f         // rampa / uscita a destra
    19, 21 -> -40f
    else -> 0f
}

fun isRoundabout(type: Int) = type == 26 || type == 27
fun isArrival(type: Int) = type in 4..6

/** Freccia di manovra disegnata a mano: nitida a qualsiasi dimensione, anche nell'HUD. */
@Composable
fun ManeuverArrow(m: Maneuver?, color: Color, modifier: Modifier = Modifier, size: Dp = 64.dp) {
    Canvas(modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val sw = w * 0.13f
        val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
        if (m == null) return@Canvas
        if (isArrival(m.type)) {
            // bandierina d'arrivo
            drawLine(color, Offset(w * 0.32f, h * 0.88f), Offset(w * 0.32f, h * 0.14f), strokeWidth = sw * 0.7f, cap = StrokeCap.Round)
            val flag = Path().apply {
                moveTo(w * 0.34f, h * 0.15f); lineTo(w * 0.80f, h * 0.30f); lineTo(w * 0.34f, h * 0.46f); close()
            }
            drawPath(flag, color)
            return@Canvas
        }
        if (isRoundabout(m.type)) {
            val c = Offset(w * 0.5f, h * 0.45f)
            val r = w * 0.20f
            drawCircle(color, r, c, style = Stroke(width = sw * 0.75f))
            drawLine(color, Offset(w * 0.5f, h * 0.95f), Offset(w * 0.5f, c.y + r), strokeWidth = sw, cap = StrokeCap.Round)
            // uscita: angolo stimato dal numero di uscita (1 = destra, 2 = dritto, 3 = sinistra…)
            val exit = m.roundaboutExit.coerceIn(1, 6)
            val ang = Math.toRadians(-90.0 * (exit - 1))
            val ex = c.x + (r * cos(ang)).toFloat()
            val ey = c.y + (r * sin(ang)).toFloat()
            val ox = c.x + ((r + w * 0.26f) * cos(ang)).toFloat()
            val oy = c.y + ((r + w * 0.26f) * sin(ang)).toFloat()
            drawLine(color, Offset(ex, ey), Offset(ox, oy), strokeWidth = sw, cap = StrokeCap.Round)
            rotate(Math.toDegrees(ang).toFloat() + 90f, Offset(ox, oy)) {
                val head = Path().apply {
                    moveTo(ox, oy - w * 0.12f); lineTo(ox + w * 0.11f, oy + w * 0.02f); lineTo(ox - w * 0.11f, oy + w * 0.02f); close()
                }
                drawPath(head, color)
            }
            return@Canvas
        }
        val a = turnAngle(m.type)
        val path = Path()
        val start = Offset(w * 0.5f, h * 0.95f)
        val pivot = Offset(w * 0.5f, h * 0.52f)
        path.moveTo(start.x, start.y)
        path.lineTo(pivot.x, pivot.y)
        val rad = Math.toRadians(a.toDouble() - 90.0)
        if (Math.abs(a) >= 179f) {
            // inversione a U
            val dir = if (a > 0) 1f else -1f
            path.cubicTo(pivot.x, h * 0.12f, pivot.x + dir * w * 0.34f, h * 0.12f, pivot.x + dir * w * 0.34f, h * 0.48f)
            drawPath(path, color, style = stroke)
            val tip = Offset(pivot.x + dir * w * 0.34f, h * 0.62f)
            val head = Path().apply { moveTo(tip.x, tip.y); lineTo(tip.x - w * 0.13f, tip.y - h * 0.14f); lineTo(tip.x + w * 0.13f, tip.y - h * 0.14f); close() }
            drawPath(head, color)
            return@Canvas
        }
        val len = h * 0.34f
        val end = Offset(pivot.x + (len * cos(rad)).toFloat(), pivot.y + (len * sin(rad)).toFloat())
        path.lineTo(end.x, end.y)
        drawPath(path, color, style = stroke)
        rotate(a, end) {
            val head = Path().apply {
                moveTo(end.x, end.y - h * 0.15f)
                lineTo(end.x + w * 0.15f, end.y + h * 0.03f)
                lineTo(end.x - w * 0.15f, end.y + h * 0.03f)
                close()
            }
            drawPath(head, color)
        }
    }
}

@Composable
fun ManeuverBanner(nav: NavState, modifier: Modifier = Modifier, compact: Boolean = false) {
    val pal = LocalPal.current
    val m = nav.next
    // compact = schermo in orizzontale: stesso contenuto, più basso, per lasciare la mappa libera
    Panel(modifier.fillMaxWidth(), padding = androidx.compose.foundation.layout.PaddingValues(horizontal = if (compact) 10.dp else 16.dp, vertical = if (compact) 8.dp else 12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(if (compact) 54.dp else 78.dp).clip(RoundedCornerShape(if (compact) 14.dp else 18.dp)).background(pal.accent), contentAlignment = Alignment.Center) {
                ManeuverArrow(m, pal.onAccent, size = if (compact) 44.dp else 62.dp)
            }
            Spacer(Modifier.width(if (compact) 10.dp else 14.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    if (nav.rerouting) tr("Ricalcolo…", "Rerouting…") else Geo.formatDist(nav.distToNext),
                    color = pal.text, fontSize = if (compact) 26.sp else 34.sp, fontWeight = FontWeight.Bold, style = Num,
                )
                val street = m?.streets?.ifBlank { null }
                Text(
                    street ?: m?.instruction ?: tr("Segui il percorso", "Follow the route"),
                    color = pal.text, fontSize = if (compact) 15.sp else 18.sp, fontWeight = FontWeight.Medium, maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis,
                )
                val instr = m?.instruction.orEmpty()
                if (street != null && instr.isNotBlank() && !compact) {
                    Text(instr, color = pal.textDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        val after = nav.after
        if (after != null && m != null && m.lengthM < 400 && !isArrival(m.type)) {
            Row(
                Modifier.padding(top = if (compact) 6.dp else 10.dp).clip(RoundedCornerShape(12.dp)).background(pal.surfaceLo).padding(horizontal = 10.dp, vertical = if (compact) 3.dp else 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(tr("Poi", "Then"), color = pal.textDim, fontSize = 13.sp)
                Spacer(Modifier.width(8.dp))
                ManeuverArrow(after, pal.text, size = 22.dp)
                Spacer(Modifier.width(8.dp))
                Text(after.streets.ifBlank { after.instruction }, color = pal.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
fun SpeedWidget(kmh: Float, limit: Int?, inferred: Boolean, over: Boolean, knots: Boolean, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val pal = LocalPal.current
    Row(modifier.clickable(onClick = onClick), verticalAlignment = Alignment.Bottom) {
        Box(
            Modifier.size(78.dp).satin(pal, CircleShape).then(if (over) Modifier.border(3.dp, pal.danger, CircleShape) else Modifier),
            contentAlignment = Alignment.Center,
        ) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                val v = if (knots) kmh / 1.852f else kmh
                Text("${v.toInt()}", color = if (over) pal.danger else pal.text, fontSize = 30.sp, fontWeight = FontWeight.Bold, style = Num)
                Text(if (knots) "kn" else "km/h", color = pal.textDim, fontSize = 10.sp)
            }
        }
        if (limit != null) {
            Box(
                Modifier.padding(start = 6.dp).size(48.dp).clip(CircleShape).background(Color.White)
                    .border(5.dp, Color(0xFFD32F2F), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Text("$limit", color = if (inferred) Color(0xFF666666) else Color.Black, fontSize = if (limit >= 100) 16.sp else 19.sp, fontWeight = FontWeight.Black)
            }
        }
    }
}

@Composable
fun CameraBanner(alert: CameraAlert?, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    AnimatedVisibility(alert != null, modifier, enter = slideInVertically() + fadeIn(), exit = slideOutVertically() + fadeOut()) {
        val a = alert ?: return@AnimatedVisibility
        Row(
            Modifier.clip(RoundedCornerShape(16.dp)).background(pal.danger).padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("📷", fontSize = 20.sp)
            Spacer(Modifier.width(10.dp))
            Column {
                Text(
                    if (a.zoneOnly) tr("Zona di controllo", "Danger zone") else a.camera.kind,
                    color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp,
                )
                if (!a.zoneOnly) Text(
                    Geo.formatDist(a.distanceM) + (a.camera.maxspeed?.let { " · ${tr("limite", "limit")} $it" } ?: ""),
                    color = Color.White.copy(alpha = 0.9f), fontSize = 13.sp,
                )
            }
        }
    }
}

@Composable
fun NavBottomBar(
    nav: NavState,
    onAddStop: () -> Unit,
    onSkip: () -> Unit,
    onOverview: () -> Unit,
    onHud: () -> Unit,
    onEnd: () -> Unit,
    onDash: () -> Unit,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    /** Auto elettrica: minuti di ricarica ancora previsti, compresi nell'orario di arrivo. */
    chargeMin: Int = 0,
) {
    val pal = LocalPal.current
    val multi = nav.stops.size - nav.legIndex > 1
    val bsz = if (compact) 40.dp else 46.dp
    Panel(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp),
        padding = androidx.compose.foundation.layout.PaddingValues(horizontal = 14.dp, vertical = if (compact) 8.dp else 14.dp)) {
        Row(Modifier.fillMaxWidth().clickable(onClick = onDash), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(Geo.formatClock(nav.etaMillis + chargeMin * 60_000L), color = pal.text, fontSize = if (compact) 20.sp else 26.sp, fontWeight = FontWeight.Bold, style = Num)
                Text(tr("arrivo", "arrival"), color = pal.textDim, fontSize = 11.sp)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(Geo.formatDuration(nav.remainingS * nav.trafficFactor + chargeMin * 60.0), color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                val d = nav.trafficDelayS
                if (d != null && d > 60) Text("+${(d / 60).toInt()} min " + tr("traffico", "traffic"), color = pal.warn, fontSize = 11.sp)
                else if (chargeMin > 0) Text(tr("di cui ⚡ $chargeMin min", "incl. ⚡ $chargeMin min"), color = pal.textDim, fontSize = 11.sp)
                else Text(tr("rimanenti", "left"), color = pal.textDim, fontSize = 11.sp)
            }
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.End) {
                Text(Geo.formatDist(nav.remainingM), color = pal.text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Text(if (multi) tr("tappa: ", "stop: ") + Geo.formatDist(nav.legRemainingM) else tr("distanza", "distance"), color = pal.textDim, fontSize = 11.sp)
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = if (compact) 6.dp else 12.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
            RoundBtn(Icons.Filled.Add, tr("Aggiungi tappa", "Add stop"), size = bsz, onClick = onAddStop)
            if (multi) RoundBtn(Icons.Filled.SkipNext, tr("Salta tappa", "Skip stop"), size = bsz, onClick = onSkip)
            RoundBtn(Icons.Filled.ZoomOutMap, tr("Panoramica", "Overview"), size = bsz, onClick = onOverview)
            RoundBtn(null, "HUD", size = bsz, label = "HUD", onClick = onHud)
            RoundBtn(Icons.Filled.Close, tr("Termina", "End"), size = bsz, bg = pal.danger, tint = Color.White, onClick = onEnd)
        }
    }
}
