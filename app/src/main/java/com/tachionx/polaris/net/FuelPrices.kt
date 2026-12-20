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
 * Fuori dall'Italia: distributori da OpenStreetMap senza prezzo.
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

    /** Distributori italiani vicini con prezzi, ordinati per prezzo del carburante scelto. */
    suspend fun nearby(center: LL, fuel: Fuel, radiusM: Double = 8000.0): List<FuelStation> {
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
