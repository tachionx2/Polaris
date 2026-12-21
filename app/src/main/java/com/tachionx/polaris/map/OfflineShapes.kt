package com.tachionx.polaris.map

import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.sin
import kotlin.math.tan

/**
 * Forme delle mappe offline e stima dei tile.
 * "Lungo il percorso": solo una fascia attorno al tracciato (non il rettangolo che lo contiene):
 * es. Amsterdam → Bari a ±5 km è circa 1/30 del rettangolo.
 */
object OfflineShapes {
    private const val R = 6378137.0

    /** Cerchio come poligono (64 lati). */
    fun circle(c: LL, radiusM: Double, n: Int = 64): List<LL> = (0..n).map { i ->
        val a = 2 * PI * i / n
        val dLat = radiusM * cos(a) / 111_320.0
        val dLon = radiusM * sin(a) / (111_320.0 * cos(Math.toRadians(c.lat)))
        LL(c.lat + dLat, c.lon + dLon)
    }

    /**
     * Fascia attorno al percorso: un rettangolo per ogni tratto del percorso semplificato,
     * allargato di [bufM] ai lati e alle estremità (i tratti si sovrappongono: niente buchi nelle curve).
     */
    fun corridor(route: List<LL>, bufM: Double): List<List<LL>> {
        val pts = simplify(route, bufM / 3)
        if (pts.size < 2) return pts.firstOrNull()?.let { listOf(circle(it, bufM, 24)) } ?: emptyList()
        // tratti lunghi spezzati in pezzi ≤ 25 km per seguire bene la curvatura terrestre
        val segs = ArrayList<Pair<LL, LL>>()
        for (i in 1 until pts.size) {
            val a = pts[i - 1]; val b = pts[i]
            val d = Geo.dist(a, b)
            val k = max(1, (d / 25_000).toInt() + 1)
            for (j in 0 until k) segs.add(Geo.interpolate(a, b, j.toDouble() / k) to Geo.interpolate(a, b, (j + 1.0) / k))
        }
        return segs.map { (a, b) -> rect(a, b, bufM) }
    }

    private fun rect(a: LL, b: LL, buf: Double): List<LL> {
        val k = 111_320.0 * cos(Math.toRadians((a.lat + b.lat) / 2))
        val ax = a.lon * k; val ay = a.lat * 111_320.0
        val bx = b.lon * k; val by = b.lat * 111_320.0
        var dx = bx - ax; var dy = by - ay
        val len = Math.hypot(dx, dy).takeIf { it > 1 } ?: 1.0
        dx /= len; dy /= len
        val nx = -dy * buf; val ny = dx * buf
        val ex = dx * buf; val ey = dy * buf
        fun ll(x: Double, y: Double) = LL(y / 111_320.0, x / k)
        val p1 = ll(ax - ex + nx, ay - ey + ny)
        val p2 = ll(bx + ex + nx, by + ey + ny)
        val p3 = ll(bx + ex - nx, by + ey - ny)
        val p4 = ll(ax - ex - nx, ay - ey - ny)
        return listOf(p1, p2, p3, p4, p1)
    }

    /** Douglas-Peucker in metri. */
    fun simplify(pts: List<LL>, tol: Double): List<LL> {
        if (pts.size < 3) return pts
        val keep = BooleanArray(pts.size); keep[0] = true; keep[pts.lastIndex] = true
        val stack = ArrayDeque<Pair<Int, Int>>(); stack.add(0 to pts.lastIndex)
        while (stack.isNotEmpty()) {
            val (s, e) = stack.removeLast()
            var md = 0.0; var mi = -1
            for (i in s + 1 until e) { val d = Geo.pointSegment(pts[i], pts[s], pts[e]).first; if (d > md) { md = d; mi = i } }
            if (mi >= 0 && md > tol) { keep[mi] = true; stack.add(s to mi); stack.add(mi to e) }
        }
        return pts.filterIndexed { i, _ -> keep[i] }
    }

    // ---------------- stima dei tile ----------------

    private fun tx(lon: Double, z: Int) = ((lon + 180) / 360 * (1 shl z)).toInt()
    private fun ty(lat: Double, z: Int): Int {
        val r = Math.toRadians(lat.coerceIn(-85.0, 85.0))
        return ((1 - ln(tan(r) + 1 / cos(r)) / PI) / 2 * (1 shl z)).toInt()
    }
    private fun tileLat(y: Double, z: Int): Double = Math.toDegrees(atan(Math.sinh(PI * (1 - 2 * y / (1 shl z)))))

    /** Tile (con chiave unica) che toccano i poligoni, per zoom: stima veloce per celle. */
    fun countTiles(polys: List<List<LL>>, minZ: Int, maxZ: Int): Long {
        var total = 0L
        for (z in minZ..maxZ) {
            val set = HashSet<Long>()
            for (poly in polys) {
                val minLat = poly.minOf { it.lat }; val maxLat = poly.maxOf { it.lat }
                val minLon = poly.minOf { it.lon }; val maxLon = poly.maxOf { it.lon }
                val x0 = tx(minLon, z); val x1 = tx(maxLon, z)
                val y0 = ty(maxLat, z); val y1 = ty(minLat, z)
                if ((x1 - x0 + 1).toLong() * (y1 - y0 + 1) > 400_000) return Long.MAX_VALUE / 4
                for (x in x0..x1) for (y in y0..y1) {
                    // centro del tile dentro il poligono o tile che contiene un vertice
                    val cLon = (x + 0.5) / (1 shl z) * 360 - 180
                    val cLat = tileLat(y + 0.5, z)
                    if (inside(LL(cLat, cLon), poly) || (x1 - x0 <= 1 && y1 - y0 <= 1)) set.add(x.toLong() shl 32 or y.toLong())
                }
                // i bordi: tile dei vertici
                poly.forEach { set.add(tx(it.lon, z).toLong() shl 32 or ty(it.lat, z).toLong()) }
            }
            total += set.size
        }
        return total
    }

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

    /** MB stimati (tile vettoriali compressi: ~25 kB in media, meno in campagna, di più in città). */
    fun estimateMb(tiles: Long): Int = (tiles * 25 / 1024).toInt().coerceAtLeast(1)
}
