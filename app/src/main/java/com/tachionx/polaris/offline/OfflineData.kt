package com.tachionx.polaris.offline

import android.content.Context
import android.util.JsonReader
import android.util.JsonToken
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.Http
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.FormBody
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import kotlin.math.cos
import kotlin.math.min

/** Stato dei dati offline (strade per i percorsi + luoghi per la ricerca) di una mappa offline. */
data class DataStatus(
    val progress: Float = 0f,
    val done: Boolean = false,
    val error: String? = null,
    val running: Boolean = false,
    val level: String = "",
    val nodes: Int = 0,
    val places: Int = 0,
    val bytes: Long = 0,
)

/**
 * Dati offline per percorsi e ricerca, scaricati da OpenStreetMap (Overpass) insieme alle mappe offline.
 * Il livello di dettaglio dipende dalla superficie, per restare leggeri:
 * · piccola: tutte le strade, sentieri e piste ciclabili + indirizzi civici
 * · media: strade principali e residenziali · grande / lunghi percorsi: rete principale.
 */
object OfflineData {
    private lateinit var root: File
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val jobs = HashMap<String, Job>()
    private val autoRetries = HashMap<String, Int>()
    private val _status = MutableStateFlow<Map<String, DataStatus>>(emptyMap())
    val status: StateFlow<Map<String, DataStatus>> = _status

    private val SERVERS = listOf(
        "https://overpass-api.de/api/interpreter",
        "https://overpass.private.coffee/api/interpreter",
        "https://maps.mail.ru/osm/tools/overpass/api/interpreter",
    )

    const val FULL = "motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|service|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link|track|path|footway|cycleway|pedestrian|steps|bridleway"
    const val MEDIUM = "motorway|trunk|primary|secondary|tertiary|unclassified|residential|living_street|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link"
    const val MAIN = "motorway|trunk|primary|secondary|tertiary|unclassified|motorway_link|trunk_link|primary_link|secondary_link|tertiary_link"

    fun init(ctx: Context) {
        root = File(ctx.filesDir, "offline").apply { mkdirs() }
        // stato dei pacchetti già scaricati
        val m = HashMap<String, DataStatus>()
        root.listFiles()?.forEach { d ->
            val meta = runCatching { JSONObject(File(d, "meta.json").readText()) }.getOrNull() ?: return@forEach
            m[d.name] = DataStatus(if (meta.optBoolean("done")) 1f else 0f, meta.optBoolean("done"),
                if (meta.optBoolean("done")) null else tr("Interrotto: tocca Riprova", "Interrupted: tap Retry"),
                false, meta.optString("level"), meta.optInt("nodes"), meta.optInt("places"), dirSize(d))
        }
        _status.value = m
        // riprende da solo i download interrotti (app chiusa, rete assente, server occupato)
        val pending = m.filterValues { !it.done }.keys.toList()
        if (pending.isNotEmpty()) scope.launch {
            delay(15_000)
            for (p in pending) { while (!Http.online()) delay(30_000); if (_status.value[p]?.running != true) start(p) }
        }
    }

    fun dir(pack: String) = File(root, pack)
    private fun dirSize(d: File) = d.listFiles()?.sumOf { it.length() } ?: 0L
    private fun set(pack: String, f: (DataStatus) -> DataStatus) {
        synchronized(this) { _status.value = _status.value + (pack to f(_status.value[pack] ?: DataStatus())) }
    }

    /** Pacchetti pronti: copertura (poligoni) e file. */
    data class Pack(val id: String, val polys: List<List<LL>>, val dir: File)

    fun readyPacks(): List<Pack> {
        if (!::root.isInitialized) return emptyList()
        return root.listFiles()?.mapNotNull { d ->
            val meta = runCatching { JSONObject(File(d, "meta.json").readText()) }.getOrNull() ?: return@mapNotNull null
            if (!meta.optBoolean("done")) return@mapNotNull null
            Pack(d.name, polysFrom(meta.optJSONArray("cover")), d)
        } ?: emptyList()
    }

    private fun polysFrom(a: JSONArray?): List<List<LL>> {
        if (a == null) return emptyList()
        return (0 until a.length()).map { i ->
            val r = a.getJSONArray(i)
            (0 until r.length() / 2).map { k -> LL(r.getDouble(2 * k), r.getDouble(2 * k + 1)) }
        }
    }

    fun covers(p: Pack, ll: LL): Boolean = p.polys.any { com.tachionx.polaris.map.OfflineShapes.inside(ll, it) }

    fun delete(pack: String) {
        jobs.remove(pack)?.cancel()
        dir(pack).deleteRecursively()
        synchronized(this) { _status.value = _status.value - pack }
        OfflineRouter.forget(pack)
        OfflineSearch.forget(pack)
    }

    // ------------------------------------------------------------------ download

    /**
     * Avvia il download per una mappa offline. [cover] = area coperta (per sapere quando usarla),
     * [cells] = riquadri (s, w, n, e) da interrogare, [areaKm2]/[routeKm] scelgono il livello di dettaglio.
     */
    fun download(pack: String, cover: List<List<LL>>, cells: List<DoubleArray>, areaKm2: Double, routeKm: Double?) {
        val roads: String
        val addresses: Boolean
        val level: String
        when {
            routeKm != null && routeKm > 300 -> { roads = MAIN; addresses = false; level = tr("rete principale", "main roads") }
            routeKm != null -> { roads = MEDIUM; addresses = false; level = tr("strade principali e urbane", "main and urban roads") }
            areaKm2 <= 2_500 -> { roads = FULL; addresses = areaKm2 <= 1_200; level = tr("tutte le strade e i sentieri", "all roads and trails") + if (addresses) tr(" + civici", " + house numbers") else "" }
            areaKm2 <= 15_000 -> { roads = MEDIUM; addresses = false; level = tr("strade principali e urbane", "main and urban roads") }
            else -> { roads = MAIN; addresses = false; level = tr("rete principale", "main roads") }
        }
        val d = dir(pack).apply { mkdirs() }
        val meta = JSONObject().put("done", false).put("level", level)
            .put("cover", JSONArray(cover.map { r -> JSONArray(r.flatMap { listOf(it.lat, it.lon) }) }))
            .put("cells", JSONArray(cells.map { JSONArray(it.toList()) })).put("roads", roads).put("addr", addresses)
        File(d, "meta.json").writeText(meta.toString())
        start(pack)
    }

    /** Riprende un download interrotto (stessi parametri salvati). */
    fun retry(pack: String) { autoRetries.remove(pack); start(pack) }

    private fun start(pack: String) {
        val d = dir(pack)
        val meta = runCatching { JSONObject(File(d, "meta.json").readText()) }.getOrNull() ?: return
        val cellsA = meta.getJSONArray("cells")
        val cells = (0 until cellsA.length()).map { i -> val c = cellsA.getJSONArray(i); DoubleArray(4) { c.getDouble(it) } }
        val roads = meta.getString("roads")
        val addr = meta.optBoolean("addr")
        jobs[pack]?.cancel()
        set(pack) { DataStatus(level = meta.optString("level"), running = true) }
        jobs[pack] = scope.launch {
            try {
                val b = GraphBuilder()
                val idx = IndexBuilder()
                cells.forEachIndexed { i, c ->
                    if (!isActive) return@launch
                    val bbox = String.format(java.util.Locale.US, "%.5f,%.5f,%.5f,%.5f", c[0], c[1], c[2], c[3])
                    val q1 = "[out:json][timeout:180];way[\"highway\"~\"^($roads)$\"][\"service\"!~\"parking_aisle|driveway|drive-through\"][\"area\"!=\"yes\"]($bbox);out body qt;>;out skel qt;"
                    val waitMsg: (String) -> Unit = { m -> set(pack) { it.copy(error = null, level = meta.optString("level") + " · " + m) } }
                    query(q1, waitMsg) { r -> b.read(r) }
                    val poi = if (roads == FULL) "nwr[\"name\"][\"amenity\"]($bbox);nwr[\"name\"][\"tourism\"]($bbox);nwr[\"name\"][\"shop\"]($bbox);nwr[\"name\"][\"leisure\"]($bbox);nwr[\"name\"][\"historic\"]($bbox);nwr[\"name\"][\"natural\"~\"peak|beach|bay|cape|volcano|spring\"]($bbox);"
                    else "nwr[\"name\"][\"amenity\"~\"^(fuel|hospital|pharmacy|police|charging_station|parking|townhall)$\"]($bbox);nwr[\"name\"][\"tourism\"]($bbox);"
                    val q2 = "[out:json][timeout:180];(node[\"place\"~\"^(city|town|village|hamlet|suburb|quarter|neighbourhood|locality|isolated_dwelling|island)$\"]($bbox);$poi" +
                        (if (addr) "nwr[\"addr:housenumber\"][\"addr:street\"]($bbox);" else "") + ");out tags center qt;"
                    query(q2, waitMsg) { r -> idx.read(r) }
                    set(pack) { it.copy(level = meta.optString("level")) }
                    if (b.nodeCount > 3_000_000) throw IOException(tr("Area troppo grande per i percorsi offline", "Area too large for offline routing"))
                    set(pack) { it.copy(progress = (i + 1f) / cells.size * 0.95f, nodes = b.nodeCount, places = idx.size) }
                    delay(300) // rispetto per il server pubblico
                }
                // strade come voci di ricerca (una per nome e zona)
                b.streetEntries { name, ll -> idx.addStreet(name, ll) }
                b.write(File(d, "graph.bin.gz"))
                idx.write(File(d, "index.tsv.gz"))
                meta.put("done", true).put("nodes", b.nodeCount).put("places", idx.size)
                File(d, "meta.json").writeText(meta.toString())
                OfflineRouter.forget(pack); OfflineSearch.forget(pack)
                set(pack) { it.copy(progress = 1f, done = true, running = false, error = null, nodes = b.nodeCount, places = idx.size, bytes = dirSize(d)) }
                android.util.Log.i("POLAPP", "offline data done $pack nodes=${b.nodeCount} places=${idx.size} bytes=${dirSize(d)}")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Throwable) {
                val tries = (autoRetries[pack] ?: 0) + 1
                autoRetries[pack] = tries
                val again = tries <= 4
                set(pack) { it.copy(running = false, error = tr("server non raggiungibile", "server unreachable") +
                    if (again) tr(" · riprovo da solo tra ${5 * tries} min", " · retrying in ${5 * tries} min") else "") }
                android.util.Log.w("POLAPP", "offline data error $pack: $e")
                // nuovo tentativo automatico (i server pubblici a volte sono saturi), con attese crescenti
                if (again) scope.launch {
                    delay(5 * 60_000L * tries)
                    while (!Http.online()) delay(30_000)
                    if (_status.value[pack]?.done != true && _status.value[pack]?.running != true && dir(pack).exists()) start(pack)
                }
            }
        }
    }

    /**
     * Interroga Overpass in streaming (niente JSON enorme in memoria). Rispetto dei server pubblici:
     * una richiesta alla volta, attese crescenti quando sono occupati, server alternativi.
     * Le pagine d'errore (HTML/testo, anche con HTTP 200) sono riconosciute e ritentate.
     */
    private suspend fun query(q: String, onWait: (String) -> Unit = {}, read: (JsonReader) -> Unit) {
        var last: Exception? = null
        var wait = 4_000L
        for (attempt in 0 until 10) {
            val url = SERVERS[attempt % SERVERS.size]
            try {
                val req = Request.Builder().url(url).post(FormBody.Builder().add("data", q).build()).build()
                Http.client.newBuilder().readTimeout(200, java.util.concurrent.TimeUnit.SECONDS).build().newCall(req).execute().use { r ->
                    val body = r.body ?: throw IOException("Overpass: risposta vuota")
                    val br = java.io.BufferedReader(body.charStream(), 1 shl 16)
                    br.mark(4096)
                    val head = CharArray(4096).let { buf -> val n = br.read(buf); if (n > 0) String(buf, 0, n) else "" }
                    br.reset()
                    if (!r.isSuccessful || !head.trimStart().startsWith("{")) {
                        val msg = Regex("Error</strong>:([^<]*)").find(head)?.groupValues?.get(1)?.trim()
                            ?: head.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.removePrefix("#")?.trim() ?: "HTTP ${r.code}"
                        throw IOException("Overpass ${r.code}: ${msg.take(80)}")
                    }
                    JsonReader(br).use { read(it) }
                }
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                last = e
                onWait(tr("server occupato, riprovo…", "server busy, retrying…"))
                delay(wait)
                wait = (wait * 2).coerceAtMost(90_000L)
            }
        }
        throw last ?: IOException("Overpass")
    }

    /** Scorre gli "elements" della risposta Overpass. */
    internal fun elements(r: JsonReader, f: (El) -> Unit) {
        r.beginObject()
        while (r.hasNext()) {
            if (r.nextName() != "elements") { r.skipValue(); continue }
            r.beginArray()
            while (r.hasNext()) f(El.read(r))
            r.endArray()
        }
        r.endObject()
    }

    internal class El {
        var type = ""; var id = 0L; var lat = Double.NaN; var lon = Double.NaN
        var nodes: LongArray? = null; var tags: HashMap<String, String>? = null

        companion object {
            fun read(r: JsonReader): El {
                val e = El()
                r.beginObject()
                while (r.hasNext()) {
                    when (r.nextName()) {
                        "type" -> e.type = r.nextString()
                        "id" -> e.id = r.nextLong()
                        "lat" -> e.lat = r.nextDouble()
                        "lon" -> e.lon = r.nextDouble()
                        "center" -> { r.beginObject(); while (r.hasNext()) when (r.nextName()) { "lat" -> e.lat = r.nextDouble(); "lon" -> e.lon = r.nextDouble(); else -> r.skipValue() }; r.endObject() }
                        "nodes" -> { val l = ArrayList<Long>(); r.beginArray(); while (r.hasNext()) l.add(r.nextLong()); r.endArray(); e.nodes = l.toLongArray() }
                        "tags" -> {
                            val t = HashMap<String, String>()
                            r.beginObject(); while (r.hasNext()) { val k = r.nextName(); if (r.peek() == JsonToken.STRING) t[k] = r.nextString() else r.skipValue() }; r.endObject()
                            e.tags = t
                        }
                        else -> r.skipValue()
                    }
                }
                r.endObject()
                return e
            }
        }
    }

    // ------------------------------------------------------------------ celle

    /** Riquadri di interrogazione (s, w, n, e) per un'area. */
    fun cellsFor(s: Double, w: Double, n: Double, e: Double, step: Double, keep: (DoubleArray) -> Boolean = { true }): List<DoubleArray> {
        val out = ArrayList<DoubleArray>()
        var la = s
        while (la < n) {
            var lo = w
            while (lo < e) {
                val c = doubleArrayOf(la, lo, min(la + step, n), min(lo + step, e))
                if (keep(c)) out.add(c)
                lo += step
            }
            la += step
        }
        return out
    }

    fun bboxOf(poly: List<LL>): DoubleArray = doubleArrayOf(poly.minOf { it.lat }, poly.minOf { it.lon }, poly.maxOf { it.lat }, poly.maxOf { it.lon })

    fun areaKm2(s: Double, w: Double, n: Double, e: Double): Double =
        (n - s) * 111.32 * (e - w) * 111.32 * cos(Math.toRadians((s + n) / 2))

    /** Passo delle celle secondo la densità di dati attesa. */
    fun stepFor(areaKm2: Double, routeKm: Double?): Double = when {
        routeKm != null -> 0.5
        areaKm2 <= 2_500 -> 0.12
        areaKm2 <= 15_000 -> 0.3
        else -> 0.6
    }

}
