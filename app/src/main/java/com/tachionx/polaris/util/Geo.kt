package com.tachionx.polaris.util

import java.util.Calendar
import java.util.Locale
import java.util.TimeZone
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan

/** Punto geografico leggero, usato ovunque nell'app. */
data class LL(val lat: Double, val lon: Double) {
    override fun toString(): String = String.format(Locale.US, "%.6f,%.6f", lat, lon)
}

object Geo {
    private const val R = 6371008.8

    private fun rad(d: Double) = d * PI / 180.0
    private fun deg(r: Double) = r * 180.0 / PI

    fun dist(a: LL, b: LL): Double {
        val dLat = rad(b.lat - a.lat)
        val dLon = rad(b.lon - a.lon)
        val h = sin(dLat / 2).let { it * it } +
            cos(rad(a.lat)) * cos(rad(b.lat)) * sin(dLon / 2).let { it * it }
        return 2 * R * asin(sqrt(h.coerceIn(0.0, 1.0)))
    }

    fun bearing(a: LL, b: LL): Double {
        val y = sin(rad(b.lon - a.lon)) * cos(rad(b.lat))
        val x = cos(rad(a.lat)) * sin(rad(b.lat)) -
            sin(rad(a.lat)) * cos(rad(b.lat)) * cos(rad(b.lon - a.lon))
        return (deg(atan2(y, x)) + 360.0) % 360.0
    }

    fun destination(a: LL, bearingDeg: Double, meters: Double): LL {
        val d = meters / R
        val b = rad(bearingDeg)
        val lat1 = rad(a.lat)
        val lon1 = rad(a.lon)
        val lat2 = asin(sin(lat1) * cos(d) + cos(lat1) * sin(d) * cos(b))
        val lon2 = lon1 + atan2(sin(b) * sin(d) * cos(lat1), cos(d) - sin(lat1) * sin(lat2))
        return LL(deg(lat2), ((deg(lon2) + 540) % 360) - 180)
    }

    /** Distanza del punto p dal segmento a-b e frazione [0..1] della proiezione. */
    fun pointSegment(p: LL, a: LL, b: LL): Pair<Double, Double> {
        val kx = cos(rad(p.lat)) * 111320.0
        val ky = 110540.0
        val ax = (a.lon - p.lon) * kx
        val ay = (a.lat - p.lat) * ky
        val bx = (b.lon - p.lon) * kx
        val by = (b.lat - p.lat) * ky
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        var t = if (len2 == 0.0) 0.0 else -(ax * dx + ay * dy) / len2
        t = t.coerceIn(0.0, 1.0)
        val cx = ax + t * dx
        val cy = ay + t * dy
        return Pair(sqrt(cx * cx + cy * cy), t)
    }

    fun interpolate(a: LL, b: LL, t: Double) =
        LL(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)

    fun angleDiff(a: Double, b: Double): Double {
        var d = (b - a) % 360.0
        if (d > 180) d -= 360
        if (d < -180) d += 360
        return d
    }

    fun pathLength(pts: List<LL>): Double {
        var s = 0.0
        for (i in 1 until pts.size) s += dist(pts[i - 1], pts[i])
        return s
    }

    // ------------------------- MISURE (ellissoide, non la sfera) -------------------------
    // La distanza "da navigatore" usa la sfera (errore fino allo 0,3%): per misurare terreni si usa l'ellissoide GRS80/WGS84.
    private const val EA = 6378137.0
    private const val EE2 = 0.00669438002290

    /** Metri per radiante lungo il meridiano e lungo il parallelo alla latitudine data. */
    private fun radii(latDeg: Double): Pair<Double, Double> {
        val s = sin(rad(latDeg)); val w = sqrt(1 - EE2 * s * s)
        return (EA * (1 - EE2) / (w * w * w)) to (EA / w * cos(rad(latDeg)))
    }

    /** Coordinate piane locali in metri (est, nord) rispetto a un'origine vicina. */
    fun toLocal(p: LL, o: LL): Pair<Double, Double> {
        val (m, n) = radii((p.lat + o.lat) / 2)
        return rad(p.lon - o.lon) * n to rad(p.lat - o.lat) * m
    }

    /** Distanza precisa per le misure (oltre 100 km torna a quella normale). */
    fun distE(a: LL, b: LL): Double {
        if (abs(a.lat - b.lat) > 1.0 || abs(a.lon - b.lon) > 1.0) return dist(a, b)
        val (e, n) = toLocal(b, a)
        return sqrt(e * e + n * n)
    }

    fun pathLengthE(pts: List<LL>): Double {
        var s = 0.0
        for (i in 1 until pts.size) s += distE(pts[i - 1], pts[i])
        return s
    }

    /** Area in m² del poligono (chiuso idealmente dall'ultimo punto al primo). */
    fun area(pts: List<LL>): Double {
        if (pts.size < 3) return 0.0
        val o = LL(pts.sumOf { it.lat } / pts.size, pts.sumOf { it.lon } / pts.size)
        val (m, n) = radii(o.lat)
        var s = 0.0
        for (i in pts.indices) {
            val a = pts[i]; val b = pts[(i + 1) % pts.size]
            val ax = rad(a.lon - o.lon) * n; val ay = rad(a.lat - o.lat) * m
            val bx = rad(b.lon - o.lon) * n; val by = rad(b.lat - o.lat) * m
            s += ax * by - bx * ay
        }
        return abs(s) / 2
    }

    /** Il tracciato torna (quasi) al punto di partenza? Scarto ammesso: 4% della lunghezza, almeno 10 m. */
    fun isClosed(pts: List<LL>, length: Double = pathLengthE(pts)): Boolean =
        pts.size >= 3 && length > 0 && distE(pts.first(), pts.last()) <= max(10.0, length * 0.04)

    fun inside(p: LL, poly: List<LL>): Boolean {
        var c = false
        var j = poly.lastIndex
        for (i in poly.indices) {
            val a = poly[i]; val b = poly[j]
            if ((a.lat > p.lat) != (b.lat > p.lat) && p.lon < (b.lon - a.lon) * (p.lat - a.lat) / (b.lat - a.lat) + a.lon) c = !c
            j = i
        }
        return c
    }

    private fun num(v: Double, dec: Int): String = String.format(Locale.ITALY, "%,.${dec}f", v)

    /** Lunghezze per le misure: senza gli arrotondamenti a 10 m del navigatore. */
    fun formatLen(m: Double, cm: Boolean = false): String = when {
        m < 0 -> "—"
        m < 20 && cm -> num(m, 2) + " m"
        m < 100 -> num(m, 1) + " m"
        m < 1000 -> num(m, 0) + " m"
        m < 10000 -> num(m / 1000, 2) + " km"
        else -> num(m / 1000, 1) + " km"
    }

    fun formatArea(m2: Double): String = when {
        m2 < 100 -> num(m2, 1) + " m²"
        m2 < 1000 -> num(m2, 0) + " m²"
        m2 < 1_000_000 -> num(m2, 0) + " m² (" + num(m2 / 10000, if (m2 < 100_000) 3 else 2) + " ha)"
        else -> num(m2 / 1_000_000, 2) + " km² (" + num(m2 / 10000, 0) + " ha)"
    }

    fun formatDist(m: Double): String = when {
        m < 0 -> "—"
        m < 50 -> "${(m / 5).roundToInt() * 5} m"
        m < 1000 -> "${(m / 10).roundToInt() * 10} m"
        m < 10000 -> String.format(Locale.ITALY, "%.1f km", m / 1000)
        else -> "${(m / 1000).roundToInt()} km"
    }

    fun spokenDist(m: Double): String = when {
        m < 1000 -> "${((m / 50).roundToInt() * 50).coerceAtLeast(50)} metri"
        m < 10000 -> String.format(Locale.ITALY, "%.1f chilometri", m / 1000).replace(",0 ", " ")
        else -> "${(m / 1000).roundToInt()} chilometri"
    }

    fun formatDuration(sec: Double): String {
        val s = sec.roundToInt().coerceAtLeast(0)
        val h = s / 3600
        val m = (s % 3600) / 60
        return when {
            h > 0 -> "${h} h ${m.toString().padStart(2, '0')} min"
            m > 0 -> "$m min"
            else -> "< 1 min"
        }
    }

    fun formatClock(millis: Long): String {
        val c = Calendar.getInstance().apply { timeInMillis = millis }
        return String.format(Locale.ITALY, "%02d:%02d", c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE))
    }

    private val CARDINALS = arrayOf(
        "N", "NNE", "NE", "ENE", "E", "ESE", "SE", "SSE",
        "S", "SSO", "SO", "OSO", "O", "ONO", "NO", "NNO"
    )
    private val CARDINAL_NAMES = arrayOf(
        "Nord", "Nord-Nord-Est", "Nord-Est", "Est-Nord-Est", "Est", "Est-Sud-Est", "Sud-Est", "Sud-Sud-Est",
        "Sud", "Sud-Sud-Ovest", "Sud-Ovest", "Ovest-Sud-Ovest", "Ovest", "Ovest-Nord-Ovest", "Nord-Ovest", "Nord-Nord-Ovest"
    )

    fun cardinal(deg: Double): String = CARDINALS[(((deg % 360 + 360) % 360) / 22.5 + 0.5).toInt() % 16]
    fun cardinalName(deg: Double): String = CARDINAL_NAMES[(((deg % 360 + 360) % 360) / 22.5 + 0.5).toInt() % 16]

    fun dms(ll: LL): String {
        fun one(v: Double, pos: String, neg: String): String {
            val a = abs(v)
            val d = floor(a).toInt()
            val mFull = (a - d) * 60
            val m = floor(mFull).toInt()
            val s = (mFull - m) * 60
            return String.format(Locale.US, "%d°%02d'%04.1f\"%s", d, m, s, if (v >= 0) pos else neg)
        }
        return one(ll.lat, "N", "S") + "  " + one(ll.lon, "E", "O")
    }

    /** Coordinate UTM WGS84 (zona + banda, est, nord). */
    fun utm(ll: LL): String {
        val lat = ll.lat
        val lon = ll.lon
        var zone = floor((lon + 180) / 6).toInt() + 1
        if (lat >= 56 && lat < 64 && lon >= 3 && lon < 12) zone = 32
        if (lat >= 72 && lat < 84) {
            zone = when {
                lon >= 0 && lon < 9 -> 31
                lon >= 9 && lon < 21 -> 33
                lon >= 21 && lon < 33 -> 35
                lon >= 33 && lon < 42 -> 37
                else -> zone
            }
        }
        val bands = "CDEFGHJKLMNPQRSTUVWXX"
        val band = if (lat < -80 || lat > 84) 'Z' else bands[((lat + 80) / 8).toInt().coerceIn(0, 20)]
        val a = 6378137.0
        val f = 1 / 298.257223563
        val e2 = f * (2 - f)
        val ep2 = e2 / (1 - e2)
        val k0 = 0.9996
        val lon0 = rad(((zone - 1) * 6 - 180 + 3).toDouble())
        val phi = rad(lat)
        val n = a / sqrt(1 - e2 * sin(phi) * sin(phi))
        val t = tan(phi) * tan(phi)
        val c = ep2 * cos(phi) * cos(phi)
        val aa = cos(phi) * (rad(lon) - lon0)
        val m = a * ((1 - e2 / 4 - 3 * e2 * e2 / 64 - 5 * e2 * e2 * e2 / 256) * phi -
            (3 * e2 / 8 + 3 * e2 * e2 / 32 + 45 * e2 * e2 * e2 / 1024) * sin(2 * phi) +
            (15 * e2 * e2 / 256 + 45 * e2 * e2 * e2 / 1024) * sin(4 * phi) -
            (35 * e2 * e2 * e2 / 3072) * sin(6 * phi))
        val easting = k0 * n * (aa + (1 - t + c) * aa * aa * aa / 6 +
            (5 - 18 * t + t * t + 72 * c - 58 * ep2) * aa * aa * aa * aa * aa / 120) + 500000.0
        var northing = k0 * (m + n * tan(phi) * (aa * aa / 2 +
            (5 - t + 9 * c + 4 * c * c) * aa * aa * aa * aa / 24 +
            (61 - 58 * t + t * t + 600 * c - 330 * ep2) * aa * aa * aa * aa * aa * aa / 720))
        if (lat < 0) northing += 10000000.0
        return String.format(Locale.US, "%d%c  %07.0f E  %07.0f N", zone, band, easting, northing)
    }

    /** Decodifica polyline con precisione 1e6 (Valhalla). */
    fun decodePolyline6(encoded: String): List<LL> {
        val out = ArrayList<LL>(encoded.length / 4)
        var index = 0
        var lat = 0L
        var lon = 0L
        while (index < encoded.length) {
            var result = 0L
            var shift = 0
            var b: Int
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20 && index < encoded.length)
            lat += if (result and 1L != 0L) (result shr 1).inv() else (result shr 1)
            result = 0
            shift = 0
            do {
                b = encoded[index++].code - 63
                result = result or ((b and 0x1f).toLong() shl shift)
                shift += 5
            } while (b >= 0x20 && index < encoded.length)
            lon += if (result and 1L != 0L) (result shr 1).inv() else (result shr 1)
            out.add(LL(lat / 1e6, lon / 1e6))
        }
        return out
    }

    /** Riduce i punti di una traccia (Douglas-Peucker) per salvare spazio. */
    fun simplify(pts: List<LL>, tolerance: Double): List<LL> {
        if (pts.size < 3) return pts
        val keep = BooleanArray(pts.size)
        keep[0] = true
        keep[pts.size - 1] = true
        val stack = ArrayDeque<Pair<Int, Int>>()
        stack.addLast(0 to pts.size - 1)
        while (stack.isNotEmpty()) {
            val (s, e) = stack.removeLast()
            var maxD = 0.0
            var idx = -1
            for (i in s + 1 until e) {
                val d = pointSegment(pts[i], pts[s], pts[e]).first
                if (d > maxD) { maxD = d; idx = i }
            }
            if (idx >= 0 && maxD > tolerance) {
                keep[idx] = true
                stack.addLast(s to idx)
                stack.addLast(idx to e)
            }
        }
        return pts.filterIndexed { i, _ -> keep[i] }
    }
}

/** Alba e tramonto (algoritmo NOAA semplificato), in millisecondi locali. */
object Sun {
    data class Times(val sunrise: Long?, val sunset: Long?)

    fun times(ll: LL, nowMillis: Long = System.currentTimeMillis()): Times {
        val cal = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = nowMillis }
        val dayOfYear = cal.get(Calendar.DAY_OF_YEAR)
        fun calc(rising: Boolean): Long? {
            val zenith = 90.833
            val lngHour = ll.lon / 15.0
            val t = dayOfYear + ((if (rising) 6.0 else 18.0) - lngHour) / 24.0
            val m = 0.9856 * t - 3.289
            var l = m + 1.916 * sin(m * PI / 180) + 0.020 * sin(2 * m * PI / 180) + 282.634
            l = (l % 360 + 360) % 360
            var ra = atan2(0.91764 * sin(l * PI / 180), cos(l * PI / 180)) * 180 / PI
            ra = (ra % 360 + 360) % 360
            val lQuad = floor(l / 90) * 90
            val raQuad = floor(ra / 90) * 90
            ra = (ra + (lQuad - raQuad)) / 15.0
            val sinDec = 0.39782 * sin(l * PI / 180)
            val cosDec = cos(asin(sinDec))
            val cosH = (cos(zenith * PI / 180) - sinDec * sin(ll.lat * PI / 180)) /
                (cosDec * cos(ll.lat * PI / 180))
            if (cosH > 1 || cosH < -1) return null
            var h = if (rising) 360 - acos(cosH) * 180 / PI else acos(cosH) * 180 / PI
            h /= 15.0
            val localT = h + ra - 0.06571 * t - 6.622
            val ut = ((localT - lngHour) % 24 + 24) % 24
            val c = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
                timeInMillis = nowMillis
                set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0)
                set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
            }
            return c.timeInMillis + (ut * 3600_000).toLong()
        }
        return Times(calc(true), calc(false))
    }

    fun isNight(ll: LL?, nowMillis: Long = System.currentTimeMillis()): Boolean {
        if (ll == null) {
            val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
            return h < 7 || h >= 19
        }
        val t = times(ll, nowMillis)
        val rise = t.sunrise ?: return false
        val set = t.sunset ?: return false
        return nowMillis < rise || nowMillis > set
    }
}
