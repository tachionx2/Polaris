package com.tachionx.polaris.ev

import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.Http
import com.tachionx.polaris.net.Overpass
import com.tachionx.polaris.net.Place
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import org.json.JSONObject
import java.util.Locale
import kotlin.math.min

/** Come quest'auto può usare una colonnina: presa, potenza effettiva (kW), se rapida, se la potenza è dichiarata. */
data class Use(val plug: Plug, val kw: Double, val stationKw: Double, val known: Boolean) { val dc get() = plug.dc }

/** Posti liberi in tempo reale (quando c'è una fonte): liberi, totali, fuori servizio. */
data class Live(val free: Int, val total: Int, val out: Int, val at: Long = System.currentTimeMillis()) {
    val text get() = when {
        total <= 0 -> tr("stato non disponibile", "status unavailable")
        free > 0 -> tr("🟢 $free liberi su $total", "🟢 $free of $total free")
        out >= total -> tr("🔴 fuori servizio", "🔴 out of service")
        else -> tr("🟠 tutti occupati ($total)", "🟠 all busy ($total)")
    }
}

/** Una stazione di ricarica. [kw]: potenza massima per presa (0 = presa presente, potenza non dichiarata). */
data class Charger(
    val id: String,
    val ll: LL,
    val name: String,
    val operator: String?,
    val kw: Map<Plug, Double>,
    val count: Map<Plug, Int>,
    val points: Int?,
    val tesla: Boolean,
    val cost: String?,
    val src: String,
) {
    val maxKw get() = kw.values.maxOrNull() ?: 0.0
    /** Potenza dichiarata oppure, se manca, quella tipica della rete (Ionity, Tesla…): 0 se non si sa. */
    val bestKw get() = if (maxKw > 0) maxKw else if (kw.keys.any { it.dc }) typical ?: 0.0 else 0.0
    val fast get() = kw.keys.any { it.dc } || maxKw >= 43
    /** Nei dati non c'è scritto quali prese ha: non si può dire se va bene per una certa auto. */
    val unknown get() = kw.isEmpty()
    /** Potenza tipica delle reti ad alta potenza più diffuse, usata solo quando la stazione non la dichiara. */
    private val typical: Double? get() {
        val n = ((operator ?: "") + " " + name).lowercase()
        return when {
            tesla -> 250.0
            "ionity" in n -> 350.0
            "fastned" in n || "free to x" in n || "freetox" in n || "electra" in n -> 300.0
            else -> null
        }
    }

    fun usable(car: EvCar): Use? {
        if (tesla && !car.tesla) return null
        var best: Use? = null
        for ((p, k) in kw) {
            if (p !in car.plugs || (p.dc && car.dcKw < 1)) continue
            val station = if (k > 0) k else if (p.dc) typical ?: 50.0 else 11.0
            val eff = if (p.dc) min(station, car.dcKw) else min(station, car.acKw)
            if (eff > 0 && (best == null || eff > best.kw)) best = Use(p, eff, station, k > 0)
        }
        return best
    }

    /** Riga descrittiva: potenza, prese, gestore, costo. */
    fun detail(): String = listOfNotNull(
        if (maxKw > 0) "⚡ " + kwText(maxKw) else if (bestKw > 0) tr("⚡ circa ", "⚡ about ") + kwText(bestKw) else if (fast) tr("⚡ rapida, potenza non indicata", "⚡ fast, power not stated")
        else tr("⚡ potenza non indicata", "⚡ power not stated"),
        Plug.entries.filter { it in kw }.joinToString(" · ") { p -> p.label + (count[p]?.takeIf { it > 1 }?.let { " ×$it" } ?: "") }.ifBlank { null }
            ?: points?.takeIf { it > 0 }?.let { if (it == 1) tr("1 punto di ricarica", "1 charging point") else tr("$it punti di ricarica", "$it charging points") },
        if (tesla) "Tesla Supercharger" else operator?.takeIf { it.isNotBlank() && !name.contains(it, true) },
        cost?.takeIf { it.isNotBlank() }?.let { "💶 " + it.take(40) },
    ).joinToString(" · ")

    fun place(): Place = Place(name, detail(), ll, "charge", mapOf("ev" to id))

    companion object {
        fun kwText(k: Double): String = if (k >= 10 || k == Math.floor(k)) "${k.toInt()} kW" else String.format(Locale.ITALY, "%.1f kW", k)
    }
}

/**
 * Colonnine di ricarica: OpenStreetMap (sempre) più Open Charge Map (con la chiave gratuita dell'utente),
 * e posti liberi in tempo reale da TomTom (con la chiave facoltativa già usata per il traffico).
 */
object Chargers {
    /** Tutte le colonnine viste in questa sessione, per riconoscere le tappe di ricarica. */
    private val seen = java.util.concurrent.ConcurrentHashMap<String, Charger>()
    fun remember(cs: List<Charger>) { if (seen.size > 6000) seen.clear(); cs.forEach { seen[it.id] = it } }
    fun byId(id: String?): Charger? = id?.let { seen[it] }
    fun near(ll: LL, maxM: Double = 90.0): Charger? = seen.values.filter { Geo.dist(it.ll, ll) < maxM }.minByOrNull { Geo.dist(it.ll, ll) }

    // ---------------- copia sul telefono ----------------
    // Le colonnine cambiano di rado: l'elenco scaricato per un percorso resta sul telefono. Entro un giorno si riusa senza
    // chiedere di nuovo ai server; più vecchio serve solo quando i server non rispondono (meglio di niente).

    private var dir: java.io.File? = null
    fun init(cache: java.io.File) { dir = java.io.File(cache, "chargers").apply { mkdirs() } }

    private fun toJson(c: Charger) = JSONObject().put("id", c.id).put("la", c.ll.lat).put("lo", c.ll.lon).put("n", c.name).put("op", c.operator ?: "")
        .put("kw", JSONObject().also { o -> c.kw.forEach { (p, v) -> o.put(p.name, v) } })
        .put("ct", JSONObject().also { o -> c.count.forEach { (p, v) -> o.put(p.name, v) } })
        .put("pt", c.points ?: 0).put("t", c.tesla).put("c", c.cost ?: "").put("s", c.src)

    private fun fromJson(o: JSONObject): Charger {
        val kw = HashMap<Plug, Double>(); val ct = HashMap<Plug, Int>()
        o.optJSONObject("kw")?.let { k -> Plug.entries.forEach { p -> if (k.has(p.name)) kw[p] = k.optDouble(p.name, 0.0) } }
        o.optJSONObject("ct")?.let { k -> Plug.entries.forEach { p -> if (k.has(p.name)) ct[p] = k.optInt(p.name, 1) } }
        return Charger(o.getString("id"), LL(o.getDouble("la"), o.getDouble("lo")), o.optString("n"), o.optString("op").ifBlank { null }, kw, ct,
            o.optInt("pt").takeIf { it > 0 }, o.optBoolean("t"), o.optString("c").ifBlank { null }, o.optString("s"))
    }

    private fun cacheFile(key: String) = dir?.let { java.io.File(it, "c_" + Integer.toHexString(key.hashCode()) + ".json") }

    private fun save(key: String, cs: List<Charger>) = runCatching {
        val f = cacheFile(key) ?: return@runCatching
        f.writeText(JSONObject().put("k", key).put("l", org.json.JSONArray().also { a -> cs.forEach { a.put(toJson(it)) } }).toString())
        // al massimo 40 percorsi ricordati
        dir?.listFiles()?.sortedByDescending { it.lastModified() }?.drop(40)?.forEach { it.delete() }
    }

    /** Elenco ricordato per questa chiave, se non più vecchio di [maxAgeMs]. */
    private fun load(key: String, maxAgeMs: Long): List<Charger>? = runCatching {
        val f = cacheFile(key)?.takeIf { it.exists() && System.currentTimeMillis() - it.lastModified() < maxAgeMs } ?: return@runCatching null
        val o = JSONObject(f.readText())
        if (o.optString("k") != key) return@runCatching null
        val a = o.getJSONArray("l")
        (0 until a.length()).map { fromJson(a.getJSONObject(it)) }
    }.getOrNull()

    // ---------------- archivio settimanale d'Europa ----------------

    private fun fromRow(row: com.tachionx.polaris.net.EuropeData.EvRow): Charger? = runCatching {
        val r = row.r
        val kw = HashMap<Plug, Double>(); val ct = HashMap<Plug, Int>()
        fun plug(p: Plug, i: Int) { val v = r.optDouble(i, -1.0); if (v >= 0) { kw[p] = v; ct[p] = r.optInt(i + 1, 1).coerceAtLeast(1) } }
        plug(Plug.CCS, 5); plug(Plug.CHADEMO, 7); plug(Plug.TYPE2, 9)
        val op = r.optString(4).ifBlank { null }
        Charger("osm" + r.getString(0), LL(r.getDouble(1), r.getDouble(2)), r.optString(3).ifBlank { op ?: tr("Colonnina di ricarica", "Charging station") }, op, kw, ct,
            r.optInt(11).takeIf { it > 0 }, r.optInt(12) == 1, r.optString(13).ifBlank { null }?.let { if (it == "gratuita") tr("gratuita", "free") else it }, "OSM")
    }.getOrNull()

    /** Tiene solo le colonnine entro [radiusM] dalla linea. */
    private fun nearLine(cs: List<Charger>, line: List<LL>, radiusM: Int): List<Charger> {
        if (line.size < 2) return cs.filter { Geo.dist(it.ll, line.first()) <= radiusM }
        val cell = 0.1
        val grid = HashMap<Long, MutableList<Int>>()
        fun key(la: Double, lo: Double) = Math.floor(la / cell).toLong() * 100_000L + Math.floor(lo / cell).toLong()
        for (i in 0 until line.size - 1) {
            grid.getOrPut(key(line[i].lat, line[i].lon)) { ArrayList() }.add(i)
            val k2 = key(line[i + 1].lat, line[i + 1].lon)
            if (k2 != key(line[i].lat, line[i].lon)) grid.getOrPut(k2) { ArrayList() }.add(i)
        }
        return cs.filter { c ->
            var ok = false
            for (dy in -1..1) for (dx in -1..1) if (!ok) grid[key(c.ll.lat + dy * cell, c.ll.lon + dx * cell)]?.forEach { i ->
                if (!ok && Geo.pointSegment(c.ll, line[i], line[i + 1]).first <= radiusM) ok = true
            }
            ok
        }
    }

    /** Colonnine lungo una linea dall'archivio: le rapide da un solo file per tutta Europa, le altre dalle celle toccate. null = archivio non disponibile. */
    private suspend fun archiveAlong(line: List<LL>, radiusM: Int, car: EvCar?): List<Charger>? {
        val rows = if (car != null && car.hasDc) {
            val m = 0.06
            com.tachionx.polaris.net.EuropeData.fastChargers(line.minOf { it.lat } - m, line.minOf { it.lon } - m, line.maxOf { it.lat } + m, line.maxOf { it.lon } + m)
        } else com.tachionx.polaris.net.EuropeData.chargersNear(line, 0.05)
        if (rows == null) return null
        return kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { nearLine(rows.mapNotNull { fromRow(it) }, line, radiusM) }
    }

    private suspend fun archiveAround(c: LL, radiusM: Int): List<Charger>? {
        val m = radiusM / 111_000.0 * 1.6
        val rows = com.tachionx.polaris.net.EuropeData.chargersNear(listOf(c), m) ?: return null
        return rows.mapNotNull { fromRow(it) }.filter { Geo.dist(it.ll, c) <= radiusM }
    }

    // ---------------- OpenStreetMap ----------------

    private fun num(s: String?): Double? {
        if (s.isNullOrBlank()) return null
        val vals = Regex("""(\d+(?:[.,]\d+)?)\s*(kw|kva|w)?""", RegexOption.IGNORE_CASE).findAll(s).mapNotNull { m ->
            val v = m.groupValues[1].replace(',', '.').toDoubleOrNull() ?: return@mapNotNull null
            if (m.groupValues[2].equals("w", true) || v > 1000) v / 1000 else v
        }.toList()
        return vals.maxOrNull()?.takeIf { it > 0.5 && it <= 1000 }
    }

    private fun cnt(s: String?): Int? = s?.trim()?.let { it.toIntOrNull() ?: if (it == "yes") 1 else null }?.takeIf { it > 0 }

    internal fun fromOsm(e: JSONObject): Charger? {
        val lat = if (e.has("lat")) e.getDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: return null
        val lon = if (e.has("lon")) e.getDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: return null
        val t = e.optJSONObject("tags") ?: JSONObject()
        fun tag(k: String) = t.optString(k).takeIf { it.isNotBlank() }
        if (tag("access") in listOf("private", "no", "permit", "residents")) return null
        // fuori uso solo se lo è la colonnina stessa (molte stazioni hanno "disused:amenity=car_sharing": l'ex car sharing, non la ricarica)
        if (tag("disused") == "yes" || tag("abandoned") == "yes" || tag("disused:amenity") == "charging_station") return null
        if (tag("motorcar") == "no" && (tag("bicycle") == "yes" || tag("scooter") == "yes")) return null
        val kw = HashMap<Plug, Double>()
        val count = HashMap<Plug, Int>()
        fun put(p: Plug, vararg keys: String) {
            for (k in keys) {
                val c = cnt(tag("socket:$k"))
                val out = num(tag("socket:$k:output"))
                if (c == null && out == null) continue
                kw[p] = maxOf(kw[p] ?: 0.0, out ?: 0.0)
                count[p] = (count[p] ?: 0) + (c ?: 1)
            }
        }
        put(Plug.CCS, "type2_combo", "tesla_supercharger_ccs")
        put(Plug.CHADEMO, "chademo")
        put(Plug.TYPE2, "type2", "type2_cable")
        val brand = listOfNotNull(tag("brand"), tag("operator"), tag("network"), tag("name")).joinToString(" ")
        val tesla = brand.contains("tesla", true) || t.has("socket:tesla_supercharger") || t.has("socket:tesla_supercharger_ccs")
        if (tesla && t.has("socket:tesla_supercharger") && Plug.CCS !in kw) {
            kw[Plug.CCS] = num(tag("socket:tesla_supercharger:output")) ?: 0.0
            count[Plug.CCS] = cnt(tag("socket:tesla_supercharger")) ?: 1
        }
        // potenza indicata solo per l'intera stazione: vale per la presa più veloce presente
        val whole = num(tag("charging_station:output")) ?: num(tag("maxpower")) ?: num(tag("output"))
        if (whole != null) (Plug.entries.firstOrNull { it in kw && it.dc } ?: Plug.entries.firstOrNull { it in kw })?.let { p -> if ((kw[p] ?: 0.0) <= 0) kw[p] = whole }
        val op = tag("operator") ?: tag("network") ?: tag("brand")
        val name = tag("name") ?: op ?: tr("Colonnina di ricarica", "Charging station")
        return Charger("osm" + e.optString("type").take(1) + e.optLong("id"), LL(lat, lon), name, op, kw, count,
            cnt(tag("capacity")) ?: count.values.sum().takeIf { it > 0 }, tesla, tag("charge") ?: tag("fee")?.takeIf { it == "no" }?.let { tr("gratuita", "free") }, "OSM")
    }

    /** Solo per le prove automatiche: scrive nel registro un riassunto dei dati ricevuti. */
    @Volatile var testLog = false

    private fun parseOsm(o: JSONObject): List<Charger> {
        val els = o.optJSONArray("elements") ?: return emptyList()
        val out = (0 until els.length()).mapNotNull { runCatching { fromOsm(els.getJSONObject(it)) }.getOrNull() }
        if (testLog) {
            // solo nelle prove: quante stazioni dichiarano le prese, e come sono descritte quelle che non le dichiarano
            android.util.Log.i("POLAPP", "chargers osm: n=${out.size} withPlugs=${out.count { !it.unknown }} withPower=${out.count { it.maxKw > 0 }} dc=${out.count { it.fast }}")
            var shown = 0
            for (i in 0 until els.length()) {
                val t = els.getJSONObject(i).optJSONObject("tags") ?: continue
                if (t.keys().asSequence().any { it.startsWith("socket:") }) continue
                android.util.Log.i("POLAPP", "chargers osm untagged: " + t.toString().take(300))
                if (++shown >= 6) break
            }
        }
        return out
    }

    private fun coords(pts: List<LL>) = pts.joinToString(",") { String.format(Locale.US, "%.5f,%.5f", it.lat, it.lon) }

    /** Una sola richiesta per tutto il percorso (un tratto per ogni pezzo da 250 km): meno carico sui server pubblici. */
    private suspend fun osmAlong(chunks: List<List<LL>>, radiusM: Int, car: EvCar?): List<Charger> {
        val sockets = when {
            car == null -> null
            car.hasDc -> "type2_combo|chademo|tesla_supercharger|tesla_supercharger_ccs"
            else -> "type2|type2_cable"
        }
        val f = """["amenity"="charging_station"]""" + (sockets?.let { """[~"^socket:($it)$"~"."]""" } ?: "")
        val q = "[out:json][timeout:60];(" + chunks.joinToString("") { "nwr$f(around:$radiusM,${coords(it)});" } + ");out center tags 4000;"
        return parseOsm(Overpass.raw(q))
    }

    private suspend fun osmAround(c: LL, radiusM: Int): List<Charger> {
        val q = String.format(Locale.US, """[out:json][timeout:25];nwr["amenity"="charging_station"](around:%d,%.6f,%.6f);out center tags 600;""", radiusM, c.lat, c.lon)
        return parseOsm(Overpass.raw(q))
    }

    // ---------------- Open Charge Map ----------------

    internal fun fromOcm(o: JSONObject): Charger? {
        val a = o.optJSONObject("AddressInfo") ?: return null
        val lat = a.optDouble("Latitude"); val lon = a.optDouble("Longitude")
        if (lat.isNaN() || lon.isNaN()) return null
        o.optJSONObject("StatusType")?.let { if (it.has("IsOperational") && !it.isNull("IsOperational") && !it.optBoolean("IsOperational", true)) return null }
        if (o.optInt("StatusTypeID", 50) in listOf(100, 150, 200, 210)) return null      // non operativa, rimossa, in progetto
        if (o.optInt("UsageTypeID", 0) == 2) return null                                   // privata, accesso riservato
        val kw = HashMap<Plug, Double>()
        val count = HashMap<Plug, Int>()
        var teslaOnly = true
        val cs = o.optJSONArray("Connections")
        for (i in 0 until (cs?.length() ?: 0)) {
            val c = cs!!.getJSONObject(i)
            if (c.optInt("StatusTypeID", 50) in listOf(100, 150, 200)) continue
            val id = c.optInt("ConnectionTypeID", 0)
            val title = c.optJSONObject("ConnectionType")?.optString("Title") ?: ""
            val isTesla = id == 27 || id == 30 || title.contains("tesla", true) || title.contains("nacs", true)
            val p = when {
                id == 33 || id == 32 || title.contains("CCS", true) -> Plug.CCS
                id == 2 || title.contains("chademo", true) -> Plug.CHADEMO
                id == 25 || id == 1036 || title.contains("Type 2", true) -> Plug.TYPE2
                isTesla -> Plug.CCS   // Supercharger: in Europa la presa è CCS (accesso valutato a parte)
                else -> null
            } ?: continue
            if (!isTesla) teslaOnly = false
            val power = c.optDouble("PowerKW").takeIf { !it.isNaN() && it > 0.5 } ?: 0.0
            kw[p] = maxOf(kw[p] ?: 0.0, power)
            count[p] = (count[p] ?: 0) + c.optInt("Quantity", 1).coerceAtLeast(1)
        }
        if (kw.isEmpty()) return null
        val op = o.optJSONObject("OperatorInfo")?.optString("Title")?.takeIf { it.isNotBlank() && !it.startsWith("(") }
        val tesla = teslaOnly || (op?.contains("tesla", true) == true)
        val name = a.optString("Title").ifBlank { op ?: tr("Colonnina di ricarica", "Charging station") }
        return Charger("ocm" + o.optLong("ID"), LL(lat, lon), name, op, kw, count,
            o.optInt("NumberOfPoints", 0).takeIf { it > 0 } ?: count.values.sum(), tesla, o.optString("UsageCost").takeIf { it.isNotBlank() && it != "null" }, "OCM")
    }

    private suspend fun ocm(params: String, key: String): List<Charger> {
        val url = "https://api.openchargemap.io/v3/poi/?output=json&compact=false&verbose=false&key=${Http.enc(key)}$params"
        val a = org.json.JSONArray(Http.get(url))
        return (0 until a.length()).mapNotNull { runCatching { fromOcm(a.getJSONObject(it)) }.getOrNull() }
    }

    /** Polilinea codificata (precisione 5), come la chiede Open Charge Map. */
    internal fun encode5(pts: List<LL>): String {
        val sb = StringBuilder()
        var pl = 0L; var po = 0L
        fun put(v: Long) { var x = if (v < 0) (v shl 1).inv() else v shl 1; while (x >= 0x20) { sb.append(((0x20L or (x and 0x1fL)) + 63).toInt().toChar()); x = x shr 5 }; sb.append((x + 63).toInt().toChar()) }
        for (p in pts) {
            val la = Math.round(p.lat * 1e5); val lo = Math.round(p.lon * 1e5)
            put(la - pl); put(lo - po); pl = la; po = lo
        }
        return sb.toString()
    }

    /** Unisce le due fonti: a meno di 70 m è la stessa stazione, vince quella con più dati sulla potenza. */
    internal fun merge(a: List<Charger>, b: List<Charger>): List<Charger> {
        if (b.isEmpty()) return a
        val out = ArrayList(b)
        val grid = HashMap<Long, MutableList<Charger>>()
        fun cell(ll: LL) = Math.floor(ll.lat * 500).toLong() * 1_000_000L + Math.floor(ll.lon * 500).toLong()
        b.forEach { grid.getOrPut(cell(it.ll)) { ArrayList() }.add(it) }
        for (c in a) {
            var dup = false
            for (dy in -1..1) for (dx in -1..1) {
                grid[cell(LL(c.ll.lat + dy / 500.0, c.ll.lon + dx / 500.0))]?.forEach { if (Geo.dist(it.ll, c.ll) < 70) dup = true }
            }
            if (!dup) out.add(c)
        }
        return out
    }

    // ---------------- ricerche ----------------

    /** Punti del tracciato a passo di circa [stepM], a partire dalla distanza [fromM] e per al massimo [maxM]. */
    private fun thin(points: List<LL>, stepM: Double, fromIndex: Int, maxM: Double): List<LL> {
        val out = ArrayList<LL>()
        if (points.isEmpty()) return out
        var acc = 0.0
        var prev = points[fromIndex.coerceIn(0, points.lastIndex)]
        out.add(prev)
        for (i in fromIndex + 1 until points.size) {
            acc += Geo.dist(prev, points[i]); prev = points[i]
            if (acc > maxM) break
            if (Geo.dist(out.last(), points[i]) >= stepM) out.add(points[i])
        }
        if (out.last() != prev) out.add(prev)
        return out
    }

    /**
     * Colonnine lungo un percorso (entro [radiusM] dal tracciato). Con [car] chiede solo quelle con prese adatte.
     * Tratti da 250 km per volta; se una fonte non risponde si usa l'altra; se nessuna risponde, errore.
     */
    suspend fun along(points: List<LL>, car: EvCar?, ocmKey: String, radiusM: Int = 2500, fromIndex: Int = 0, maxKm: Double = 1600.0): List<Charger> {
        val line = thin(points, 2000.0, fromIndex, maxKm * 1000)
        if (line.size < 2) return emptyList()
        val key = listOf(String.format(Locale.US, "%.2f,%.2f>%.2f,%.2f", line.first().lat, line.first().lon, line.last().lat, line.last().lon), line.size, radiusM,
            car?.let { if (it.hasDc) "dc" else "ac" } ?: "all", ocmKey.isNotBlank()).joinToString("|")
        load(key, 24 * 3600_000L)?.let { android.util.Log.i("POLAPP", "chargers along: from cache n=${it.size}"); remember(it); return it }
        val chunks = ArrayList<List<LL>>()
        var i = 0
        while (i < line.lastIndex) { val j = min(line.lastIndex, i + 125); chunks.add(line.subList(i, j + 1)); i = j }
        var osm = ArrayList<Charger>(); var osmOk = false
        var oc = ArrayList<Charger>(); var ocOk = false
        var err: Exception? = null
        // prima l'archivio settimanale (veloce, non dipende dai server di ricerca); se manca, OpenStreetMap in tempo reale come prima
        val arch = try { archiveAlong(line, radiusM, car) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.i("POLAPP", "archive along error $e"); null }
        if (arch != null) { osm.addAll(arch); osmOk = true; android.util.Log.i("POLAPP", "chargers along: archive n=${arch.size}") }
        else try { osm.addAll(osmAlong(chunks, radiusM, car)); osmOk = true } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { err = e }
        for (ch in chunks) {
            if (ocmKey.isNotBlank()) try {
                val p = "&polyline=" + Http.enc(encode5(Geo.simplify(ch, 150.0))) + "&distance=" + String.format(Locale.US, "%.1f", radiusM / 1000.0) +
                    "&distanceunit=km&maxresults=1000" + (if (car != null && car.hasDc) "&minpowerkw=40" else "")
                oc.addAll(ocm(p, ocmKey)); ocOk = true
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.i("POLAPP", "ocm along error $e") }
        }
        if (!osmOk && !ocOk) {
            // i server non rispondono: se questo percorso è già stato scaricato in passato si usa quell'elenco
            load(key, 90L * 24 * 3600_000L)?.let { android.util.Log.i("POLAPP", "chargers along: servers down, old cache n=${it.size}"); remember(it); return it }
            throw err ?: java.io.IOException("colonnine non disponibili")
        }
        val all = merge(osm.distinctBy { it.id }, oc.distinctBy { it.id })
        android.util.Log.i("POLAPP", "chargers along: osm=${osm.size} ocm=${oc.size} merged=${all.size} chunks=${chunks.size}")
        remember(all)
        if (all.isNotEmpty()) save(key, all)
        return all
    }

    /** Colonnine attorno a un punto, tutte (anche quelle senza dati sulle prese). */
    suspend fun around(c: LL, radiusM: Int, ocmKey: String): List<Charger> {
        var err: Exception? = null
        val arch = try { archiveAround(c, radiusM) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        if (arch != null) android.util.Log.i("POLAPP", "chargers around: archive n=${arch.size}")
        val osm = arch ?: try { osmAround(c, radiusM) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { err = e; null }
        val oc = if (ocmKey.isBlank()) null else try {
            ocm(String.format(Locale.US, "&latitude=%.5f&longitude=%.5f&distance=%.1f&distanceunit=km&maxresults=300", c.lat, c.lon, radiusM / 1000.0), ocmKey)
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { android.util.Log.i("POLAPP", "ocm around error $e"); null }
        if (osm == null && oc == null) throw err ?: java.io.IOException("colonnine non disponibili")
        val all = merge(osm ?: emptyList(), oc ?: emptyList())
        remember(all)
        return all
    }

    // ---------------- posti liberi in tempo reale (TomTom, facoltativo) ----------------

    private val liveCache = java.util.concurrent.ConcurrentHashMap<String, Live>()

    /** Posti liberi ora in una stazione; null se non c'è la chiave, la stazione non è nota a TomTom o il servizio non risponde. */
    suspend fun live(c: Charger, tomtomKey: String): Live? {
        if (tomtomKey.isBlank()) return null
        liveCache[c.id]?.let { if (System.currentTimeMillis() - it.at < 150_000) return it }
        return runCatching {
            val k = Http.enc(tomtomKey)
            val s = JSONObject(Http.get(String.format(Locale.US,
                "https://api.tomtom.com/search/2/nearbySearch/.json?key=%s&lat=%.6f&lon=%.6f&radius=150&categorySet=7309&limit=5", k, c.ll.lat, c.ll.lon)))
            val rs = s.optJSONArray("results") ?: return@runCatching null
            var id: String? = null
            for (i in 0 until rs.length()) {
                id = rs.getJSONObject(i).optJSONObject("dataSources")?.optJSONObject("chargingAvailability")?.optString("id")?.takeIf { it.isNotBlank() }
                if (id != null) break
            }
            if (id == null) return@runCatching null
            val a = JSONObject(Http.get("https://api.tomtom.com/search/2/chargingAvailability.json?key=$k&chargingAvailability=${Http.enc(id)}"))
            val cs = a.optJSONArray("connectors") ?: return@runCatching null
            var free = 0; var total = 0; var out = 0
            for (i in 0 until cs.length()) {
                val cur = cs.getJSONObject(i).optJSONObject("availability")?.optJSONObject("current") ?: continue
                val f = cur.optInt("available", 0); val o = cur.optInt("outOfService", 0)
                free += f; out += o
                total += f + o + cur.optInt("occupied", 0) + cur.optInt("reserved", 0) + cur.optInt("unknown", 0)
            }
            if (total <= 0) null else Live(free, total, out).also { liveCache[c.id] = it }
        }.onFailure { android.util.Log.i("POLAPP", "live availability error $it") }.getOrNull()
    }
}
