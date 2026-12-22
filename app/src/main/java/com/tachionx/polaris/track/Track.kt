package com.tachionx.polaris.track

import com.tachionx.polaris.util.LL
import org.json.JSONArray
import org.json.JSONObject

enum class TrackKind(private val it: String, private val en: String, val emoji: String) {
    RECORDED("Registrato", "Recorded", "⏺️"), PLANNED("Pianificato", "Planned", "✏️"), IMPORTED("Importato", "Imported", "📥"), ITINERARY("Itinerario", "Itinerary", "🗺️");
    val label get() = com.tachionx.polaris.data.tr(it, en)
}

data class TrackPoint(
    val lat: Double,
    val lon: Double,
    val ele: Double? = null,
    val time: Long? = null,
    val speed: Float? = null,
) {
    val ll get() = LL(lat, lon)
}

data class Waypoint(
    val lat: Double,
    val lon: Double,
    val name: String,
    val desc: String = "",
    val photo: String? = null,
    val emoji: String = "📍",
    /** Seconda foto (al massimo due per punto, ridotte per non occupare spazio). */
    val photo2: String? = null,
    /** Istante in cui è stato segnato durante il viaggio (null = messo a tavolino). */
    val time: Long? = null,
) {
    val ll get() = LL(lat, lon)
    val photos: List<String> get() = listOfNotNull(photo, photo2)
}

data class TrackStats(
    val distanceM: Double,
    val durationS: Double,
    val movingS: Double,
    val maxKmh: Double,
    val minKmh: Double,
    val avgKmh: Double,
    val avgMovingKmh: Double,
    val eleMax: Double?,
    val eleMin: Double?,
    val eleAvg: Double?,
    val ascent: Double,
    val descent: Double,
    /** Da quando si è premuto Registra a Stop (pause incluse). */
    val elapsedS: Double = durationS,
    val pausedS: Double = 0.0,
    val maxIndex: Int = -1,
    val descents: Int = 0,
    val hasTime: Boolean = false,
)

data class Track(
    val id: String,
    val name: String,
    val kind: TrackKind,
    val vehicle: String,
    val created: Long,
    val points: List<TrackPoint>,
    val waypoints: List<Waypoint> = emptyList(),
    val notes: String = "",
    val fuelLiters: Double? = null,
    /** Attività sportiva (Activity.name) per le registrazioni. */
    val activity: String? = null,
    /** Chi è stato registrato: null = io; altrimenti il nome dell'amico seguito in tempo reale. */
    val subject: String? = null,
    /** Istanti (ms) dei passaggi al traguardo / giri. */
    val laps: List<Long> = emptyList(),
    /** Indici dei punti da cui riparte la traccia dopo una pausa. */
    val segStarts: List<Int> = emptyList(),
    val startedAt: Long? = null,
    val endedAt: Long? = null,
    val pausedMs: Long = 0,
    /** Passi reali dal contapassi del telefono durante la registrazione (se il fitness era attivo). */
    val steps: Long? = null,
) {
    val lls: List<LL> get() = points.map { it.ll }
    val act: Activity? get() = Activity.of(activity)
    val sport: Sport? get() = Sports.of(activity)
    val icon: String get() = sport?.emoji ?: kind.emoji

    fun stats(): TrackStats = Analysis.statsOf(this)

    /** [compact] = formato interno v2 (delta interi, ~4 volte più piccolo); false = formato v1 leggibile da tutte le versioni. */
    fun toJson(compact: Boolean = false): JSONObject {
        val pts = JSONArray()
        if (!compact) for (p in points) {
            val a = JSONArray().put(p.lat).put(p.lon)
            a.put(p.ele ?: JSONObject.NULL)
            a.put(p.time ?: JSONObject.NULL)
            a.put(p.speed?.toDouble() ?: JSONObject.NULL)
            pts.put(a)
        }
        val wps = JSONArray()
        for (w in waypoints) {
            wps.put(
                JSONObject().put("lat", w.lat).put("lon", w.lon).put("name", w.name)
                    .put("desc", w.desc).put("photo", w.photo ?: JSONObject.NULL).put("emoji", w.emoji)
                    .apply { w.photo2?.let { put("photo2", it) }; w.time?.let { put("t", it) } }
            )
        }
        val o = JSONObject()
            .put("format", "polaris-track")
            .put("version", if (compact) 2 else 1)
            .put("id", id).put("name", name).put("kind", kind.name).put("vehicle", vehicle)
            .put("created", created).put("notes", notes)
            .put("fuelLiters", fuelLiters ?: JSONObject.NULL)
            .put("waypoints", wps)
        if (compact) o.put("pz", encode(points)) else o.put("points", pts)
        activity?.let { o.put("activity", it) }
        subject?.let { o.put("subject", it) }
        if (laps.isNotEmpty()) o.put("laps", JSONArray(laps))
        if (segStarts.isNotEmpty()) o.put("seg", JSONArray(segStarts))
        startedAt?.let { o.put("startedAt", it) }
        endedAt?.let { o.put("endedAt", it) }
        if (pausedMs > 0) o.put("pausedMs", pausedMs)
        steps?.let { o.put("steps", it) }
        return o
    }

    companion object {
        /** Punti compressi: lat/lon in milionesimi e tempo in ms come differenze, quota in dm, velocità in cm/s. */
        private fun encode(points: List<TrackPoint>): JSONObject {
            val la = JSONArray(); val lo = JSONArray(); val ti = JSONArray(); val el = JSONArray(); val sp = JSONArray()
            var pla = 0L; var plo = 0L; var pti = 0L
            val allTime = points.all { it.time != null }
            for (p in points) {
                val a = Math.round(p.lat * 1e6); val b = Math.round(p.lon * 1e6)
                la.put(a - pla); lo.put(b - plo); pla = a; plo = b
                if (allTime) { val t = p.time!!; ti.put(t - pti); pti = t }
                el.put(p.ele?.let { Math.round(it * 10) } ?: JSONObject.NULL)
                sp.put(p.speed?.let { Math.round(it * 100.0) } ?: JSONObject.NULL)
            }
            val o = JSONObject().put("la", la).put("lo", lo)
            if (allTime) o.put("ti", ti)
            if (points.any { it.ele != null }) o.put("el", el)
            if (points.any { it.speed != null }) o.put("sp", sp)
            return o
        }

        private fun decode(z: JSONObject): List<TrackPoint> {
            val la = z.getJSONArray("la"); val lo = z.getJSONArray("lo")
            val ti = z.optJSONArray("ti"); val el = z.optJSONArray("el"); val sp = z.optJSONArray("sp")
            val out = ArrayList<TrackPoint>(la.length())
            var a = 0L; var b = 0L; var t = 0L
            for (i in 0 until la.length()) {
                a += la.getLong(i); b += lo.getLong(i)
                val time = ti?.let { t += it.getLong(i); t }
                val ele = el?.let { if (it.isNull(i)) null else it.getLong(i) / 10.0 }
                val spd = sp?.let { if (it.isNull(i)) null else (it.getLong(i) / 100.0).toFloat() }
                out.add(TrackPoint(a / 1e6, b / 1e6, ele, time, spd))
            }
            return out
        }

        private fun longs(a: JSONArray?): List<Long> = if (a == null) emptyList() else (0 until a.length()).map { a.getLong(it) }

        fun fromJson(o: JSONObject): Track {
            val pts = ArrayList<TrackPoint>()
            o.optJSONObject("pz")?.let { pts.addAll(decode(it)) }
            val a = o.optJSONArray("points") ?: JSONArray()
            for (i in 0 until a.length()) {
                val p = a.getJSONArray(i)
                pts.add(
                    TrackPoint(
                        p.getDouble(0), p.getDouble(1),
                        if (p.isNull(2)) null else p.optDouble(2),
                        if (p.length() > 3 && !p.isNull(3)) p.optLong(3) else null,
                        if (p.length() > 4 && !p.isNull(4)) p.optDouble(4).toFloat() else null,
                    )
                )
            }
            val wps = ArrayList<Waypoint>()
            val w = o.optJSONArray("waypoints") ?: JSONArray()
            for (i in 0 until w.length()) {
                val x = w.getJSONObject(i)
                wps.add(
                    Waypoint(
                        x.getDouble("lat"), x.getDouble("lon"), x.optString("name"), x.optString("desc"),
                        if (x.isNull("photo")) null else x.optString("photo").ifBlank { null },
                        x.optString("emoji", "📍"),
                        if (x.isNull("photo2")) null else x.optString("photo2").ifBlank { null },
                        if (x.has("t")) x.optLong("t") else null,
                    )
                )
            }
            return Track(
                id = o.optString("id", System.currentTimeMillis().toString()),
                name = o.optString("name", "Traccia"),
                kind = runCatching { TrackKind.valueOf(o.optString("kind")) }.getOrDefault(TrackKind.IMPORTED),
                vehicle = o.optString("vehicle", "CAR"),
                created = o.optLong("created", System.currentTimeMillis()),
                points = pts,
                waypoints = wps,
                notes = o.optString("notes"),
                fuelLiters = if (o.isNull("fuelLiters")) null else o.optDouble("fuelLiters"),
                activity = o.optString("activity").ifBlank { null },
                subject = o.optString("subject").ifBlank { null },
                laps = longs(o.optJSONArray("laps")),
                segStarts = longs(o.optJSONArray("seg")).map { it.toInt() },
                startedAt = if (o.has("startedAt")) o.optLong("startedAt") else null,
                endedAt = if (o.has("endedAt")) o.optLong("endedAt") else null,
                pausedMs = o.optLong("pausedMs", 0),
                steps = if (o.has("steps")) o.optLong("steps") else null,
            )
        }
    }
}
