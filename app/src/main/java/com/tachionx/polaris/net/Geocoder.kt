package com.tachionx.polaris.net

import com.tachionx.polaris.util.LL
import org.json.JSONObject
import java.util.Locale

data class Place(
    val name: String,
    val detail: String,
    val ll: LL,
    val kind: String = "",
    val tags: Map<String, String> = emptyMap(),
) {
    val title get() = name.ifBlank { detail }
}

data class WhereAmI(
    val road: String?,
    val municipality: String?,
    val province: String?,
    val region: String?,
    val country: String?,
    val countryCode: String?,
    val postcode: String?,
    val nearestCity: String? = null,
    val nearestCityKm: Double? = null,
)

/** Ricerca indirizzi (Photon/Komoot) e geocodifica inversa (Nominatim), entrambi OSM e gratuiti. */
object Geocoder {

    suspend fun search(query: String, near: LL?): List<Place> {
        val q = query.trim()
        if (q.isEmpty()) return emptyList()
        parseCoordinates(q)?.let { return listOf(Place("Coordinate", it.toString(), it, "coord")) }
        val bias = near?.let { "&lat=${it.lat}&lon=${it.lon}&location_bias_scale=0.4" } ?: ""
        val url = "https://photon.komoot.io/api/?q=${Http.enc(q)}&limit=15$bias"
        // senza rete: ricerca nelle mappe offline scaricate
        if (!Http.online()) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.tachionx.polaris.offline.OfflineSearch.search(q, near) }
            .let { if (it.isNotEmpty()) return it }
        val json = try { JSONObject(Http.get(url, fast = true)) } catch (e: Exception) {
            // Photon non risponde: Nominatim (stessi dati OSM, aggiornati ogni giorno), poi le mappe offline
            if (e is kotlinx.coroutines.CancellationException) throw e
            nominatimOrNull(q, near)?.takeIf { it.isNotEmpty() }?.let { return it }
            val off = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.tachionx.polaris.offline.OfflineSearch.search(q, near) }
            if (off.isNotEmpty() || com.tachionx.polaris.offline.OfflineData.readyPacks().isNotEmpty()) return off
            throw e
        }
        val feats = json.optJSONArray("features") ?: return emptyList()
        val out = ArrayList<Place>()
        for (i in 0 until feats.length()) {
            val f = feats.getJSONObject(i)
            val c = f.getJSONObject("geometry").getJSONArray("coordinates")
            val p = f.getJSONObject("properties")
            val name = p.optString("name")
            val street = listOf(p.optString("street"), p.optString("housenumber")).filter { it.isNotBlank() }.joinToString(" ")
            val detail = listOf(street, p.optString("postcode"), p.optString("city"), p.optString("county"), p.optString("country"))
                .filter { it.isNotBlank() && it != name }.distinct().joinToString(", ")
            val ll = LL(c.getDouble(1), c.getDouble(0))
            out.add(Place(name.ifBlank { street }, detail, ll, p.optString("osm_value")))
        }
        var res = out.distinctBy { it.title + "|" + it.detail }
        // indirizzo con numero civico che Photon non conosce (o nessun risultato): completa con Nominatim
        val number = Regex("\\b(\\d+[a-zA-Z]?)\\b").findAll(q).map { it.value }.lastOrNull()
        val missing = res.isEmpty() || (number != null && res.none { (it.name + " " + it.detail).contains(Regex("\\b" + Regex.escape(number) + "\\b")) })
        if (missing) nominatimOrNull(q, near)?.let { nom ->
            res = (nom + res).distinctBy { it.title.lowercase() + "|" + (it.ll.lat * 2000).toInt() + "|" + (it.ll.lon * 2000).toInt() }
        }
        return res
    }

    private suspend fun nominatimOrNull(q: String, near: LL?): List<Place>? = try { nominatim(q, near) }
        catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }

    private val nomLock = kotlinx.coroutines.sync.Mutex()
    private var lastNominatim = 0L
    private val nomCache = object : LinkedHashMap<String, List<Place>>(32, 0.75f, true) {
        override fun removeEldestEntry(e: MutableMap.MutableEntry<String, List<Place>>?) = size > 40
    }

    /** Nominatim (OSM): più aggiornato di Photon sugli indirizzi; max 1 richiesta al secondo, con cache. */
    private suspend fun nominatim(q: String, near: LL?): List<Place> {
        val key = q.lowercase().trim()
        synchronized(nomCache) { nomCache[key] }?.let { return it }
        // la regola d'uso di Nominatim: al massimo una richiesta al secondo
        nomLock.lock()
        try {
            val wait = 1_100 - (System.currentTimeMillis() - lastNominatim)
            if (wait > 0) kotlinx.coroutines.delay(wait)
            lastNominatim = System.currentTimeMillis()
        } finally { nomLock.unlock() }
        val box = near?.let { String.format(Locale.US, "&viewbox=%.4f,%.4f,%.4f,%.4f", it.lon - 1.5, it.lat + 1.0, it.lon + 1.5, it.lat - 1.0) } ?: ""
        val lang = if (com.tachionx.polaris.data.Lang.english) "en" else "it"
        val url = "https://nominatim.openstreetmap.org/search?format=jsonv2&addressdetails=1&limit=8&accept-language=$lang&q=${Http.enc(q)}$box"
        val arr = org.json.JSONArray(Http.get(url, fast = true))
        val out = ArrayList<Place>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val a = o.optJSONObject("address") ?: JSONObject()
            val road = listOf(a.optString("road", a.optString("pedestrian", a.optString("footway"))), a.optString("house_number")).filter { it.isNotBlank() }.joinToString(" ")
            val city = a.optString("city", a.optString("town", a.optString("village", a.optString("hamlet", a.optString("municipality")))))
            val name = o.optString("name").ifBlank { road.ifBlank { o.optString("display_name").substringBefore(",") } }
            val detail = listOf(if (road != name) road else "", a.optString("postcode"), city, a.optString("county"), a.optString("country"))
                .filter { it.isNotBlank() }.distinct().joinToString(", ")
            out.add(Place(name, detail, LL(o.getString("lat").toDouble(), o.getString("lon").toDouble()), o.optString("type")))
        }
        android.util.Log.i("POLAPP", "nominatim '$q' n=${out.size}")
        synchronized(nomCache) { nomCache[key] = out }
        return out
    }

    /** Accetta "45.07, 7.68" oppure "45.07 7.68". */
    fun parseCoordinates(s: String): LL? {
        val m = Regex("""^\s*(-?\d{1,2}(?:[.,]\d+)?)\s*[,; ]\s*(-?\d{1,3}(?:[.,]\d+)?)\s*$""").find(s) ?: return null
        val lat = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return null
        val lon = m.groupValues[2].replace(',', '.').toDoubleOrNull() ?: return null
        if (lat !in -90.0..90.0 || lon !in -180.0..180.0) return null
        return LL(lat, lon)
    }

    suspend fun reverse(ll: LL): WhereAmI = try { reverseOnline(ll) } catch (e: Exception) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { com.tachionx.polaris.offline.OfflineSearch.reverse(ll) } ?: throw e
    }

    private suspend fun reverseOnline(ll: LL): WhereAmI {
        val url = String.format(
            Locale.US,
            "https://nominatim.openstreetmap.org/reverse?format=jsonv2&lat=%.6f&lon=%.6f&zoom=17&addressdetails=1&accept-language=it",
            ll.lat, ll.lon
        )
        val a = JSONObject(Http.get(url)).optJSONObject("address") ?: JSONObject()
        fun s(vararg k: String) = k.firstNotNullOfOrNull { key -> a.optString(key).takeIf { it.isNotBlank() } }
        return WhereAmI(
            road = s("road", "pedestrian", "path", "track", "footway"),
            municipality = s("city", "town", "village", "municipality", "hamlet"),
            province = s("county", "province", "state_district"),
            region = s("state", "region"),
            country = s("country"),
            countryCode = s("country_code")?.uppercase(),
            postcode = s("postcode"),
        )
    }

    suspend fun placeName(ll: LL): String = runCatching {
        val w = reverse(ll)
        listOfNotNull(w.road, w.municipality).joinToString(", ").ifBlank { ll.toString() }
    }.getOrDefault(ll.toString())
}
