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
        val json = try { JSONObject(Http.get(url)) } catch (e: Exception) {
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
        return out.distinctBy { it.title + "|" + it.detail }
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
