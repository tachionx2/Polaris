package com.tachionx.polaris.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.util.Geo
import kotlin.math.abs

/** Profilo altimetrico con pendenze colorate (verde < 5%, giallo < 10%, arancio < 15%, rosso oltre). */
@Composable
fun ElevationProfile(profile: List<Pair<Double, Double>>, modifier: Modifier = Modifier, height: Dp = 120.dp) {
    val pal = LocalPal.current
    if (profile.size < 2) {
        Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
            Text(tr("Profilo altimetrico in caricamento…", "Loading elevation profile…"), color = pal.textDim, fontSize = 13.sp)
        }
        return
    }
    val minE = profile.minOf { it.second }
    val maxE = profile.maxOf { it.second }
    val total = profile.last().first.coerceAtLeast(1.0)
    Column(modifier) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val w = size.width
            val h = size.height
            val range = (maxE - minE).coerceAtLeast(20.0)
            fun x(d: Double) = (d / total * w).toFloat()
            fun y(e: Double) = (h - (e - minE) / range * h * 0.86 - h * 0.07).toFloat()
            val fill = Path().apply {
                moveTo(0f, h)
                profile.forEach { lineTo(x(it.first), y(it.second)) }
                lineTo(w, h); close()
            }
            drawPath(fill, Brush.verticalGradient(listOf(pal.accent.copy(alpha = 0.35f), pal.accent.copy(alpha = 0.04f))))
            for (i in 1 until profile.size) {
                val (d0, e0) = profile[i - 1]
                val (d1, e1) = profile[i]
                val grade = if (d1 > d0) abs(e1 - e0) / (d1 - d0) * 100 else 0.0
                val col = when {
                    grade < 5 -> Color(0xFF6DBE6A)
                    grade < 10 -> Color(0xFFE8C547)
                    grade < 15 -> Color(0xFFE88A3A)
                    else -> Color(0xFFD8473F)
                }
                drawLine(col, Offset(x(d0), y(e0)), Offset(x(d1), y(e1)), strokeWidth = 3.dp.toPx(), cap = StrokeCap.Round)
            }
        }
        androidx.compose.foundation.layout.Row(Modifier.fillMaxWidth()) {
            Text("${minE.toInt()}–${maxE.toInt()} m", color = pal.textDim, fontSize = 11.sp, modifier = Modifier.weight(1f))
            Text(Geo.formatDist(total), color = pal.textDim, fontSize = 11.sp)
        }
    }
}

/** Rosa dei venti: ruota con la direzione, il nord è rosso. */
@Composable
fun CompassRose(heading: Float?, modifier: Modifier = Modifier, size: Dp = 120.dp) {
    val pal = LocalPal.current
    Canvas(modifier.size(size)) {
        val r = this.size.minDimension / 2
        val c = Offset(this.size.width / 2, this.size.height / 2)
        drawCircle(pal.surfaceLo, r, c)
        drawCircle(pal.line, r, c, style = Stroke(1.5.dp.toPx()))
        rotate(-(heading ?: 0f), c) {
            for (i in 0 until 72) {
                val a = Math.toRadians(i * 5.0 - 90)
                val len = if (i % 18 == 0) r * 0.18f else if (i % 2 == 0) r * 0.09f else r * 0.05f
                val o = Offset(c.x + (r * 0.95f * Math.cos(a)).toFloat(), c.y + (r * 0.95f * Math.sin(a)).toFloat())
                val ii = Offset(c.x + ((r * 0.95f - len) * Math.cos(a)).toFloat(), c.y + ((r * 0.95f - len) * Math.sin(a)).toFloat())
                drawLine(if (i == 0) pal.danger else pal.textDim, ii, o, strokeWidth = if (i % 18 == 0) 2.5.dp.toPx() else 1.dp.toPx())
            }
            val north = Path().apply { moveTo(c.x, c.y - r * 0.62f); lineTo(c.x + r * 0.13f, c.y); lineTo(c.x - r * 0.13f, c.y); close() }
            val south = Path().apply { moveTo(c.x, c.y + r * 0.62f); lineTo(c.x + r * 0.13f, c.y); lineTo(c.x - r * 0.13f, c.y); close() }
            drawPath(north, pal.danger)
            drawPath(south, pal.textDim)
        }
        drawCircle(pal.text, r * 0.05f, c)
    }
}
