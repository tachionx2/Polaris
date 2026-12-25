package com.tachionx.polaris.net

import com.tachionx.polaris.data.Fuel
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

data class FuelStation(
    val id: String,
    val name: String,
    val brand: String,
    val address: String,
    val ll: LL,
    val prices: Map<String, Double>,
    val distanceM: Double = 0.0,
) {
    fun priceFor(f: Fuel): Double? = prices[FuelPrices.key(f)]
}

/**
 * Prezzi carburante: in Italia dati ufficiali MIMIT (Osservaprezzi, aggiornati ogni giorno, gratuiti).
 * Francia, Spagna, Austria e (con chiave personale) Germania: fonti ufficiali. Altrove: distributori da OpenStreetMap senza prezzo.
 */
object FuelPrices {
    private const val STATIONS = "https://www.mimit.gov.it/images/exportCSV/anagrafica_impianti_attivi.csv"
    private const val PRICES = "https://www.mimit.gov.it/images/exportCSV/prezzo_alle_8.csv"

    private var dir: File? = null
    private var stations: List<FuelStation>? = null

    fun init(base: File) { dir = File(base, "fuel").apply { mkdirs() } }

    fun key(f: Fuel) = when (f) {
        Fuel.BENZINA -> "benzina"
        Fuel.DIESEL -> "gasolio"
        Fuel.GPL -> "gpl"
        Fuel.METANO -> "metano"
        Fuel.ELETTRICO -> "kwh"
    }

    private fun normalize(desc: String): String? {
        val d = desc.lowercase(Locale.ITALY)
        return when {
            "gpl" in d -> "gpl"
            "metano" in d || "gnc" in d || "l-gnc" in d -> "metano"
            "gasolio" in d || "diesel" in d -> "gasolio"
            "benzina" in d || "super" in d -> "benzina"
            else -> null
        }
    }

    private suspend fun ensureLoaded() {
        if (stations != null) return
        val d = dir ?: return
        val fa = File(d, "anagrafica.csv")
        val fp = File(d, "prezzi.csv")
        val day = 20 * 3600_000L
        if (!fa.exists() || System.currentTimeMillis() - fa.lastModified() > 7 * 24 * 3600_000L) runCatching { Http.download(STATIONS, fa) }
        if (!fp.exists() || System.currentTimeMillis() - fp.lastModified() > day) runCatching { Http.download(PRICES, fp) }
        if (!fa.exists() || !fp.exists()) return
        stations = withContext(Dispatchers.Default) { parse(fa, fp) }
    }

    private fun splitter(line: String): Char = if (line.count { it == '|' } > line.count { it == ';' }) '|' else ';'

    private fun parse(fa: File, fp: File): List<FuelStation> {
        val prices = HashMap<String, HashMap<String, Double>>()
        fp.bufferedReader(Charsets.UTF_8).useLines { seq ->
            var sep = '|'
            var header = true
            seq.forEachIndexed { i, line ->
                if (i == 0) return@forEachIndexed
                if (header) { sep = splitter(line); header = false; return@forEachIndexed }
                val c = line.split(sep)
                if (c.size < 4) return@forEachIndexed
                val id = c[0].trim()
                val fuel = normalize(c[1]) ?: return@forEachIndexed
                val p = c[2].trim().replace(',', '.').toDoubleOrNull() ?: return@forEachIndexed
                val self = c[3].trim() == "1"
                val m = prices.getOrPut(id) { HashMap() }
                val existing = m[fuel]
                // Preferisce il self-service (più economico) se presente
                if (existing == null || (self && p < existing)) m[fuel] = p
            }
        }
        val out = ArrayList<FuelStation>()
        fa.bufferedReader(Charsets.UTF_8).useLines { seq ->
            var sep = '|'
            var header = true
            seq.forEachIndexed { i, line ->
                if (i == 0) return@forEachIndexed
                if (header) { sep = splitter(line); header = false; return@forEachIndexed }
                val c = line.split(sep)
                if (c.size < 10) return@forEachIndexed
                val id = c[0].trim()
                val lat = c[8].trim().replace(',', '.').toDoubleOrNull() ?: return@forEachIndexed
                val lon = c[9].trim().replace(',', '.').toDoubleOrNull() ?: return@forEachIndexed
                val pr = prices[id] ?: return@forEachIndexed
                out.add(
                    FuelStation(
                        id = id,
                        name = c[4].trim().ifBlank { c[2].trim() },
                        brand = c[2].trim(),
                        address = listOf(c[5].trim(), c[6].trim()).filter { it.isNotBlank() }.joinToString(", "),
                        ll = LL(lat, lon),
                        prices = pr,
                    )
                )
            }
        }
        return out
    }

    // ------------------------------------------------------------------------------------------------
    // Prezzi per Paese. Si usano solo le fonti ufficiali e gratuite che esistono davvero:
    //   Italia (MIMIT), Francia (prix-carburants.gouv.fr), Spagna (Ministerio), Austria (E-Control, solo i più economici),
    //   Germania (Tankerkönig/MTS-K, con chiave personale gratuita). Altrove: distributori senza prezzo.
    // ------------------------------------------------------------------------------------------------

    /** Chiave personale Tankerkönig (Germania), impostata dalle Opzioni. */
    @Volatile var tankerKey: String = ""
    /** Fonte dell'ultima ricerca riuscita, mostrata sotto l'elenco. */
    @Volatile var lastSource: String = ""
    /** Paese dell'ultima ricerca (codice ISO minuscolo) e se lì esistono prezzi pubblici. */
    @Volatile var lastCountry: String? = null

    private var ccCache: Triple<LL, String?, String?>? = null

    private suspend fun countryOf(c: LL): Pair<String?, String?> {
        ccCache?.let { if (Geo.dist(it.first, c) < 8000) return it.second to it.third }
        val w = try { Geocoder.reverse(c) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        val cc = w?.countryCode?.lowercase(Locale.ROOT)
        if (w != null) ccCache = Triple(c, cc, w.postcode)
        return cc to w?.postcode
    }

    private fun inItalyBox(c: LL) = c.lat in 35.4..47.2 && c.lon in 6.5..18.6

    private suspend fun getJson(url: String, browser: Boolean = false): String = withContext(Dispatchers.IO) {
        val rb = okhttp3.Request.Builder().url(url).header("Accept", "application/json")
        // il server spagnolo rifiuta i client che non si presentano come un browser
        if (browser) rb.header("User-Agent", "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/126.0 Mobile Safari/537.36").header("Accept-Language", "es-ES,es;q=0.9")
        Http.quick.newCall(rb.build()).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            r.body?.string() ?: ""
        }
    }

    private fun num(o: org.json.JSONObject, k: String): Double? {
        if (!o.has(k) || o.isNull(k)) return null
        return when (val v = o.get(k)) {
            is Number -> v.toDouble()
            is String -> v.trim().replace(',', '.').toDoubleOrNull()
            else -> null
        }?.takeIf { it > 0.2 && it < 6.0 }
    }

    private fun finish(list: List<FuelStation>, center: LL, fuel: Fuel, radiusM: Double) = list.asSequence()
        .map { it.copy(distanceM = Geo.dist(center, it.ll)) }
        .filter { it.distanceM <= radiusM && it.priceFor(fuel) != null }
        .sortedBy { it.priceFor(fuel) }.take(40).toList()

    private suspend fun france(c: LL, radiusM: Double): List<FuelStation> {
        val where = String.format(Locale.US, "within_distance(geom, geom'POINT(%.5f %.5f)', %dkm)", c.lon, c.lat, (radiusM / 1000).toInt().coerceIn(2, 30))
        val url = "https://data.economie.gouv.fr/api/explore/v2.1/catalog/datasets/prix-des-carburants-en-france-flux-instantane-v2/records?limit=100&where=" + Http.enc(where)
        val arr = org.json.JSONObject(getJson(url)).optJSONArray("results") ?: return emptyList()
        val out = ArrayList<FuelStation>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val g = o.optJSONObject("geom")
            val lat = g?.optDouble("lat")?.takeIf { !it.isNaN() } ?: num2(o, "latitude")?.div(100000.0) ?: continue
            val lon = g?.optDouble("lon")?.takeIf { !it.isNaN() } ?: num2(o, "longitude")?.div(100000.0) ?: continue
            val pr = HashMap<String, Double>()
            (num(o, "sp95_prix") ?: num(o, "e10_prix") ?: num(o, "sp98_prix"))?.let { pr["benzina"] = it }
            num(o, "gazole_prix")?.let { pr["gasolio"] = it }
            num(o, "gplc_prix")?.let { pr["gpl"] = it }
            if (pr.isEmpty()) continue
            val city = o.optString("ville").trim()
            val addr = o.optString("adresse").trim()
            // la banca dati ufficiale francese non contiene la marca: si mostra la via
            out.add(FuelStation("fr" + o.optString("id", "$i"), addr.ifBlank { city }, "", listOf(o.optString("cp"), city).filter { it.isNotBlank() }.joinToString(" "), LL(lat, lon), pr))
        }
        return out
    }

    private fun num2(o: org.json.JSONObject, k: String): Double? = if (!o.has(k) || o.isNull(k)) null else o.optString(k).replace(',', '.').toDoubleOrNull()

    private val esCache = HashMap<String, Pair<Long, List<FuelStation>>>()

    private suspend fun spain(postcode: String?): List<FuelStation> {
        val prov = postcode?.trim()?.take(2)?.takeIf { it.length == 2 && it.all(Char::isDigit) } ?: return emptyList()
        esCache[prov]?.let { if (System.currentTimeMillis() - it.first < 3600_000L) return it.second }
        val path = "/ServiciosRESTCarburantes/PreciosCarburantes/EstacionesTerrestres/FiltroProvincia/$prov"
        val text = try { getJson("https://sedeaplicaciones.minetur.gob.es$path", browser = true) }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { getJson("https://energia.serviciosmin.gob.es$path", browser = true) }
        val arr = org.json.JSONObject(text).optJSONArray("ListaEESSPrecio") ?: return emptyList()
        val out = ArrayList<FuelStation>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val lat = num2(o, "Latitud") ?: continue
            val lon = num2(o, "Longitud (WGS84)") ?: continue
            val pr = HashMap<String, Double>()
            (num(o, "Precio Gasolina 95 E5") ?: num(o, "Precio Gasolina 95 E10"))?.let { pr["benzina"] = it }
            num(o, "Precio Gasoleo A")?.let { pr["gasolio"] = it }
            num(o, "Precio Gases licuados del petróleo")?.let { pr["gpl"] = it }
            num(o, "Precio Gas Natural Comprimido")?.let { pr["metano"] = it }
            if (pr.isEmpty()) continue
            val brand = o.optString("Rótulo").trim()
            out.add(FuelStation("es" + o.optString("IDEESS", "$i"), brand, brand,
                listOf(o.optString("Dirección").trim(), o.optString("Municipio").trim()).filter { it.isNotBlank() }.joinToString(", "), LL(lat, lon), pr))
        }
        esCache[prov] = System.currentTimeMillis() to out
        return out
    }

    private suspend fun austria(c: LL, fuel: Fuel): List<FuelStation> {
        val type = when (fuel) { Fuel.DIESEL -> "DIE"; Fuel.METANO -> "GAS"; Fuel.BENZINA -> "SUP"; else -> return emptyList() }
        val url = String.format(Locale.US, "https://api.e-control.at/sprit/1.0/search/gas-stations/by-address?latitude=%.5f&longitude=%.5f&fuelType=%s&includeClosed=true", c.lat, c.lon, type)
        val arr = org.json.JSONArray(getJson(url))
        val out = ArrayList<FuelStation>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val l = o.optJSONObject("location") ?: continue
            val ps = o.optJSONArray("prices") ?: continue
            val pr = HashMap<String, Double>()
            for (k in 0 until ps.length()) num(ps.getJSONObject(k), "amount")?.let { pr[key(fuel)] = it }
            if (pr.isEmpty()) continue
            val name = o.optString("name").trim()
            out.add(FuelStation("at" + o.optString("id", "$i"), name, name,
                listOf(l.optString("address"), l.optString("postalCode") + " " + l.optString("city")).map { it.trim() }.filter { it.isNotBlank() }.joinToString(", "),
                LL(l.optDouble("latitude"), l.optDouble("longitude")), pr))
        }
        return out
    }

    private suspend fun germany(c: LL, radiusM: Double): List<FuelStation> {
        val k = tankerKey.trim().ifBlank { return emptyList() }
        val url = String.format(Locale.US, "https://creativecommons.tankerkoenig.de/json/list.php?lat=%.5f&lng=%.5f&rad=%.1f&sort=dist&type=all&apikey=%s", c.lat, c.lon, (radiusM / 1000).coerceIn(1.0, 25.0), Http.enc(k))
        val root = org.json.JSONObject(getJson(url))
        if (!root.optBoolean("ok", true)) throw java.io.IOException("Tankerkönig: " + root.optString("message"))
        val arr = root.optJSONArray("stations") ?: return emptyList()
        val out = ArrayList<FuelStation>()
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            val pr = HashMap<String, Double>()
            (num(o, "e5") ?: num(o, "e10"))?.let { pr["benzina"] = it }
            num(o, "diesel")?.let { pr["gasolio"] = it }
            if (pr.isEmpty()) continue
            val brand = o.optString("brand").trim().ifBlank { o.optString("name").trim() }
            out.add(FuelStation("de" + o.optString("id", "$i"), o.optString("name").trim(), brand,
                listOf((o.optString("street") + " " + o.optString("houseNumber")).trim(), (o.optString("postCode") + " " + o.optString("place")).trim()).filter { it.isNotBlank() }.joinToString(", "),
                LL(o.optDouble("lat"), o.optDouble("lng")), pr))
        }
        return out
    }

    /** Distributori vicini con i prezzi ufficiali del Paese in cui si cerca, dal più economico. Vuoto dove non esistono dati pubblici. */
    suspend fun nearby(center: LL, fuel: Fuel, radiusM: Double = 8000.0): List<FuelStation> {
        val (cc0, postcode) = if (inItalyBox(center) && stations != null && nearbyItaly(center, fuel, radiusM).isNotEmpty()) "it" to null else countryOf(center)
        val cc = cc0 ?: if (inItalyBox(center)) "it" else null
        lastCountry = cc
        val res = when (cc) {
            "it", null -> nearbyItaly(center, fuel, radiusM).also { lastSource = "MIMIT · Osservaprezzi carburanti (Italia)" }
            "fr" -> finish(france(center, maxOf(radiusM, 10000.0)), center, fuel, maxOf(radiusM, 10000.0)).also { lastSource = "prix-carburants.gouv.fr (Francia)" }
            "es" -> finish(spain(postcode), center, fuel, maxOf(radiusM, 10000.0)).also { lastSource = "Ministerio para la Transición Ecológica (Spagna)" }
            "at" -> finish(austria(center, fuel), center, fuel, 30000.0).also { lastSource = "E-Control (Austria): solo i più economici in zona" }
            "de" -> finish(germany(center, maxOf(radiusM, 10000.0)), center, fuel, maxOf(radiusM, 10000.0)).also { lastSource = "Tankerkönig · MTS-K (Germania)" }
            else -> emptyList()
        }
        android.util.Log.i("POLAPP", "fuel cc=$cc n=${res.size}")
        return res
    }

    private suspend fun nearbyItaly(center: LL, fuel: Fuel, radiusM: Double): List<FuelStation> {
        if (!inItalyBox(center)) return emptyList()
        ensureLoaded()
        val all = stations ?: return emptyList()
        return all.asSequence()
            .filter { Math.abs(it.ll.lat - center.lat) < 0.15 && Math.abs(it.ll.lon - center.lon) < 0.2 }
            .map { it.copy(distanceM = Geo.dist(center, it.ll)) }
            .filter { it.distanceM <= radiusM && it.priceFor(fuel) != null }
            .sortedBy { it.priceFor(fuel) }
            .take(40)
            .toList()
    }

    /** Prezzo medio in zona, usato per stimare il costo del viaggio. */
    suspend fun averageNear(center: LL, fuel: Fuel): Double? {
        val l = nearby(center, fuel, 15000.0).mapNotNull { it.priceFor(fuel) }
        return if (l.isEmpty()) null else l.average()
    }

    fun clearMemory() { stations = null }
}
