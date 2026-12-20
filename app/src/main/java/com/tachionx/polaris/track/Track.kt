package com.tachionx.polaris.track

import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import org.json.JSONArray
import org.json.JSONObject

enum class TrackKind(val label: String, val emoji: String) {
    RECORDED("Registrato", "⏺️"), PLANNED("Pianificato", "✏️"), IMPORTED("Importato", "📥"), ITINERARY("Itinerario", "🗺️")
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
) {
    val ll get() = LL(lat, lon)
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
) {
    val lls: List<LL> get() = points.map { it.ll }

    fun stats(): TrackStats {
        var dist = 0.0
        var moving = 0.0
        var maxV = 0.0
        var minV = Double.MAX_VALUE
        var asc = 0.0
        var desc = 0.0
        val eles = points.mapNotNull { it.ele }
        // Quota filtrata per non sommare il rumore del GPS
        var lastEle: Double? = null
        for (e in eles) {
            if (lastEle == null) { lastEle = e; continue }
            val d = e - lastEle
            if (d > 3) { asc += d; lastEle = e } else if (d < -3) { desc -= d; lastEle = e }
        }
        for (i in 1 until points.size) {
            val a = points[i - 1]
            val b = points[i]
            val d = Geo.dist(a.ll, b.ll)
            dist += d
            val dt = if (a.time != null && b.time != null) (b.time - a.time) / 1000.0 else 0.0
            val v = b.speed?.toDouble()?.times(3.6) ?: if (dt > 0) d / dt * 3.6 else 0.0
            if (v > 2.0 && dt > 0) moving += dt
            if (v > maxV && v < 400) maxV = v
            if (v > 2.0 && v < minV) minV = v
        }
        val t0 = points.firstOrNull()?.time
        val t1 = points.lastOrNull()?.time
        val dur = if (t0 != null && t1 != null) (t1 - t0) / 1000.0 else 0.0
        return TrackStats(
            distanceM = dist,
            durationS = dur,
            movingS = moving,
            maxKmh = maxV,
            minKmh = if (minV == Double.MAX_VALUE) 0.0 else minV,
            avgKmh = if (dur > 0) dist / dur * 3.6 else 0.0,
            avgMovingKmh = if (moving > 0) dist / moving * 3.6 else 0.0,
            eleMax = eles.maxOrNull(),
            eleMin = eles.minOrNull(),
            eleAvg = if (eles.isEmpty()) null else eles.average(),
            ascent = asc,
            descent = desc,
        )
    }

    fun toJson(): JSONObject {
        val pts = JSONArray()
        for (p in points) {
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
            )
        }
        return JSONObject()
            .put("format", "polaris-track")
            .put("version", 1)
            .put("id", id).put("name", name).put("kind", kind.name).put("vehicle", vehicle)
            .put("created", created).put("notes", notes)
            .put("fuelLiters", fuelLiters ?: JSONObject.NULL)
            .put("points", pts).put("waypoints", wps)
    }

    companion object {
        fun fromJson(o: JSONObject): Track {
            val pts = ArrayList<TrackPoint>()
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
            )
        }
    }
}
