package com.tachionx.polaris.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.CameraAlert
import com.tachionx.polaris.data.HudFlip
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.nav.NavState
import com.tachionx.polaris.track.Fix
import com.tachionx.polaris.util.Geo
import kotlinx.coroutines.delay

/**
 * Head-up display: fondo nero puro, grafica ad alto contrasto, immagine capovolta o specchiata
 * per riflettersi su una lastra di plexiglass/vetro inclinata a 45° sul cruscotto.
 */
@Composable
fun HudScreen(
    nav: NavState,
    fix: Fix?,
    limit: Int?,
    over: Boolean,
    camera: CameraAlert?,
    heading: Float?,
    flip: HudFlip,
    knots: Boolean,
    onExit: () -> Unit,
    onFlip: () -> Unit,
) {
    val c = Hud
    var showControls by remember { mutableStateOf(true) }
    LaunchedEffect(showControls) { if (showControls) { delay(4000); showControls = false } }
    Box(Modifier.fillMaxSize().background(Color.Black).clickable { showControls = !showControls }) {
        BoxWithConstraints(
            Modifier.fillMaxSize().graphicsLayer {
                when (flip) {
                    HudFlip.VERTICAL -> scaleY = -1f
                    HudFlip.HORIZONTAL -> scaleX = -1f
                    HudFlip.NONE -> {}
                }
            }.padding(24.dp)
        ) {
            val landscape = maxWidth > maxHeight
            val speed = fix?.kmh ?: 0f
            val speedTxt = "${(if (knots) speed / 1.852f else speed).toInt()}"
            val speedColor = if (over) c.danger else Color.White
            if (nav.active) {
                if (landscape) {
                    Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceEvenly) {
                        ManeuverArrow(nav.next, c.accent, size = 170.dp)
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(Geo.formatDist(nav.distToNext), color = c.accent, fontSize = 64.sp, fontWeight = FontWeight.Black, style = Num)
                            Text(nav.next?.streets?.ifBlank { null } ?: nav.next?.instruction ?: "", color = Color.White, fontSize = 22.sp,
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.width(320.dp))
                            Spacer(Modifier.height(10.dp))
                            Text("${Geo.formatClock(nav.etaMillis)} · ${Geo.formatDist(nav.remainingM)}", color = c.textDim, fontSize = 20.sp)
                        }
                        SpeedBlock(speedTxt, speedColor, limit, knots)
                    }
                } else {
                    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.SpaceEvenly) {
                        ManeuverArrow(nav.next, c.accent, size = 190.dp)
                        Text(Geo.formatDist(nav.distToNext), color = c.accent, fontSize = 72.sp, fontWeight = FontWeight.Black, style = Num)
                        Text(nav.next?.streets?.ifBlank { null } ?: nav.next?.instruction ?: "", color = Color.White, fontSize = 24.sp,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                        SpeedBlock(speedTxt, speedColor, limit, knots)
                        Text("${Geo.formatClock(nav.etaMillis)} · ${Geo.formatDist(nav.remainingM)}", color = c.textDim, fontSize = 22.sp)
                    }
                }
            } else {
                Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Text(speedTxt, color = speedColor, fontSize = 150.sp, fontWeight = FontWeight.Black, style = Num)
                    Text(if (knots) "kn" else "km/h", color = c.textDim, fontSize = 26.sp)
                    Spacer(Modifier.height(16.dp))
                    val h = fix?.bearing?.toDouble() ?: heading?.toDouble()
                    if (h != null) Text("${Geo.cardinal(h)}  ${h.toInt()}°", color = c.accent, fontSize = 40.sp, fontWeight = FontWeight.Bold)
                    if (limit != null) LimitSign(limit, Modifier.padding(top = 18.dp))
                }
            }
            if (camera != null) {
                Box(Modifier.align(Alignment.TopCenter).clip(RoundedCornerShape(14.dp)).background(c.danger).padding(horizontal = 18.dp, vertical = 8.dp)) {
                    Text(
                        if (camera.zoneOnly) tr("ZONA DI CONTROLLO", "DANGER ZONE") else "📷 ${Geo.formatDist(camera.distanceM)}",
                        color = Color.White, fontSize = 30.sp, fontWeight = FontWeight.Black,
                    )
                }
            }
        }
        if (showControls) {
            Row(Modifier.align(Alignment.BottomCenter).padding(24.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                HudButton(tr("Capovolgi", "Flip"), onFlip)
                HudButton(tr("Esci HUD", "Exit HUD"), onExit)
            }
        }
    }
}

@Composable
private fun SpeedBlock(speed: String, color: Color, limit: Int?, knots: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(speed, color = color, fontSize = 84.sp, fontWeight = FontWeight.Black, style = Num)
            Text(if (knots) "kn" else "km/h", color = Hud.textDim, fontSize = 18.sp)
        }
        if (limit != null) LimitSign(limit, Modifier.padding(start = 18.dp))
    }
}

@Composable
private fun LimitSign(limit: Int, modifier: Modifier = Modifier) {
    Box(modifier.size(96.dp).clip(CircleShape).border(9.dp, Color(0xFFFF2D2D), CircleShape), contentAlignment = Alignment.Center) {
        Text("$limit", color = Color.White, fontSize = 38.sp, fontWeight = FontWeight.Black)
    }
}

@Composable
private fun HudButton(text: String, onClick: () -> Unit) {
    Box(
        Modifier.clip(RoundedCornerShape(50)).border(2.dp, Hud.accent, RoundedCornerShape(50)).clickable(onClick = onClick)
            .padding(horizontal = 22.dp, vertical = 12.dp)
    ) { Text(text, color = Hud.accent, fontSize = 18.sp, fontWeight = FontWeight.Bold) }
}

@Suppress("unused")
private fun Modifier.fullWidth() = this.fillMaxWidth()
