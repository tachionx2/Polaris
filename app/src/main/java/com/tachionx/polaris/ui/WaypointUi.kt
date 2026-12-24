package com.tachionx.polaris.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.track.Waypoint
import com.tachionx.polaris.util.Geo
import kotlinx.coroutines.launch

/** Miniatura di una foto salvata; tocco = vista a schermo intero. */
@Composable
fun PhotoSmall(name: String, size: Dp = 56.dp, onClick: (() -> Unit)? = null) {
    val file = Core.store.photoFile(name)
    val bmp = remember(file.path) {
        runCatching {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(file.path, o)
            var s = 1
            while (maxOf(o.outWidth, o.outHeight) / (s * 2) >= 240) s *= 2
            android.graphics.BitmapFactory.decodeFile(file.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = s })?.asImageBitmap()
        }.getOrNull()
    }
    var big by remember { mutableStateOf(false) }
    if (bmp != null) Image(bmp, null, Modifier.size(size).clip(RoundedCornerShape(10.dp)).clickable { onClick?.invoke() ?: run { big = true } },
        contentScale = ContentScale.Crop)
    if (big) PhotoViewer(name) { big = false }
}

@Composable
fun PhotoViewer(name: String, onClose: () -> Unit) {
    val file = Core.store.photoFile(name)
    val bmp = remember(file.path) { runCatching { android.graphics.BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull() }
    Dialog(onDismissRequest = onClose, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(Modifier.fillMaxSize().background(Color.Black).clickable { onClose() }, contentAlignment = Alignment.Center) {
            if (bmp != null) Image(bmp, null, Modifier.fillMaxWidth(), contentScale = ContentScale.Fit)
            Icon(Icons.Filled.Close, null, Modifier.align(Alignment.TopEnd).padding(18.dp).size(30.dp), tint = Color.White)
        }
    }
}

/**
 * Punto di interesse / checkpoint: icona, nome, nota e fino a 2 foto (scatto o galleria, salvate ridotte).
 * Le foto aggiunte e poi scartate vengono cancellate subito, per non lasciare file inutili.
 */
@Composable
fun WaypointDialog(
    initial: Waypoint?,
    hint: String,
    onDismiss: () -> Unit,
    onDelete: (() -> Unit)? = null,
    onRemovePhoto: (String) -> Unit = { Core.store.deletePhoto(it) },
    onCamera: (() -> Unit)? = null,
    onSave: (Waypoint) -> Unit,
) {
    val pal = LocalPal.current
    val scope = rememberCoroutineScope()
    var name by remember { mutableStateOf(initial?.name ?: "") }
    var desc by remember { mutableStateOf(initial?.desc ?: "") }
    var emoji by remember { mutableStateOf(initial?.emoji ?: "📍") }
    val photos = remember { mutableStateListOf<String>().apply { addAll(initial?.photos ?: emptyList()) } }
    val added = remember { mutableListOf<String>() }
    var busy by remember { mutableStateOf(false) }
    var shot by remember { mutableStateOf<Pair<java.io.File, android.net.Uri>?>(null) }
    var confirmDel by remember { mutableStateOf(false) }
    fun addPhoto(uri: android.net.Uri, temp: java.io.File?) {
        busy = true
        scope.launch {
            Core.store.importPhoto(uri)?.let { if (photos.size < 2) { photos.add(it); added.add(it) } else Core.store.deletePhoto(it) }
            temp?.delete()   // lo scatto originale a piena risoluzione non serve più
            busy = false
        }
    }
    val gallery = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri -> if (uri != null) addPhoto(uri, null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.TakePicture()) { ok -> shot?.let { (f, u) -> if (ok) addPhoto(u, f) else f.delete() }; shot = null }
    fun cancel() { added.forEach { Core.store.deletePhoto(it) }; onDismiss() }

    AlertDialog(onDismissRequest = { cancel() },
        title = { Text(if (initial != null) tr("Punto di interesse", "Point of interest") else tr("Nuovo punto", "New point")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(hint, fontSize = 12.sp, color = pal.textDim)
                // un tocco: non è un punto del percorso ma un autovelox da ricordare per sempre
                if (onCamera != null) Row(Modifier.fillMaxWidth().padding(top = 8.dp).clip(RoundedCornerShape(12.dp)).background(pal.danger.copy(alpha = 0.12f))
                    .clickable { added.forEach { Core.store.deletePhoto(it) }; onCamera() }.padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text("📷", fontSize = 18.sp); Spacer(Modifier.width(10.dp))
                    Text(tr("È un autovelox: segnalalo", "It's a speed camera: report it"), color = pal.danger, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf("📍", "⭐", "📸", "⛰️", "🌅", "💧", "⛺", "⚠️", "🍴", "☕", "⛽", "🅿️", "⛪", "🏁").forEach { e -> Pill(e, selected = emoji == e) { emoji = e } }
                }
                OutlinedTextField(name, { name = it }, label = { Text(tr("Nome", "Name")) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(desc, { desc = it }, label = { Text(tr("Cosa c'è qui (facoltativo)", "What's here (optional)")) }, modifier = Modifier.fillMaxWidth(), maxLines = 4)
                Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    photos.toList().forEach { ph ->
                        Box {
                            PhotoSmall(ph, 64.dp)
                            Box(Modifier.align(Alignment.TopEnd).padding(2.dp).size(22.dp).clip(CircleShape).background(Color(0xCC000000))
                                .clickable { photos.remove(ph); if (ph in added) { added.remove(ph); Core.store.deletePhoto(ph) } },
                                contentAlignment = Alignment.Center) { Text("✕", color = Color.White, fontSize = 12.sp) }
                        }
                    }
                    if (photos.size < 2) Column {
                        TextButton({ runCatching { val t = Core.store.captureTarget(); shot = t; camera.launch(t.second) } }, enabled = !busy) { Text("📷 " + tr("Scatta", "Camera")) }
                        TextButton({ gallery.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)) }, enabled = !busy) { Text("🖼️ " + tr("Galleria", "Gallery")) }
                    }
                }
                if (busy) Text(tr("Salvo la foto…", "Saving photo…"), fontSize = 12.sp, color = pal.textDim)
                else if (photos.size >= 2) Text(tr("Massimo 2 foto per punto", "Up to 2 photos per point"), fontSize = 11.sp, color = pal.textDim)
                if (onDelete != null) TextButton({ confirmDel = true }) { Text(tr("Elimina punto", "Delete point"), color = pal.danger) }
            }
        },
        confirmButton = {
            TextButton({
                // le foto originali tolte dall'utente si cancellano solo al salvataggio
                initial?.photos?.filter { it !in photos }?.forEach { onRemovePhoto(it) }
                onSave(Waypoint(initial?.lat ?: 0.0, initial?.lon ?: 0.0, name.trim().ifBlank { tr("Punto", "Point") }, desc.trim(),
                    photos.getOrNull(0), emoji, photos.getOrNull(1), initial?.time))
            }, enabled = !busy) { Text(tr("Salva", "Save")) }
        },
        dismissButton = { TextButton({ cancel() }) { Text(tr("Annulla", "Cancel")) } })
    if (confirmDel) AlertDialog(onDismissRequest = { confirmDel = false },
        title = { Text(tr("Eliminare il punto?", "Delete this point?")) },
        text = { Text(tr("Verranno cancellate anche le sue foto.", "Its photos will be deleted too.")) },
        confirmButton = { TextButton({ confirmDel = false; added.forEach { Core.store.deletePhoto(it) }; onDelete?.invoke() }) { Text(tr("Elimina", "Delete"), color = pal.danger) } },
        dismissButton = { TextButton({ confirmDel = false }) { Text(tr("Annulla", "Cancel")) } })
}

/** Ospita la finestra del punto aperta dal ViewModel (in viaggio, su una traccia salvata, nel pianificatore). */
@Composable
fun WaypointEditorHost(vm: MainVm) {
    val e by vm.wpEdit.collectAsState()
    val ed = e ?: return
    val hint = when (ed.mode) {
        WpMode.HERE -> tr("Nel punto esatto in cui sei ora", "At the exact spot where you are now")
        WpMode.PLAN_VERTEX -> tr("Sul vertice selezionato del percorso: lo segue se lo sposti", "On the selected route vertex: it follows it if you move it")
        WpMode.PLAN_ADD -> tr("Verrà posizionato al mirino, al centro della mappa", "Placed at the crosshair, in the map center")
        WpMode.TRACK_ADD -> tr("Nel punto scelto sulla mappa", "At the point chosen on the map")
        else -> ed.ll?.let { Geo.dms(it) } ?: ""
    }
    WaypointDialog(ed.initial, hint, onDismiss = { vm.cancelWaypoint() },
        onDelete = if (ed.index >= 0) ({ vm.deleteWaypoint(ed) }) else null,
        onRemovePhoto = { vm.removePhoto(ed, it) },
        onCamera = if (ed.mode == WpMode.HERE) ({ vm.wpEdit.value = null; vm.reportCameraHere() }) else null) { w -> vm.saveWaypoint(ed, w) }
}

/** Anteprima di una traccia o di un percorso creato a mano: checkpoint uno alla volta, con quote e dislivelli. */
@Composable
fun TrackPreviewPanel(vm: MainVm, modifier: Modifier = Modifier) {
    val pal = LocalPal.current
    val kNull by vm.trackPreview.collectAsState()
    val cps by vm.checkpoints.collectAsState()
    val k = kNull ?: return
    val c = cps.getOrNull(k) ?: return
    BackHandler { vm.closeTrackPreview() }
    val list = rememberLazyListState()
    LaunchedEffect(k) { list.animateScrollToItem((k - 1).coerceAtLeast(0)) }
    Panel(modifier.fillMaxWidth(), shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp, bottomStart = 0.dp, bottomEnd = 0.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(tr("Punto ${k + 1} di ${cps.size}", "Point ${k + 1} of ${cps.size}"), color = pal.textDim, fontSize = 13.sp, modifier = Modifier.weight(1f))
            if (c.wpIndex != null) Text(tr("Modifica", "Edit"), color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { vm.editPreviewWaypoint(c.wpIndex) }.padding(horizontal = 10.dp, vertical = 4.dp))
            Icon(Icons.Filled.Close, tr("Chiudi", "Close"), Modifier.size(24.dp).clickable { vm.closeTrackPreview() }, tint = pal.textDim)
        }
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(c.emoji, fontSize = 30.sp)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(c.title, color = pal.text, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(
                    tr("km ", "km ") + String.format(java.util.Locale.ITALY, "%.1f", c.distM / 1000),
                    c.ele?.let { "${it.toInt()} m" },
                ).joinToString(" · "), color = pal.textDim, fontSize = 12.sp)
                c.toNext?.let { Text(it, color = pal.textDim, fontSize = 12.sp) }
            }
        }
        if (c.desc.isNotBlank()) Text(c.desc, color = pal.text, fontSize = 13.sp, maxLines = 4, overflow = TextOverflow.Ellipsis)
        if (c.photos.isNotEmpty()) Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) { c.photos.forEach { PhotoSmall(it, 72.dp) } }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn("◀ " + tr("Indietro", "Back"), Modifier.weight(1f)) { if (k > 0) vm.showCheckpoint(k - 1) }
            PrimaryBtn(tr("Avanti", "Next") + " ▶", Modifier.weight(1f), color = if (k < cps.lastIndex) null else pal.textDim) { if (k < cps.lastIndex) vm.showCheckpoint(k + 1) }
        }
        LazyColumn((if ((androidx.compose.ui.platform.LocalConfiguration.current.orientation == android.content.res.Configuration.ORIENTATION_LANDSCAPE)) Modifier.weight(1f, fill = false) else Modifier.heightIn(max = 150.dp)).padding(top = 8.dp), state = list) {
            items(cps.size) { i ->
                val x = cps[i]
                Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp))
                    .background(if (i == k) pal.accent.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable { vm.showCheckpoint(i) }.padding(horizontal = 6.dp, vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(x.emoji, fontSize = 15.sp, modifier = Modifier.width(26.dp))
                    Text(x.title, color = pal.text, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (x.photos.isNotEmpty()) Text("📷", fontSize = 11.sp)
                    Text(String.format(java.util.Locale.ITALY, " %.1f km", x.distM / 1000), color = pal.textDim, fontSize = 12.sp)
                }
            }
        }
    }
}
