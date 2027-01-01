package com.tachionx.polaris.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.map.MapPalette

/** Palette Polaris: "Sabbia" (chiaro, beige opaco militare) e "Roccia" (scuro, bruno caldo satinato). */
@Immutable
data class Pal(
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceHi: Color,
    val surfaceLo: Color,
    val line: Color,
    val text: Color,
    val textDim: Color,
    val accent: Color,
    val onAccent: Color,
    val good: Color,
    val warn: Color,
    val danger: Color,
    val route: Color,
    val routeCasing: Color,
) {
    val map: MapPalette
        get() = MapPalette(
            route = route.toArgb(), routeCasing = routeCasing.toArgb(),
            routeAlt = (if (dark) Color(0xFF8C7A66) else Color(0xFF9A8C73)).toArgb(),
            track = (if (dark) Color(0xFFFF7A45) else Color(0xFFC2471B)).toArgb(),
            follow = (if (dark) Color(0xFFB98CFF) else Color(0xFF6A3FB5)).toArgb(),
            planned = (if (dark) Color(0xFF7FD1B9) else Color(0xFF2F7D67)).toArgb(),
            // freccia della posizione: blu acceso con bordo bianco, l'unico colore che stacca su mappa chiara, scura e su
            // foto satellitari di campi e boschi (il verde e l'arancio del tema vi si confondevano)
            puck = Color(0xFF1565FF).toArgb(), puckHalo = Color(0xFFFFFFFF).toArgb(),
            stop = (if (dark) Color(0xFF7FD1B9) else Color(0xFF3E6B48)).toArgb(),
            // risultati di ricerca: colore acceso, ben visibile su mappa chiara, scura e satellite
            poi = (if (dark) Color(0xFFFF6A3D) else Color(0xFFE8431F)).toArgb(),
            camera = danger.toArgb(),
        )
}

val Rock = Pal(
    dark = true,
    bg = Color(0xFF17120E),
    surface = Color(0xEE2A211A),
    surfaceHi = Color(0xFF3A2D23),
    surfaceLo = Color(0xFF201912),
    line = Color(0x33F3E3CF),
    text = Color(0xFFF1E6D6),
    textDim = Color(0xFFB9A792),
    accent = Color(0xFFE3A35F),
    onAccent = Color(0xFF241A10),
    good = Color(0xFF8FCB8A),
    warn = Color(0xFFF2C14E),
    danger = Color(0xFFE5574F),
    route = Color(0xFFF0A95B),
    routeCasing = Color(0xFF5A3A1E),
)

val Sand = Pal(
    dark = false,
    bg = Color(0xFFE6DCC8),
    surface = Color(0xF2EFE6D5),
    surfaceHi = Color(0xFFF6F0E3),
    surfaceLo = Color(0xFFDCCFB6),
    line = Color(0x33463A28),
    text = Color(0xFF2B241A),
    textDim = Color(0xFF6E6352),
    accent = Color(0xFF5E6B3A),
    onAccent = Color(0xFFF5F0E2),
    good = Color(0xFF4E7A3A),
    warn = Color(0xFFB07A12),
    danger = Color(0xFFC0392B),
    route = Color(0xFF3F6E7A),
    routeCasing = Color(0xFF213D45),
)

/** Palette ad altissimo contrasto per l'head-up display riflesso sul parabrezza. */
val Hud = Pal(
    dark = true, bg = Color.Black, surface = Color.Black, surfaceHi = Color(0xFF111111), surfaceLo = Color.Black,
    line = Color(0xFF00FFC8), text = Color(0xFF00FFC8), textDim = Color(0xFF00B894), accent = Color(0xFF00FFC8),
    onAccent = Color.Black, good = Color(0xFF00FF66), warn = Color(0xFFFFE100), danger = Color(0xFFFF2D2D),
    route = Color(0xFF00FFC8), routeCasing = Color.Black,
)

val LocalPal = staticCompositionLocalOf { Sand }

@Composable
fun PolarisTheme(pal: Pal, content: @Composable () -> Unit) {
    val scheme = if (pal.dark) darkColorScheme(
        primary = pal.accent, onPrimary = pal.onAccent, background = pal.bg, surface = pal.surfaceHi,
        onSurface = pal.text, onBackground = pal.text, surfaceVariant = pal.surfaceLo, onSurfaceVariant = pal.textDim,
        secondary = pal.accent, outline = pal.line, error = pal.danger,
    ) else lightColorScheme(
        primary = pal.accent, onPrimary = pal.onAccent, background = pal.bg, surface = pal.surfaceHi,
        onSurface = pal.text, onBackground = pal.text, surfaceVariant = pal.surfaceLo, onSurfaceVariant = pal.textDim,
        secondary = pal.accent, outline = pal.line, error = pal.danger,
    )
    CompositionLocalProvider(LocalPal provides pal) {
        MaterialTheme(colorScheme = scheme, content = content)
    }
}

/** Superficie "satinata" (scuro) o "sabbiata opaca" (chiaro): leggero gradiente + bordo sottile. */
fun Modifier.satin(pal: Pal, shape: Shape = RoundedCornerShape(22.dp), elevation: Dp = 6.dp): Modifier = this
    .shadow(elevation, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.25f), spotColor = Color.Black.copy(alpha = 0.35f))
    .clip(shape)
    .background(
        Brush.verticalGradient(
            if (pal.dark) listOf(pal.surfaceHi.copy(alpha = 0.97f), pal.surface, pal.surfaceLo.copy(alpha = 0.97f))
            else listOf(pal.surfaceHi.copy(alpha = 0.98f), pal.surface, pal.surfaceLo.copy(alpha = 0.96f))
        )
    )
    .border(1.dp, pal.line, shape)

@Composable
fun Panel(
    modifier: Modifier = Modifier,
    shape: Shape = RoundedCornerShape(22.dp),
    padding: PaddingValues = PaddingValues(14.dp),
    content: @Composable ColumnScope.() -> Unit,
) {
    val pal = LocalPal.current
    Column(modifier.satin(pal, shape).padding(padding), content = content)
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun RoundBtn(
    icon: ImageVector?,
    contentDesc: String,
    modifier: Modifier = Modifier,
    size: Dp = 48.dp,
    label: String? = null,
    tint: Color? = null,
    bg: Color? = null,
    onLong: (() -> Unit)? = null,
    onClick: () -> Unit,
) {
    val pal = LocalPal.current
    Box(
        modifier
            .size(size)
            .then(if (bg != null) Modifier.shadow(6.dp, CircleShape).clip(CircleShape).background(bg) else Modifier.satin(pal, CircleShape))
            .combinedClickable(onClick = onClick, onLongClick = onLong),
        contentAlignment = Alignment.Center,
    ) {
        if (icon != null) Icon(icon, contentDesc, tint = tint ?: pal.text, modifier = Modifier.size(size * 0.48f))
        else Text(label ?: "", color = tint ?: pal.text, fontWeight = FontWeight.Bold, fontSize = (size.value * 0.30f).sp)
    }
}

@Composable
fun Pill(
    text: String,
    modifier: Modifier = Modifier,
    selected: Boolean = false,
    emoji: String? = null,
    onClick: () -> Unit,
) {
    val pal = LocalPal.current
    Row(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) pal.accent else pal.surfaceLo.copy(alpha = 0.9f))
            .border(1.dp, if (selected) pal.accent else pal.line, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (emoji != null) Text(emoji, fontSize = 15.sp)
        Text(text, color = if (selected) pal.onAccent else pal.text, fontSize = 14.sp, fontWeight = FontWeight.Medium)
    }
}

@Composable
fun Stat(label: String, value: String, modifier: Modifier = Modifier, big: Boolean = false) {
    val pal = LocalPal.current
    Column(modifier) {
        Text(label.uppercase(), color = pal.textDim, fontSize = 10.sp, letterSpacing = 1.2.sp, fontWeight = FontWeight.Medium)
        Text(value, color = pal.text, fontSize = if (big) 26.sp else 17.sp, fontWeight = FontWeight.SemiBold, style = Num)
    }
}

@Composable
fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    Text(text.uppercase(), color = pal.textDim, fontSize = 11.sp, letterSpacing = 1.6.sp, fontWeight = FontWeight.SemiBold,
        modifier = modifier.padding(top = 14.dp, bottom = 6.dp))
}

@Composable
fun StatRow(content: @Composable RowScope.() -> Unit) {
    Row(Modifier.padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), content = content)
}

val Num = TextStyle(fontFamily = FontFamily.SansSerif, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.5).sp)
