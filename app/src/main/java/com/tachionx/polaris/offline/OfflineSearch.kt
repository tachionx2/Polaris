package com.tachionx.polaris.offline

import android.util.JsonReader
import com.tachionx.polaris.net.Place
import com.tachionx.polaris.net.WhereAmI
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import java.io.File
import java.text.Normalizer
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Raccoglie luoghi, punti d'interesse, civici e strade per la ricerca senza rete. */
internal class IndexBuilder {
    private val sb = StringBuilder()
    private val seen = HashSet<String>()
    var size = 0; private set

    private fun clean(s: String) = s.replace('\t', ' ').replace('\n', ' ').trim()

    private fun add(name: String, detail: String, kind: String, ll: LL) {
        if (name.isBlank()) return
        val key = name + "|" + kind + "|" + (ll.lat * 2000).toInt() + "|" + (ll.lon * 2000).toInt()
        if (!seen.add(key)) return
        sb.append(clean(name)).append('\t').append(clean(detail)).append('\t').append(kind).append('\t')
            .append(String.format(java.util.Locale.US, "%.6f\t%.6f", ll.lat, ll.lon)).append('\n')
        size++
    }

    fun read(r: JsonReader) {
        OfflineData.elements(r) { e ->
            val t = e.tags ?: return@elements
            if (e.lat.isNaN()) return@elements
            val ll = LL(e.lat, e.lon)
            val city = t["addr:city"] ?: ""
            val place = t["place"]
            when {
                place != null -> add(t["name"] ?: return@elements, place, "place:$place", ll)
                t["name"] != null -> {
                    val kind = listOf("amenity", "tourism", "shop", "leisure", "historic", "natural").firstNotNullOfOrNull { k -> t[k]?.let { "$k:$it" } } ?: "poi"
                    val street = listOfNotNull(t["addr:street"], t["addr:housenumber"]).joinToString(" ")
                    add(t["name"]!!, listOf(street, city).filter { it.isNotBlank() }.joinToString(", "), kind, ll)
                }
                t["addr:housenumber"] != null && t["addr:street"] != null ->
                    add(t["addr:street"] + " " + t["addr:housenumber"], listOfNotNull(t["addr:postcode"], city.ifBlank { null }).joinToString(" "), "addr", ll)
            }
        }
    }

    fun addStreet(name: String, ll: LL) = add(name, "", "street", ll)

    fun write(f: File) { GZIPOutputStream(f.outputStream()).use { it.write(sb.toString().toByteArray()) } }
}

/** Ricerca e "dove sono" senza rete sulle mappe offline scaricate. */
object OfflineSearch {
    private class Idx(val name: Array<String>, val norm: Array<String>, val detail: Array<String>, val kind: Array<String>, val lat: DoubleArray, val lon: DoubleArray)
    private val cache = HashMap<String, Idx>()

    @Synchronized fun forget(pack: String) { cache.remove(pack) }

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^a-z0-9 ]"), " ").replace(Regex(" +"), " ").trim()

    @Synchronized private fun idx(p: OfflineData.Pack): Idx? = cache[p.id] ?: runCatching {
        val f = File(p.dir, "index.tsv.gz")
        val lines = GZIPInputStream(f.inputStream()).bufferedReader().readLines()
        val n = lines.size
        val name = Array(n) { "" }; val detail = Array(n) { "" }; val kind = Array(n) { "" }; val la = DoubleArray(n); val lo = DoubleArray(n)
        lines.forEachIndexed { i, l ->
            val c = l.split('\t')
            if (c.size >= 5) { name[i] = c[0]; detail[i] = c[1]; kind[i] = c[2]; la[i] = c[3].toDoubleOrNull() ?: 0.0; lo[i] = c[4].toDoubleOrNull() ?: 0.0 }
        }
        Idx(name, Array(n) { norm(name[it]) }, detail, kind, la, lo).also { cache[p.id] = it }
    }.getOrNull()

    private fun label(kind: String): String = when {
        kind == "street" -> "Via"
        kind == "addr" -> ""
        kind.startsWith("place:") -> ""
        else -> kind.substringAfter(':').replace('_', ' ')
    }

    /** Cerca per parole (tutte devono comparire, anche come inizio di parola), i più vicini e i luoghi principali prima. */
    fun search(query: String, near: LL?, limit: Int = 20): List<Place> {
        val q = norm(query)
        if (q.length < 2) return emptyList()
        val toks = q.split(' ')
        val found = ArrayList<Pair<Double, Place>>()
        for (p in OfflineData.readyPacks()) {
            val x = idx(p) ?: continue
            for (i in x.norm.indices) {
                val nm = x.norm[i]
                if (!toks.all { t -> nm.startsWith(t) || nm.contains(" $t") || (t.length >= 3 && nm.contains(t)) }) continue
                val ll = LL(x.lat[i], x.lon[i])
                var score = if (nm == q) 0.0 else if (nm.startsWith(q)) 1.0 else 2.0
                score += when { x.kind[i].startsWith("place:city") -> -1.5; x.kind[i].startsWith("place:town") -> -1.0; x.kind[i].startsWith("place:") -> -0.5; else -> 0.0 }
                near?.let { score += Geo.dist(it, ll) / 50_000.0 }
                val detail = listOf(label(x.kind[i]), x.detail[i]).filter { it.isNotBlank() }.joinToString(" · ")
                found.add(score to Place(x.name[i], detail, ll, x.kind[i].substringAfter(':')))
                if (found.size > 4000) break
            }
        }
        // stessa via spezzata in più tratti (o in più mappe): una sola voce entro 1,5 km
        val out = ArrayList<Place>()
        for (pl in found.sortedBy { it.first }.map { it.second }) {
            if (out.any { o -> o.name == pl.name && o.kind == pl.kind && Geo.dist(o.ll, pl.ll) < (if (pl.kind == "street") 1500.0 else 120.0) }) continue
            out.add(pl)
            if (out.size >= limit) break
        }
        // località per le vie e i civici ("Via Po · Torino")
        return out.map { pl -> if ((pl.kind == "street" || pl.kind == "addr") && !pl.detail.contains(",")) townNear(pl.ll)?.let { t -> pl.copy(detail = listOf(pl.detail, t).filter { it.isNotBlank() }.joinToString(" · ")) } ?: pl else pl }
    }

    private fun townNear(ll: LL): String? {
        var town: String? = null; var best = Double.MAX_VALUE
        for (p in OfflineData.readyPacks()) {
            val x = idx(p) ?: continue
            for (i in x.kind.indices) {
                val k = x.kind[i]
                if (k != "place:city" && k != "place:town" && k != "place:village" && k != "place:suburb") continue
                val d = Geo.dist(ll, LL(x.lat[i], x.lon[i])) * when (k) { "place:city" -> 0.4; "place:town" -> 0.6; "place:village" -> 0.8; else -> 1.0 }
                if (d < best) { best = d; town = x.name[i] }
            }
        }
        return town
    }

    /** Strada più vicina (dal grafo) e località più vicina (dall'indice). */
    fun reverse(ll: LL): WhereAmI? {
        val pack = OfflineData.readyPacks().firstOrNull { OfflineData.covers(it, ll) } ?: return null
        val road = OfflineRouter.nearestRoad(pack, ll)
        val x = idx(pack)
        var town: String? = null; var best = Double.MAX_VALUE
        if (x != null) for (i in x.kind.indices) {
            val k = x.kind[i]
            if (k != "place:city" && k != "place:town" && k != "place:village" && k != "place:hamlet" && k != "place:suburb") continue
            val d = Geo.dist(ll, LL(x.lat[i], x.lon[i])) * when (k) { "place:city" -> 0.4; "place:town" -> 0.6; "place:village" -> 0.8; else -> 1.0 }
            if (d < best) { best = d; town = x.name[i] }
        }
        if (road == null && town == null) return null
        return WhereAmI(road = road, municipality = town, province = null, region = null, country = null, countryCode = null, postcode = null)
    }
}
