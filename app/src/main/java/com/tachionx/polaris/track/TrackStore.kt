package com.tachionx.polaris.track

import android.content.Context
import android.net.Uri
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.File
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/** Archivio locale di tracce, percorsi pianificati e itinerari, con import/export. */
class TrackStore(private val ctx: Context) {
    private val dir = File(ctx.filesDir, "tracks").apply { mkdirs() }
    val photoDir = File(ctx.filesDir, "photos").apply { mkdirs() }
    private val _all = MutableStateFlow<List<Track>>(emptyList())
    val all: StateFlow<List<Track>> = _all

    /** Bozze delle registrazioni in corso: sopravvivono a chiusure forzate e vengono recuperate. */
    private val draftDir = File(ctx.filesDir, "rec").apply { mkdirs() }

    private fun readTrack(f: File): Track? = runCatching {
        val text = if (f.name.endsWith(".pt")) java.util.zip.GZIPInputStream(f.inputStream()).use { String(it.readBytes(), Charsets.UTF_8) } else f.readText()
        Track.fromJson(JSONObject(text))
    }.getOrNull()

    /** Formato interno compatto: JSON v2 (delta interi) compresso gzip, ~10 volte più piccolo del GPX. */
    private fun writeTrack(t: Track, f: File) {
        val tmp = File(f.parentFile, f.name + ".tmp")
        java.util.zip.GZIPOutputStream(tmp.outputStream()).use { it.write(t.toJson(compact = true).toString().toByteArray()) }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    suspend fun reload() = withContext(Dispatchers.IO) {
        _all.value = dir.listFiles { f -> f.name.endsWith(".json") || f.name.endsWith(".pt") }.orEmpty()
            .mapNotNull { f -> readTrack(f) }
            .distinctBy { it.id }
            .sortedByDescending { it.created }
    }

    suspend fun save(t: Track) = withContext(Dispatchers.IO) {
        writeTrack(t, File(dir, "${t.id}.pt"))
        File(dir, "${t.id}.json").delete()
        // aggiorna l'elenco in memoria: niente rilettura di tutte le tracce a ogni salvataggio
        synchronized(this@TrackStore) { _all.value = (_all.value.filter { it.id != t.id } + t).sortedByDescending { it.created } }
    }

    fun saveDraft(t: Track) = runCatching { writeTrack(t, File(draftDir, "${t.id}.pt")) }
    fun deleteDraft(id: String) { File(draftDir, "$id.pt").delete() }

    /** Registrazioni interrotte (app chiusa dal sistema): le salva nell'archivio. Restituisce quante. */
    suspend fun recoverDrafts(activeIds: Set<String>): Int = withContext(Dispatchers.IO) {
        var n = 0
        draftDir.listFiles { f -> f.name.endsWith(".pt") }.orEmpty().forEach { f ->
            val t = readTrack(f)
            if (t != null && t.id in activeIds) return@forEach
            if (t != null && t.points.size >= 2) {
                writeTrack(t.copy(name = t.name + " · " + com.tachionx.polaris.data.tr("recuperata", "recovered")), File(dir, "${t.id}.pt"))
                n++
            }
            f.delete()
        }
        if (n > 0) reload()
        n
    }

    suspend fun delete(t: Track) = withContext(Dispatchers.IO) {
        File(dir, "${t.id}.json").delete()
        File(dir, "${t.id}.pt").delete()
        t.waypoints.flatMap { it.photos }.forEach { File(photoDir, it).delete() }
        reload()
    }

    fun photoFile(name: String) = File(photoDir, name)

    /**
     * Copia una foto ridotta (lato lungo max 1600 px, JPEG 80%: di solito 200–400 kB),
     * raddrizzata secondo l'orientamento dello scatto. Se la riduzione fallisce, copia l'originale.
     */
    suspend fun importPhoto(uri: Uri): String? = withContext(Dispatchers.IO) {
        val name = "p_${System.currentTimeMillis()}_${photoSeq.incrementAndGet()}.jpg"
        val out = File(photoDir, name)
        val ok = runCatching {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            ctx.contentResolver.openInputStream(uri)?.use { android.graphics.BitmapFactory.decodeStream(it, null, o) }
            val longSide = maxOf(o.outWidth, o.outHeight)
            if (longSide <= 0) error("no image")
            var sample = 1
            while (longSide / (sample * 2) >= 1600) sample *= 2
            var bmp = ctx.contentResolver.openInputStream(uri)?.use {
                android.graphics.BitmapFactory.decodeStream(it, null, android.graphics.BitmapFactory.Options().apply { inSampleSize = sample })
            } ?: error("decode")
            val rot = runCatching {
                ctx.contentResolver.openInputStream(uri)?.use { s ->
                    when (androidx.exifinterface.media.ExifInterface(s).getAttributeInt(androidx.exifinterface.media.ExifInterface.TAG_ORIENTATION, 1)) {
                        6 -> 90f; 3 -> 180f; 8 -> 270f; else -> 0f
                    }
                } ?: 0f
            }.getOrDefault(0f)
            val scale = 1600f / maxOf(bmp.width, bmp.height)
            if (scale < 1f || rot != 0f) {
                val m = android.graphics.Matrix().apply { if (scale < 1f) postScale(scale, scale); if (rot != 0f) postRotate(rot) }
                val b2 = android.graphics.Bitmap.createBitmap(bmp, 0, 0, bmp.width, bmp.height, m, true)
                if (b2 !== bmp) bmp.recycle()
                bmp = b2
            }
            out.outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 80, it) }
            bmp.recycle()
            true
        }.getOrDefault(false)
        if (ok) return@withContext name
        runCatching {
            ctx.contentResolver.openInputStream(uri)?.use { input -> out.outputStream().use { input.copyTo(it) } }
            name
        }.getOrNull()
    }

    private val photoSeq = java.util.concurrent.atomic.AtomicInteger()

    fun deletePhoto(name: String) { runCatching { File(photoDir, name).delete() } }

    /** File temporaneo per uno scatto con la fotocamera (poi ridotto con importPhoto). */
    fun captureTarget(): Pair<File, Uri> {
        val d = File(ctx.cacheDir, "share").apply { mkdirs() }
        val f = File(d, "shot_${System.currentTimeMillis()}.jpg")
        return f to androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".files", f)
    }

    // ---------------------------- EXPORT ----------------------------

    private fun iso(t: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun toGpx(t: Track): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"Polaris\" xmlns=\"http://www.topografix.com/GPX/1/1\" xmlns:gpxtpx=\"http://www.garmin.com/xmlschemas/TrackPointExtension/v2\">\n")
        append("  <metadata><name>${esc(t.name)}</name><time>${iso(t.created)}</time></metadata>\n")
        for (w in t.waypoints) {
            append("  <wpt lat=\"${w.lat}\" lon=\"${w.lon}\"><name>${esc(w.name)}</name>")
            if (w.desc.isNotBlank()) append("<desc>${esc(w.desc)}</desc>")
            append("</wpt>\n")
        }
        if (t.kind == TrackKind.ITINERARY && t.points.isEmpty()) {
            append("  <rte><name>${esc(t.name)}</name>\n")
            for (w in t.waypoints) append("    <rtept lat=\"${w.lat}\" lon=\"${w.lon}\"><name>${esc(w.name)}</name></rtept>\n")
            append("  </rte>\n")
        } else {
            val gpxType = when (t.act) {
                Activity.WALK, Activity.NORDIC -> "walking"; Activity.HIKE -> "hiking"
                Activity.JOG, Activity.RUN -> "running"; Activity.SKI_XC -> "cross_country_skiing"; Activity.SKI -> "alpine_skiing"
                Activity.BIKE -> "cycling"; Activity.MTB -> "mountain_biking"; Activity.MOTOCROSS, Activity.MOTO -> "motorcycling"
                Activity.CAR -> "driving"; Activity.BOAT -> "boating"; Activity.PADDLE -> "kayaking"; Activity.HORSE -> "horseback_riding"
                Activity.CLIMB -> "rock_climbing"; Activity.AUTO, null -> null
            }
            append("  <trk><name>${esc(t.name)}</name>")
            gpxType?.let { append("<type>$it</type>") }
            append("<trkseg>\n")
            val breaks = t.segStarts.toSet()
            t.points.forEachIndexed { i, p ->
                if (i in breaks && i > 0) append("  </trkseg><trkseg>\n")
                append("    <trkpt lat=\"${p.lat}\" lon=\"${p.lon}\">")
                p.ele?.let { append("<ele>${String.format(Locale.US, "%.1f", it)}</ele>") }
                p.time?.let { append("<time>${iso(it)}</time>") }
                p.speed?.let { append("<extensions><gpxtpx:TrackPointExtension><gpxtpx:speed>${String.format(Locale.US, "%.2f", it)}</gpxtpx:speed></gpxtpx:TrackPointExtension></extensions>") }
                append("</trkpt>\n")
            }
            append("  </trkseg></trk>\n")
        }
        append("</gpx>\n")
    }

    fun toKml(t: Track, kmz: Boolean = false): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>\n")
        append("<name>${esc(t.name)}</name>\n")
        append("<Style id=\"l\"><LineStyle><color>ff2a7fff</color><width>5</width></LineStyle></Style>\n")
        for (w in t.waypoints) {
            val photos = if (kmz) w.photos.filter { File(photoDir, it).exists() } else emptyList()
            val desc = if (photos.isEmpty()) esc(w.desc) else
                "<![CDATA[" + esc(w.desc).replace("\n", "<br/>") + photos.joinToString("") { "<br/><img src=\"files/$it\" width=\"480\"/>" }.replace("]]>", "") + "]]>"
            append("<Placemark><name>${esc(w.name)}</name><description>$desc</description>")
            append("<Point><coordinates>${w.lon},${w.lat}</coordinates></Point></Placemark>\n")
        }
        val line = if (t.points.isNotEmpty()) t.points.map { Triple(it.lon, it.lat, it.ele ?: 0.0) }
        else t.waypoints.map { Triple(it.lon, it.lat, 0.0) }
        if (line.size >= 2) {
            append("<Placemark><name>${esc(t.name)}</name><styleUrl>#l</styleUrl><LineString><tessellate>1</tessellate><coordinates>\n")
            line.forEach { append("${it.first},${it.second},${String.format(Locale.US, "%.1f", it.third)} ") }
            append("\n</coordinates></LineString></Placemark>\n")
        }
        append("</Document></kml>\n")
    }

    /** KMZ: doc.kml + cartella files/ con le foto dei punti, richiamate nelle loro descrizioni (Google Earth, My Maps…). */
    fun writeKmz(t: Track, out: File) {
        ZipOutputStream(out.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("doc.kml"))
            z.write(toKml(t, kmz = true).toByteArray())
            z.closeEntry()
            for (p in t.waypoints.flatMap { it.photos }.distinct()) {
                val f = File(photoDir, p)
                if (!f.exists()) continue
                z.putNextEntry(ZipEntry("files/$p"))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    /** Formato proprietario .polaris: zip con track.json e le foto dei punti. */
    fun writePolaris(t: Track, out: File) {
        ZipOutputStream(out.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("track.json"))
            z.write(t.toJson().toString().toByteArray())
            z.closeEntry()
            for (p in t.waypoints.flatMap { it.photos }) {
                val f = File(photoDir, p)
                if (!f.exists()) continue
                z.putNextEntry(ZipEntry("photos/$p"))
                f.inputStream().use { it.copyTo(z) }
                z.closeEntry()
            }
        }
    }

    fun exportFile(t: Track, format: String): File {
        val share = File(ctx.cacheDir, "share").apply { mkdirs() }
        val safe = t.name.replace(Regex("[^A-Za-z0-9àèéìòù _-]"), "").trim().ifBlank { "traccia" }.take(60)
        return when (format) {
            "kml" -> File(share, "$safe.kml").apply { writeText(toKml(t)) }
            "kmz" -> File(share, "$safe.kmz").apply { writeKmz(t, this) }
            "polaris" -> File(share, "$safe.polaris").apply { writePolaris(t, this) }
            else -> File(share, "$safe.gpx").apply { writeText(toGpx(t)) }
        }
    }

    // ---------------------------- IMPORT ----------------------------

    suspend fun import(uri: Uri, displayName: String?): Track? = withContext(Dispatchers.IO) {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext null
        val name = (displayName ?: uri.lastPathSegment ?: "Traccia importata").substringAfterLast('/').substringBeforeLast('.')
        val t = when {
            bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() ->
                if (zipHas(bytes, "track.json")) readPolaris(bytes.inputStream()) else readKmz(bytes, name)
            else -> {
                val text = String(bytes, Charsets.UTF_8)
                when {
                    text.contains("<kml", ignoreCase = true) -> parseKml(text, name)
                    text.contains("<gpx", ignoreCase = true) -> parseGpx(text, name)
                    text.trimStart().startsWith("{") -> Track.fromJson(JSONObject(text))
                    else -> null
                }
            }
        } ?: return@withContext null
        val fixed = t.copy(id = "t${System.currentTimeMillis()}", kind = if (t.kind == TrackKind.RECORDED) TrackKind.RECORDED else t.kind)
        save(fixed)
        fixed
    }

    private fun zipHas(bytes: ByteArray, entry: String): Boolean = runCatching {
        ZipInputStream(bytes.inputStream()).use { z ->
            var e = z.nextEntry
            while (e != null) { if (e.name == entry) return true; e = z.nextEntry }
        }
        false
    }.getOrDefault(false)

    /**
     * KMZ (KML compresso, Google Earth/My Maps, Wikiloc…): legge il KML e le foto allegate.
     * Le immagini richiamate nella descrizione di un punto diventano le sue foto (max 2, ridotte).
     */
    private suspend fun readKmz(bytes: ByteArray, fallbackName: String): Track? {
        val tmp = File(ctx.cacheDir, "kmz_${System.nanoTime()}").apply { mkdirs() }
        try {
            var kml: String? = null
            val images = HashMap<String, File>()
            ZipInputStream(bytes.inputStream()).use { z ->
                var e = z.nextEntry
                while (e != null) {
                    val n = e.name
                    if (!e.isDirectory) when {
                        n.endsWith(".kml", true) && (kml == null || n.equals("doc.kml", true)) -> kml = String(z.readBytes(), Charsets.UTF_8)
                        Regex("\\.(jpe?g|png|webp|gif)$", RegexOption.IGNORE_CASE).containsMatchIn(n) && images.size < 400 -> {
                            val f = File(tmp, "i${images.size}_" + n.substringAfterLast('/').replace(Regex("[^A-Za-z0-9._-]"), "_"))
                            f.outputStream().use { z.copyTo(it) }
                            images[n.trimStart('/')] = f
                        }
                    }
                    e = z.nextEntry
                }
            }
            val text = kml ?: return null
            val stored = HashMap<String, String>()
            val t = parseKml(text, fallbackName) { src ->
                val key = src.removePrefix("./").trimStart('/')
                val f = images[key] ?: images.entries.firstOrNull { it.key.substringAfterLast('/') == key.substringAfterLast('/') }?.value
                f?.let { file -> stored[file.path] ?: importPhoto(Uri.fromFile(file))?.also { stored[file.path] = it } }
            }
            return t
        } finally {
            tmp.deleteRecursively()
        }
    }

    private fun readPolaris(input: InputStream): Track? {
        var track: Track? = null
        val renamed = HashMap<String, String>()
        ZipInputStream(input).use { z ->
            var e = z.nextEntry
            while (e != null) {
                when {
                    e.name == "track.json" -> track = Track.fromJson(JSONObject(String(z.readBytes(), Charsets.UTF_8)))
                    e.name.startsWith("photos/") && !e.isDirectory -> {
                        val orig = e.name.removePrefix("photos/").substringAfterLast('/')
                        val newName = "i${System.nanoTime()}_$orig"
                        File(photoDir, newName).outputStream().use { z.copyTo(it) }
                        renamed[orig] = newName
                    }
                }
                e = z.nextEntry
            }
        }
        return track?.let { t -> t.copy(waypoints = t.waypoints.map { w -> w.copy(photo = w.photo?.let { renamed[it] ?: it }, photo2 = w.photo2?.let { renamed[it] ?: it }) }) }
    }

    private fun parseIso(s: String): Long? = runCatching {
        val clean = s.trim().replace(Regex("\\.\\d+"), "")
        val fmt = if (clean.endsWith("Z")) "yyyy-MM-dd'T'HH:mm:ss'Z'" else "yyyy-MM-dd'T'HH:mm:ssXXX"
        SimpleDateFormat(fmt, Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.parse(clean)?.time
    }.getOrNull()

    fun parseGpx(text: String, fallbackName: String): Track {
        val p = Xml.newPullParser()
        p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
        p.setInput(text.reader())
        val pts = ArrayList<TrackPoint>()
        val wps = ArrayList<Waypoint>()
        val rte = ArrayList<TrackPoint>()
        var name: String? = null
        var curLat = 0.0
        var curLon = 0.0
        var curEle: Double? = null
        var curTime: Long? = null
        var curSpeed: Float? = null
        var gpxType: String? = null
        var curName = ""
        var curDesc = ""
        var inPoint: String? = null
        var tag = ""
        while (p.eventType != XmlPullParser.END_DOCUMENT) {
            when (p.eventType) {
                XmlPullParser.START_TAG -> {
                    tag = p.name.substringAfter(':')
                    if (tag == "trkpt" || tag == "wpt" || tag == "rtept") {
                        inPoint = tag
                        curLat = p.getAttributeValue(null, "lat")?.toDoubleOrNull() ?: 0.0
                        curLon = p.getAttributeValue(null, "lon")?.toDoubleOrNull() ?: 0.0
                        curEle = null; curTime = null; curSpeed = null; curName = ""; curDesc = ""
                    }
                }
                XmlPullParser.TEXT -> {
                    val v = p.text?.trim().orEmpty()
                    if (v.isNotEmpty()) when (tag) {
                        "ele" -> curEle = v.toDoubleOrNull()
                        "time" -> if (inPoint != null) curTime = parseIso(v)
                        "speed" -> if (inPoint != null) curSpeed = v.toFloatOrNull()
                        "type" -> if (inPoint == null && gpxType == null) gpxType = v
                        "name" -> if (inPoint != null) curName = v else if (name == null) name = v
                        "desc", "cmt" -> if (inPoint != null) curDesc = v
                    }
                }
                XmlPullParser.END_TAG -> {
                    val t = p.name.substringAfter(':')
                    when (t) {
                        "trkpt" -> pts.add(TrackPoint(curLat, curLon, curEle, curTime, curSpeed))
                        "rtept" -> rte.add(TrackPoint(curLat, curLon, curEle, curTime)).also {
                            if (curName.isNotBlank()) wps.add(Waypoint(curLat, curLon, curName, curDesc))
                        }
                        "wpt" -> wps.add(Waypoint(curLat, curLon, curName.ifBlank { "Punto" }, curDesc))
                    }
                    if (t == inPoint) inPoint = null
                    tag = ""
                }
            }
            p.next()
        }
        val line = if (pts.isNotEmpty()) pts else rte
        return Track(
            id = "t${System.currentTimeMillis()}",
            name = name ?: fallbackName,
            kind = TrackKind.IMPORTED,
            vehicle = "CAR",
            created = line.firstOrNull()?.time ?: System.currentTimeMillis(),
            points = line,
            waypoints = wps,
            activity = when (gpxType?.lowercase()) {
                "walking" -> "WALK"; "hiking" -> "HIKE"; "running" -> "RUN"; "cross_country_skiing" -> "SKI_XC"
                "alpine_skiing" -> "SKI"; "cycling", "road_biking" -> "BIKE"; "mountain_biking" -> "MTB"
                "motorcycling" -> "MOTO"; "driving" -> "CAR"; "boating" -> "boat"; "sailing" -> "sail"
                "kayaking", "canoeing" -> "kayak"; "swimming" -> "swim"; "horseback_riding" -> "horse"; "rock_climbing" -> "climb"; else -> null
            },
        )
    }

    private fun kmlText(raw: String): String = raw.replace(Regex("<!\\[CDATA\\[|]]>"), "")
        .replace(Regex("<br\\s*/?>", RegexOption.IGNORE_CASE), "\n").replace(Regex("<[^>]+>"), "")
        .replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ").replace("&amp;", "&")
        .lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n")

    suspend fun parseKml(text: String, fallbackName: String, photoFor: suspend (String) -> String? = { null }): Track {
        val pts = ArrayList<TrackPoint>()
        val wps = ArrayList<Waypoint>()
        val docName = Regex("<name>\\s*(?:<!\\[CDATA\\[)?(.*?)(?:]]>)?\\s*</name>", RegexOption.DOT_MATCHES_ALL).find(text)?.groupValues?.get(1)
        val placemarks = Regex("<Placemark.*?</Placemark>", RegexOption.DOT_MATCHES_ALL).findAll(text)
        for (pm in placemarks) {
            val body = pm.value
            val pmName = Regex("<name>\\s*(?:<!\\[CDATA\\[)?(.*?)(?:]]>)?\\s*</name>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1)?.trim() ?: "Punto"
            val coordsBlocks = Regex("<coordinates>(.*?)</coordinates>", RegexOption.DOT_MATCHES_ALL).findAll(body).map { it.groupValues[1] }.toList()
            val isLine = body.contains("<LineString") || body.contains("<gx:Track")
            for (block in coordsBlocks) {
                val tuples = block.trim().split(Regex("\\s+")).mapNotNull { tok ->
                    val c = tok.split(',')
                    val lon = c.getOrNull(0)?.toDoubleOrNull()
                    val lat = c.getOrNull(1)?.toDoubleOrNull()
                    if (lat != null && lon != null) TrackPoint(lat, lon, c.getOrNull(2)?.toDoubleOrNull()) else null
                }
                if (isLine) pts.addAll(tuples) else tuples.firstOrNull()?.let {
                    val rawDesc = Regex("<description>(.*?)</description>", RegexOption.DOT_MATCHES_ALL).find(body)?.groupValues?.get(1) ?: ""
                    val unesc = rawDesc.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&amp;", "&")
                    // CDATA = HTML vero; altrimenti HTML solo se, tolta la codifica XML, contiene davvero dei tag
                    val isHtml = rawDesc.contains("<![CDATA[") || Regex("<(img|br|p|div|a|b|i|span|table|h\\d)\\b", RegexOption.IGNORE_CASE).containsMatchIn(unesc)
                    val html = if (rawDesc.contains("<![CDATA[")) rawDesc else unesc
                    val descText = if (isHtml) kmlText(html) else unesc.replace("&#39;", "'").trim()
                    val srcs = Regex("<img[^>]*src\\s*=\\s*[\"']([^\"']+)[\"']", RegexOption.IGNORE_CASE).findAll(if (isHtml) html else "").map { m -> m.groupValues[1] }
                        .filter { s -> !s.startsWith("http", true) }.distinct().take(2).toList()
                    val photos = srcs.mapNotNull { s -> photoFor(s) }
                    wps.add(Waypoint(it.lat, it.lon, kmlText(pmName).ifBlank { "Punto" }, descText.take(2000), photos.getOrNull(0), "📍", photos.getOrNull(1)))
                }
            }
            if (body.contains("<gx:coord>")) {
                Regex("<gx:coord>(.*?)</gx:coord>").findAll(body).forEach { m ->
                    val c = m.groupValues[1].trim().split(Regex("\\s+"))
                    val lon = c.getOrNull(0)?.toDoubleOrNull()
                    val lat = c.getOrNull(1)?.toDoubleOrNull()
                    if (lat != null && lon != null) pts.add(TrackPoint(lat, lon, c.getOrNull(2)?.toDoubleOrNull()))
                }
            }
        }
        return Track("t${System.currentTimeMillis()}", docName?.trim() ?: fallbackName, TrackKind.IMPORTED, "CAR", System.currentTimeMillis(), pts, wps)
    }
}
