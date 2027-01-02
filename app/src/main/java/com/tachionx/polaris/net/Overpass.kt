package com.tachionx.polaris.net

import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import org.json.JSONObject
import java.io.File
import java.util.Locale

data class SpeedCamera(val id: Long, val ll: LL, val maxspeed: Int?, val direction: Double?, val kind: String)

data class RoadInfo(val name: String?, val ref: String?, val highway: String?, val limit: Int?, val inferred: Boolean, val surface: String?)

data class PoiCategory(val id: String, private val it: String, private val en: String, val emoji: String, val filter: String) {
    val label get() = com.tachionx.polaris.data.tr(it, en)
}

/** Dati OSM in tempo reale tramite Overpass: autovelox, limiti di velocità, punti di interesse. */
object Overpass {
    private val SERVERS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
    )

    val categories = listOf(
        PoiCategory("fuel", "Benzina", "Fuel", "⛽", """["amenity"="fuel"]"""),
        PoiCategory("charge", "Ricarica EV", "EV charging", "🔌", """["amenity"="charging_station"]"""),
        PoiCategory("cafe", "Bar", "Cafés & bars", "☕", """["amenity"~"^(cafe|bar|pub)$"]"""),
        PoiCategory("food", "Ristoranti", "Restaurants", "🍝", """["amenity"~"^(restaurant|fast_food)$"]"""),
        PoiCategory("church", "Chiese", "Churches", "⛪", """["amenity"="place_of_worship"]"""),
        PoiCategory("museum", "Musei", "Museums", "🏛️", """["tourism"~"^(museum|gallery)$"]"""),
        PoiCategory("sight", "Attrazioni", "Sights", "📸", """["tourism"~"^(attraction|viewpoint|artwork)$"]"""),
        PoiCategory("hospital", "Ospedali", "Hospitals", "🏥", """["amenity"~"^(hospital|clinic)$"]"""),
        PoiCategory("pharmacy", "Farmacie", "Pharmacies", "💊", """["amenity"="pharmacy"]"""),
        PoiCategory("super", "Supermercati", "Supermarkets", "🛒", """["shop"~"^(supermarket|convenience)$"]"""),
        PoiCategory("mall", "Centri comm.", "Malls", "🏬", """["shop"~"^(mall|department_store)$"]"""),
        PoiCategory("shop", "Negozi", "Shops", "🛍️", """["shop"]"""),
        PoiCategory("hotel", "Hotel", "Hotels", "🛏️", """["tourism"~"^(hotel|guest_house|hostel|camp_site)$"]"""),
        PoiCategory("parking", "Parcheggi", "Parking", "🅿️", """["amenity"="parking"]"""),
        PoiCategory("atm", "Bancomat", "ATM / banks", "🏧", """["amenity"~"^(atm|bank)$"]"""),
        PoiCategory("station", "Stazioni", "Stations", "🚉", """["railway"~"^(station|halt)$"]"""),
        PoiCategory("police", "Polizia", "Police", "👮", """["amenity"="police"]"""),
        PoiCategory("repair", "Officine", "Repairs", "🔧", """["shop"~"^(car_repair|motorcycle_repair|bicycle|tyres)$"]"""),
        PoiCategory("hair", "Parrucchieri", "Hairdressers", "💈", """["shop"~"^(hairdresser|beauty)$"]"""),
        PoiCategory("craft", "Artigiani", "Tradespeople", "🛠️", """["craft"~"^(plumber|electrician|hvac|carpenter|locksmith|painter|gardener|roofer|builder|glaziery|tiler)$"]"""),
        PoiCategory("inspect", "Revisioni", "Vehicle inspection", "🔍", """["amenity"="vehicle_inspection"]"""),
        PoiCategory("doctor", "Medici", "Doctors", "🩺", """["amenity"~"^(doctors|dentist|veterinary)$"]"""),
        PoiCategory("post", "Poste", "Post offices", "📮", """["amenity"="post_office"]"""),
        PoiCategory("office", "Aziende e uffici", "Companies", "🏢", """["office"]"""),
        PoiCategory("school", "Istituti", "Schools & offices", "🏫", """["amenity"~"^(school|university|college|townhall)$"]"""),
        PoiCategory("water", "Fontanelle", "Drinking water", "🚰", """["amenity"="drinking_water"]"""),
        PoiCategory("toilet", "Bagni", "Toilets", "🚻", """["amenity"="toilets"]"""),
        PoiCategory("shelter", "Rifugi", "Mountain huts", "🏔️", """["tourism"~"^(alpine_hut|wilderness_hut)$"]"""),
        PoiCategory("marina", "Porti", "Marinas", "⚓", """["leisure"~"^(marina|slipway)$"]"""),
    )

    // --- Uso corretto dei server pubblici ---
    // Le richieste di fondo (autovelox, limiti, città vicina) passano una alla volta e, se i server non rispondono,
    // si fermano per un po' invece di riprovare ogni secondo (cosa che li faceva rispondere "troppe richieste" anche alle ricerche dell'utente).
    // Le ricerche chieste dall'utente (urgent) partono subito, saltano i server appena falliti e riprovano fino a 3 giri.
    private val bgGate = kotlinx.coroutines.sync.Mutex()
    @Volatile private var bgBlockedUntil = 0L
    @Volatile private var bgFails = 0
    private val badUntil = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private suspend fun query(q: String, urgent: Boolean = false): JSONObject {
        if (urgent) return attempt(q, rounds = 3)
        if (System.currentTimeMillis() < bgBlockedUntil) throw java.io.IOException("Overpass in pausa")
        bgGate.lock()
        try {
            if (System.currentTimeMillis() < bgBlockedUntil) throw java.io.IOException("Overpass in pausa")
            return try { attempt(q, rounds = 1).also { bgFails = 0 } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
                bgFails = (bgFails + 1).coerceAtMost(5)
                bgBlockedUntil = System.currentTimeMillis() + minOf(300_000L, 15_000L shl (bgFails - 1))
                throw e
            }
        } finally {
            // respiro tra una richiesta di fondo e l'altra: lascia sempre spazio alle ricerche dell'utente
            kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { kotlinx.coroutines.delay(1200) }
            bgGate.unlock()
        }
    }

    private suspend fun attempt(q: String, rounds: Int): JSONObject {
        var last: Exception? = null
        for (r in 0 until rounds) {
            val now = System.currentTimeMillis()
            // prima i server che non hanno appena fallito; se sono tutti "in castigo" si provano comunque
            val order = SERVERS.filter { (badUntil[it] ?: 0) <= now }.ifEmpty { SERVERS }
            for (s in order) {
                val host = s.substringAfter("//").substringBefore('/')
                try {
                    val o = JSONObject(Http.postForm(s, "data", q))
                    val n = o.optJSONArray("elements")?.length() ?: 0
                    val remark = o.optString("remark")
                    android.util.Log.i("POLAPP", "overpass $host n=$n ${remark.take(80)}")
                    // risposta "vuota" con un errore dentro (server sovraccarico, tempo scaduto): non è "nessun risultato"
                    if (n == 0 && remark.isNotBlank()) { last = java.io.IOException("Overpass: " + remark.take(80)); badUntil[s] = System.currentTimeMillis() + 20_000; continue }
                    badUntil.remove(s)
                    return o
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    android.util.Log.i("POLAPP", "overpass $host error ${e.toString().take(90)}")
                    // troppe richieste / sovraccarico: pausa breve; errore di connessione o certificato: pausa lunga
                    val http = e.message?.startsWith("HTTP") == true
                    badUntil[s] = System.currentTimeMillis() + if (http) 12_000 else 180_000
                    last = e
                }
            }
            if (r < rounds - 1) kotlinx.coroutines.delay(1500L * (r + 1))
        }
        throw last ?: Exception("Overpass non raggiungibile")
    }

    /** Richiesta libera chiesta dall'utente (colonnine di ricarica): stesse regole di cortesia delle altre ricerche. */
    suspend fun raw(q: String): JSONObject = query(q, urgent = true)

    private fun bbox(a: LL, b: LL) = String.format(
        Locale.US, "%.5f,%.5f,%.5f,%.5f",
        minOf(a.lat, b.lat), minOf(a.lon, b.lon), maxOf(a.lat, b.lat), maxOf(a.lon, b.lon)
    )

    // ---------------- AUTOVELOX ----------------

    private var cacheDir: File? = null
    fun init(dir: File) { cacheDir = File(dir, "cameras").apply { mkdirs() } }

    /** Celle di 0.5° tenute in cache su disco: funzionano anche senza rete, si aggiornano quando c'è. */
    /**
     * Autovelox attorno a un punto, da due fonti unite: l'archivio settimanale di tutta Europa (subito, anche senza rete)
     * e OpenStreetMap in tempo reale (per le novità degli ultimi giorni). [onFirst] riceve subito quelli dell'archivio.
     */
    suspend fun camerasAround(center: LL, maxAgeMs: Long = 6 * 3600_000L, onFirst: ((List<SpeedCamera>) -> Unit)? = null): List<SpeedCamera> {
        val archive = runCatching { EuropeData.cameras(center) }.getOrNull()
        if (!archive.isNullOrEmpty()) onFirst?.invoke(archive)
        // con l'archivio presente il servizio in tempo reale serve solo per le novità: lo si interroga più di rado
        val live = runCatching { camerasLive(center, if (archive != null) maxOf(maxAgeMs, 48 * 3600_000L) else maxAgeMs) }.getOrDefault(emptyList())
        if (archive.isNullOrEmpty()) return live
        // stesso autovelox nelle due fonti (stesso numero, o stesso punto): una volta sola
        val out = ArrayList(archive)
        val ids = archive.mapTo(HashSet()) { it.id }
        val grid = HashMap<Long, MutableList<LL>>()
        fun key(ll: LL) = Math.floor(ll.lat * 1000).toLong() * 1_000_000L + Math.floor(ll.lon * 1000).toLong()
        archive.forEach { grid.getOrPut(key(it.ll)) { ArrayList() }.add(it.ll) }
        for (c in live) {
            if (c.id in ids) continue
            var dup = false
            for (dy in -1..1) for (dx in -1..1) grid[key(LL(c.ll.lat + dy / 1000.0, c.ll.lon + dx / 1000.0))]?.forEach { if (Geo.dist(it, c.ll) < 20) dup = true }
            if (!dup) out.add(c)
        }
        return out
    }

    private suspend fun camerasLive(center: LL, maxAgeMs: Long): List<SpeedCamera> {
        val cells = ArrayList<Pair<Int, Int>>()
        val ci = Math.floor(center.lat * 2).toInt()
        val cj = Math.floor(center.lon * 2).toInt()
        for (di in -1..1) for (dj in -1..1) cells.add((ci + di) to (cj + dj))
        val out = ArrayList<SpeedCamera>()
        for ((i, j) in cells) out.addAll(cell(i, j, maxAgeMs))
        return out
    }

    private suspend fun cell(i: Int, j: Int, maxAgeMs: Long): List<SpeedCamera> {
        val f = File(cacheDir, "c_${i}_$j.json")
        val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < maxAgeMs
        if (!fresh) {
            runCatching {
                val s = i / 2.0
                val w = j / 2.0
                val bb = String.format(Locale.US, "%.2f,%.2f,%.2f,%.2f", s, w, s + 0.5, w + 0.5)
                val q = """
                    [out:json][timeout:40];
                    (
                      node["highway"="speed_camera"]($bb);
                      node["enforcement"~"maxspeed|average_speed|traffic_signals"]($bb);
                      relation["enforcement"~"maxspeed|average_speed"]($bb);
                    );
                    out body center;
                """.trimIndent()
                val res = query(q)
                f.writeText(res.toString())
            }
        }
        if (!f.exists()) return emptyList()
        return runCatching { parseCameras(JSONObject(f.readText())) }.getOrDefault(emptyList())
    }

    private fun parseCameras(o: JSONObject): List<SpeedCamera> {
        val els = o.optJSONArray("elements") ?: return emptyList()
        val out = ArrayList<SpeedCamera>()
        for (k in 0 until els.length()) {
            val e = els.getJSONObject(k)
            val lat = if (e.has("lat")) e.getDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: continue
            val lon = if (e.has("lon")) e.getDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: continue
            val t = e.optJSONObject("tags") ?: JSONObject()
            val kind = when {
                t.optString("enforcement") == "average_speed" -> com.tachionx.polaris.data.tr("Tutor / velocità media", "Average speed")
                t.optString("enforcement") == "traffic_signals" -> com.tachionx.polaris.data.tr("Semaforo T-red", "Red light camera")
                t.optString("highway") == "speed_camera" || t.optString("enforcement") == "maxspeed" -> com.tachionx.polaris.data.tr("Autovelox", "Speed camera")
                else -> com.tachionx.polaris.data.tr("Controllo", "Enforcement")
            }
            val dir = t.optString("direction").toDoubleOrNull() ?: t.optString("camera:direction").toDoubleOrNull()
            out.add(SpeedCamera(e.getLong("id"), LL(lat, lon), parseMaxspeed(t.optString("maxspeed"), ""), dir, kind))
        }
        return out
    }

    // ---------------- LIMITI DI VELOCITÀ ----------------

    suspend fun roadAt(ll: LL, heading: Double?, country: String): RoadInfo? {
        val q = String.format(
            Locale.US,
            """[out:json][timeout:15];way(around:25,%.6f,%.6f)["highway"~"^(motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link|track|road)$"];out tags geom;""",
            ll.lat, ll.lon
        )
        val els = query(q).optJSONArray("elements") ?: return null
        var best: Pair<Double, JSONObject>? = null
        for (k in 0 until els.length()) {
            val e = els.getJSONObject(k)
            val g = e.optJSONArray("geometry") ?: continue
            var dmin = Double.MAX_VALUE
            var segBearing = 0.0
            for (i in 1 until g.length()) {
                val a = LL(g.getJSONObject(i - 1).getDouble("lat"), g.getJSONObject(i - 1).getDouble("lon"))
                val b = LL(g.getJSONObject(i).getDouble("lat"), g.getJSONObject(i).getDouble("lon"))
                val d = Geo.pointSegment(ll, a, b).first
                if (d < dmin) { dmin = d; segBearing = Geo.bearing(a, b) }
            }
            var score = dmin
            if (heading != null) {
                val diff = Math.abs(Geo.angleDiff(heading, segBearing))
                val aligned = minOf(diff, 180 - diff)
                score += aligned / 6.0
            }
            if (best == null || score < best.first) best = score to e
        }
        val e = best?.second ?: return null
        val t = e.optJSONObject("tags") ?: JSONObject()
        val hw = t.optString("highway")
        val explicit = parseMaxspeed(t.optString("maxspeed"), country)
            ?: parseMaxspeed(t.optString("maxspeed:forward"), country)
            ?: parseMaxspeed(t.optString("zone:maxspeed").ifBlank { t.optString("maxspeed:type") }, country)
        val limit = explicit ?: defaultLimit(hw, country)
        return RoadInfo(
            name = t.optString("name").ifBlank { null },
            ref = t.optString("ref").ifBlank { null },
            highway = hw,
            limit = limit,
            inferred = explicit == null,
            surface = t.optString("surface").ifBlank { null },
        )
    }

    fun parseMaxspeed(raw: String, country: String): Int? {
        val s = raw.trim()
        if (s.isEmpty()) return null
        s.toIntOrNull()?.let { return it }
        Regex("""^(\d+)\s*mph$""").find(s)?.let { return (it.groupValues[1].toInt() * 1.609).toInt() }
        Regex("""^(\d+)""").find(s)?.let { return it.groupValues[1].toInt() }
        val zone = s.uppercase()
        val table = mapOf(
            "IT:URBAN" to 50, "IT:RURAL" to 90, "IT:MOTORWAY" to 130, "IT:TRUNK" to 110,
            "FR:URBAN" to 50, "FR:RURAL" to 80, "FR:MOTORWAY" to 130, "FR:ZONE30" to 30,
            "DE:URBAN" to 50, "DE:RURAL" to 100, "DE:ZONE30" to 30, "DE:LIVING_STREET" to 7,
            "AT:URBAN" to 50, "AT:RURAL" to 100, "AT:MOTORWAY" to 130,
            "CH:URBAN" to 50, "CH:RURAL" to 80, "CH:MOTORWAY" to 120, "CH:TRUNK" to 100,
            "ES:URBAN" to 50, "ES:RURAL" to 90, "ES:MOTORWAY" to 120,
            "NL:URBAN" to 50, "NL:RURAL" to 80, "NL:MOTORWAY" to 100,
            "BE:URBAN" to 50, "BE-VLG:RURAL" to 70, "BE-WAL:RURAL" to 90, "BE:MOTORWAY" to 120,
            "GB:NSL_SINGLE" to 96, "GB:NSL_DUAL" to 112, "GB:MOTORWAY" to 112,
            "PT:URBAN" to 50, "PT:RURAL" to 90, "PT:MOTORWAY" to 120,
        )
        table[zone]?.let { return it }
        if (zone.endsWith(":URBAN")) return 50
        if (zone.endsWith(":LIVING_STREET")) return 10
        if (zone.contains("ZONE30") || zone.endsWith(":30")) return 30
        if (zone == "WALK") return 6
        return null
    }

    private fun defaultLimit(hw: String, country: String): Int? = when (hw) {
        "motorway" -> when (country) { "CH" -> 120; "NL" -> 100; "DE" -> null; "ES", "PT", "BE" -> 120; else -> 130 }
        "motorway_link" -> 80
        "trunk" -> if (country == "IT") 110 else 100
        "primary", "secondary" -> 90
        "tertiary", "unclassified" -> 70
        "residential" -> 50
        "living_street" -> 10
        "service" -> 30
        else -> null
    }

    // ---------------- PUNTI DI INTERESSE ----------------

    suspend fun poisAround(center: LL, cat: PoiCategory, radiusM: Int = 5000): List<Place> {
        val q = "[out:json][timeout:25];(" + statements(cat.filter, String.format(Locale.US, "around:%d,%.6f,%.6f", radiusM, center.lat, center.lon)) + ");out center tags 400;"
        // se ne chiedono molti e si tengono i più vicini: prima il server ne dava 60 a caso, non i 60 più vicini
        return parsePlaces(query(q, urgent = true), cat).sortedBy { Geo.dist(center, it.ll) }.take(80)
    }

    /** POI lungo il percorso: campiona il tracciato e interroga corridoi di ~1,5 km. */
    suspend fun poisAlong(points: List<LL>, cat: PoiCategory, fromIndex: Int = 0, maxKm: Double = 60.0): List<Place> {
        if (points.isEmpty()) return emptyList()
        val sample = ArrayList<LL>()
        var acc = 0.0
        var lastP = points[fromIndex.coerceIn(0, points.lastIndex)]
        sample.add(lastP)
        for (i in fromIndex + 1 until points.size) {
            val d = Geo.dist(lastP, points[i])
            acc += d
            if (acc > maxKm * 1000) break
            if (Geo.dist(sample.last(), points[i]) > 2500) sample.add(points[i])
            lastP = points[i]
        }
        val around = sample.joinToString(",") { String.format(Locale.US, "%.5f,%.5f", it.lat, it.lon) }
        val q = "[out:json][timeout:30];(" + statements(cat.filter, "around:1500,$around") + ");out center tags 80;"
        return parsePlaces(query(q, urgent = true), cat)
    }

    /** Un filtro può avere più alternative separate da " || ": ognuna diventa una coppia nodo/area nella richiesta. */
    private fun statements(filter: String, area: String): String =
        filter.split(" || ").map { it.trim() }.filter { it.isNotEmpty() }.joinToString("") { f -> "node$f($area);way$f($area);" }

    /** Parcheggio gratuito ("free"), a pagamento ("paid") o non indicato (null), dai dati OpenStreetMap. */
    fun parkingFee(tags: Map<String, String>): String? {
        val fee = tags["fee"]?.lowercase()?.trim()
        return when {
            fee == null -> if (tags["parking"] == "multi-storey" || tags["parking"] == "underground") "paid?" else null
            fee == "no" || fee == "free" -> "free"
            else -> "paid"   // yes, importi, fasce orarie ("Mo-Sa 08:00-20:00"): a pagamento almeno in certi orari
        }
    }

    private fun parsePlaces(o: JSONObject, cat: PoiCategory): List<Place> {
        val els = o.optJSONArray("elements") ?: return emptyList()
        val out = ArrayList<Place>()
        for (k in 0 until els.length()) {
            val e = els.getJSONObject(k)
            val lat = if (e.has("lat")) e.getDouble("lat") else e.optJSONObject("center")?.optDouble("lat") ?: continue
            val lon = if (e.has("lon")) e.getDouble("lon") else e.optJSONObject("center")?.optDouble("lon") ?: continue
            val t = e.optJSONObject("tags") ?: JSONObject()
            val tags = HashMap<String, String>()
            t.keys().forEach { key -> tags[key] = t.optString(key) }
            val isParking = tags["amenity"] == "parking"
            // parcheggi privati o riservati: non servono a chi cerca dove lasciare l'auto
            if (isParking && tags["access"] in listOf("private", "no", "permit", "residents", "delivery")) continue
            val name = tags["name"] ?: tags["brand"] ?: tags["operator"] ?: cat.label
            val fee = if (isParking) parkingFee(tags) else null
            val detail = listOfNotNull(
                if (!isParking) null else when (fee) {
                    "free" -> com.tachionx.polaris.data.tr("🟢 Gratuito", "🟢 Free")
                    "paid" -> com.tachionx.polaris.data.tr("💶 A pagamento", "💶 Paid") + (tags["fee"]?.takeIf { it.length > 3 && it != "yes" }?.let { " ($it)" } ?: "")
                    "paid?" -> com.tachionx.polaris.data.tr("💶 Probabilmente a pagamento", "💶 Probably paid")
                    else -> com.tachionx.polaris.data.tr("❔ Tariffa non indicata", "❔ Fee not stated")
                },
                if (!isParking) null else listOfNotNull(
                    if (tags["access"] == "customers") com.tachionx.polaris.data.tr("solo clienti", "customers only") else null,
                    when (tags["parking"]) { "underground" -> com.tachionx.polaris.data.tr("interrato", "underground"); "multi-storey" -> com.tachionx.polaris.data.tr("multipiano", "multi-storey"); else -> null },
                    tags["capacity"]?.toIntOrNull()?.let { com.tachionx.polaris.data.tr("$it posti", "$it spaces") },
                    tags["maxstay"]?.let { com.tachionx.polaris.data.tr("sosta max $it", "max stay $it") },
                ).joinToString(", ").ifBlank { null },
                tags["stars"]?.toIntOrNull()?.takeIf { it in 1..5 }?.let { "★".repeat(it) },
                tags["cuisine"]?.replace(';', ',')?.replace('_', ' ')?.take(28),
                listOfNotNull(tags["addr:street"], tags["addr:housenumber"]).joinToString(" ").ifBlank { null },
                tags["addr:city"],
                tags["opening_hours"]?.let { "⏰ $it" },
            ).joinToString(" · ")
            out.add(Place(name, detail, LL(lat, lon), cat.id, tags))
        }
        return out
    }

    /** Città più grande vicina (per "dove sono"). */
    suspend fun nearestCity(ll: LL): Pair<String, Double>? {
        val q = String.format(
            Locale.US,
            """[out:json][timeout:15];node["place"~"^(city|town)$"](around:40000,%.6f,%.6f);out tags 40;""",
            ll.lat, ll.lon
        )
        val els = query(q).optJSONArray("elements") ?: return null
        var best: Pair<String, Double>? = null
        var bestScore = Double.MAX_VALUE
        for (k in 0 until els.length()) {
            val e = els.getJSONObject(k)
            val t = e.optJSONObject("tags") ?: continue
            val name = t.optString("name")
            if (name.isBlank()) continue
            val d = Geo.dist(ll, LL(e.getDouble("lat"), e.getDouble("lon")))
            val pop = t.optString("population").replace(".", "").toIntOrNull() ?: 20000
            val isCity = t.optString("place") == "city"
            val score = d / (if (isCity) 3.0 else 1.0) / Math.log10(pop.coerceAtLeast(1000).toDouble())
            if (score < bestScore) { bestScore = score; best = name to d }
        }
        return best
    }
}
