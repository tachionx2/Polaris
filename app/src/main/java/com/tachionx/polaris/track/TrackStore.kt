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

    suspend fun reload() = withContext(Dispatchers.IO) {
        _all.value = dir.listFiles { f -> f.name.endsWith(".json") }.orEmpty()
            .mapNotNull { f -> runCatching { Track.fromJson(JSONObject(f.readText())) }.getOrNull() }
            .sortedByDescending { it.created }
    }

    suspend fun save(t: Track) = withContext(Dispatchers.IO) {
        val f = File(dir, "${t.id}.json")
        val tmp = File(dir, "${t.id}.json.tmp")
        tmp.writeText(t.toJson().toString())
        tmp.renameTo(f)
        reload()
    }

    suspend fun delete(t: Track) = withContext(Dispatchers.IO) {
        File(dir, "${t.id}.json").delete()
        t.waypoints.mapNotNull { it.photo }.forEach { File(photoDir, it).delete() }
        reload()
    }

    fun photoFile(name: String) = File(photoDir, name)

    suspend fun importPhoto(uri: Uri): String? = withContext(Dispatchers.IO) {
        runCatching {
            val name = "p_${System.currentTimeMillis()}.jpg"
            ctx.contentResolver.openInputStream(uri)?.use { input ->
                File(photoDir, name).outputStream().use { input.copyTo(it) }
            }
            name
        }.getOrNull()
    }

    // ---------------------------- EXPORT ----------------------------

    private fun iso(t: Long): String = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(t))

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    fun toGpx(t: Track): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"Polaris\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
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
            append("  <trk><name>${esc(t.name)}</name><trkseg>\n")
            for (p in t.points) {
                append("    <trkpt lat=\"${p.lat}\" lon=\"${p.lon}\">")
                p.ele?.let { append("<ele>${String.format(Locale.US, "%.1f", it)}</ele>") }
                p.time?.let { append("<time>${iso(it)}</time>") }
                append("</trkpt>\n")
            }
            append("  </trkseg></trk>\n")
        }
        append("</gpx>\n")
    }

    fun toKml(t: Track): String = buildString {
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<kml xmlns=\"http://www.opengis.net/kml/2.2\"><Document>\n")
        append("<name>${esc(t.name)}</name>\n")
        append("<Style id=\"l\"><LineStyle><color>ff2a7fff</color><width>5</width></LineStyle></Style>\n")
        for (w in t.waypoints) {
            append("<Placemark><name>${esc(w.name)}</name><description>${esc(w.desc)}</description>")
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

    /** Formato proprietario .polaris: zip con track.json e le foto dei punti. */
    fun writePolaris(t: Track, out: File) {
        ZipOutputStream(out.outputStream()).use { z ->
            z.putNextEntry(ZipEntry("track.json"))
            z.write(t.toJson().toString().toByteArray())
            z.closeEntry()
            for (w in t.waypoints) {
                val p = w.photo ?: continue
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
            "polaris" -> File(share, "$safe.polaris").apply { writePolaris(t, this) }
            else -> File(share, "$safe.gpx").apply { writeText(toGpx(t)) }
        }
    }

    // ---------------------------- IMPORT ----------------------------

    suspend fun import(uri: Uri, displayName: String?): Track? = withContext(Dispatchers.IO) {
        val bytes = ctx.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@withContext null
        val name = (displayName ?: uri.lastPathSegment ?: "Traccia importata").substringAfterLast('/').substringBeforeLast('.')
        val t = when {
            bytes.size > 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() -> readPolaris(bytes.inputStream())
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
        return track?.let { t -> t.copy(waypoints = t.waypoints.map { w -> w.copy(photo = w.photo?.let { renamed[it] ?: it }) }) }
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
                        curEle = null; curTime = null; curName = ""; curDesc = ""
                    }
                }
                XmlPullParser.TEXT -> {
                    val v = p.text?.trim().orEmpty()
                    if (v.isNotEmpty()) when (tag) {
                        "ele" -> curEle = v.toDoubleOrNull()
                        "time" -> if (inPoint != null) curTime = parseIso(v)
                        "name" -> if (inPoint != null) curName = v else if (name == null) name = v
                        "desc", "cmt" -> if (inPoint != null) curDesc = v
                    }
                }
                XmlPullParser.END_TAG -> {
                    val t = p.name.substringAfter(':')
                    when (t) {
                        "trkpt" -> pts.add(TrackPoint(curLat, curLon, curEle, curTime))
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
        )
    }

    fun parseKml(text: String, fallbackName: String): Track {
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
                if (isLine) pts.addAll(tuples) else tuples.firstOrNull()?.let { wps.add(Waypoint(it.lat, it.lon, pmName)) }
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
