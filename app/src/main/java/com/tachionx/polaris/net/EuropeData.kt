package com.tachionx.polaris.net

import com.tachionx.polaris.data.tr
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Archivio di Polaris con autovelox e colonnine di ricarica di tutta Europa (dati OpenStreetMap), rifatto ogni settimana
 * nel repository Polaris-Live. Sono file semplici, uno per grado di latitudine/longitudine: si scaricano in un attimo,
 * restano sul telefono (valgono anche senza rete) e non dipendono dai server di ricerca, a volte saturi.
 * Se l'archivio non è raggiungibile e sul telefono non c'è ancora niente, le funzioni restituiscono null e l'app usa
 * le fonti in tempo reale come prima.
 */
object EuropeData {
    private val BASES = listOf(
        "https://tachionx2.github.io/Polaris-Live/data/",
        "https://raw.githubusercontent.com/tachionx2/Polaris-Live/main/data/",
    )
    private var dir: File? = null
    fun init(files: File) { dir = File(files, "europe").apply { mkdirs() } }

    class Index(val date: String, val dateMs: Long, val cam: Set<String>, val ev: Set<String>, val fast: Int, val camCount: Int, val evCount: Int)

    @Volatile private var index: Index? = null
    @Volatile private var indexChecked = 0L
    private val gate = Mutex()

    private suspend fun fetch(name: String): String {
        var last: Exception? = null
        for (b in BASES) try { return Http.get(b + name) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { last = e }
        throw last ?: java.io.IOException("archivio non raggiungibile")
    }

    private fun parseIndex(text: String): Index? = runCatching {
        val o = JSONObject(text)
        fun cells(k: String): Set<String> = o.optJSONObject(k)?.optJSONArray("cells")?.let { a -> (0 until a.length()).map { a.getString(it) }.toHashSet() } ?: emptySet()
        val date = o.optString("date")
        val ms = runCatching { java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).apply { timeZone = java.util.TimeZone.getTimeZone("UTC") }.parse(date)!!.time }.getOrDefault(0L)
        Index(date, ms, cells("cam"), cells("ev"), o.optJSONObject("ev")?.optInt("fast") ?: 0, o.optJSONObject("cam")?.optInt("n") ?: 0, o.optJSONObject("ev")?.optInt("n") ?: 0)
            .takeIf { it.cam.isNotEmpty() || it.ev.isNotEmpty() }
    }.getOrNull()

    /** Indice dell'archivio: da memoria, dal telefono, e rinfrescato dalla rete al massimo ogni 12 ore. */
    suspend fun index(): Index? = gate.withLock {
        val d = dir ?: return@withLock null
        val f = File(d, "index.json")
        if (index == null && f.exists()) index = withContext(Dispatchers.IO) { parseIndex(f.readText()) }
        val now = System.currentTimeMillis()
        val stale = !f.exists() || now - f.lastModified() > 12 * 3600_000L
        if (stale && now - indexChecked > 10 * 60_000L && Http.online()) {
            indexChecked = now
            runCatching {
                val text = fetch("index.json")
                parseIndex(text)?.let { i -> withContext(Dispatchers.IO) { f.writeText(text) }; index = i }
            }.onFailure { android.util.Log.i("POLAPP", "europe index error $it") }
        }
        index
    }

    /** Un file dell'archivio: quello sul telefono se è dell'ultima edizione, altrimenti lo scarica; senza rete vale quello vecchio. */
    private suspend fun file(name: String, idx: Index): File? {
        val d = dir ?: return null
        val f = File(d, name.replace('/', '_'))
        val fresh = f.exists() && f.lastModified() >= idx.dateMs
        if (fresh || !Http.online()) return f.takeIf { it.exists() }
        return try {
            val text = fetch(name)
            withContext(Dispatchers.IO) {
                val tmp = File(d, f.name + ".part")
                tmp.writeText(text)
                if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            }
            f
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) {
            android.util.Log.i("POLAPP", "europe file $name error $e")
            f.takeIf { it.exists() }
        }
    }

    private fun cellOf(lat: Double, lon: Double) = "${Math.floor(lat).toInt()}_${Math.floor(lon).toInt()}"

    /** Celle (un grado) toccate da un punto con un margine in gradi. */
    private fun cellsAround(c: LL, margin: Double): Set<String> {
        val out = LinkedHashSet<String>()
        for (la in listOf(c.lat - margin, c.lat + margin)) for (lo in listOf(c.lon - margin, c.lon + margin)) out.add(cellOf(la, lo))
        return out
    }

    private fun cellsAlong(line: List<LL>, margin: Double): Set<String> {
        val out = LinkedHashSet<String>()
        for (p in line) out.addAll(cellsAround(p, margin))
        return out
    }

    /** Righe di un file (una per elemento, come le scrive l'archivio), senza caricare tutto in memoria. */
    private inline fun rows(f: File, use: (JSONArray) -> Unit, keep: (Double, Double) -> Boolean) {
        f.bufferedReader().useLines { lines ->
            for (raw in lines) {
                val s = raw.trim().trimEnd(',')
                if (s.length < 8 || s[0] != '[') continue
                // latitudine e longitudine sono il secondo e il terzo valore: si guardano prima di leggere tutta la riga
                val a = s.indexOf(','); val b = s.indexOf(',', a + 1); val c = s.indexOf(',', b + 1)
                if (a < 0 || b < 0 || c < 0) continue
                val lat = s.substring(a + 1, b).toDoubleOrNull() ?: continue
                val lon = s.substring(b + 1, c).toDoubleOrNull() ?: continue
                if (!keep(lat, lon)) continue
                runCatching { use(JSONArray(s)) }
            }
        }
    }

    // ------------------------------ autovelox ------------------------------

    private fun kindName(k: Int) = when (k) {
        1 -> tr("Tutor / velocità media", "Average speed")
        2 -> tr("Semaforo T-red", "Red light camera")
        0 -> tr("Autovelox", "Speed camera")
        else -> tr("Controllo", "Enforcement")
    }

    /** Autovelox attorno a un punto (circa 45 km per lato); null se l'archivio non è disponibile. */
    suspend fun cameras(center: LL): List<SpeedCamera>? {
        val idx = index() ?: return null
        val out = ArrayList<SpeedCamera>()
        for (c in cellsAround(center, 0.45)) {
            if (c !in idx.cam) continue
            val f = file("cam/$c.json", idx) ?: return null
            withContext(Dispatchers.IO) {
                rows(f, { r ->
                    out.add(SpeedCamera(r.getLong(0), LL(r.getDouble(1), r.getDouble(2)), r.optInt(3).takeIf { it > 0 }, r.optInt(4, -1).takeIf { it >= 0 }?.toDouble(), kindName(r.optInt(5))))
                }) { _, _ -> true }
            }
        }
        return out
    }

    /** Scarica in anticipo gli autovelox lungo un percorso, così ci sono anche dove poi manca la rete. */
    suspend fun prefetchCameras(points: List<LL>) {
        val idx = index() ?: return
        val line = ArrayList<LL>()
        for (p in points) if (line.isEmpty() || Geo.dist(line.last(), p) > 15_000) line.add(p)
        points.lastOrNull()?.let { line.add(it) }
        for (c in cellsAlong(line, 0.3).take(120)) if (c in idx.cam) file("cam/$c.json", idx)
    }

    // ------------------------------ colonnine ------------------------------

    /** Una riga dell'archivio colonnine, già letta: i campi sono descritti in Polaris-Live/tools/build_data.py. */
    class EvRow(val r: JSONArray) {
        val id: String get() = r.getString(0)
        val ll get() = LL(r.getDouble(1), r.getDouble(2))
    }

    /** Colonnine rapide (CCS/CHAdeMO) d'Europa dentro un riquadro; null se l'archivio non è disponibile. */
    suspend fun fastChargers(south: Double, west: Double, north: Double, east: Double): List<EvRow>? {
        val idx = index() ?: return null
        if (idx.fast <= 0) return null
        val f = file("ev-fast.json", idx) ?: return null
        return withContext(Dispatchers.IO) {
            val out = ArrayList<EvRow>()
            rows(f, { out.add(EvRow(it)) }) { la, lo -> la in south..north && lo in west..east }
            out
        }
    }

    /** Tutte le colonnine vicine a una linea (o a un punto): celle toccate con [marginDeg] di margine; null se l'archivio non è disponibile. */
    suspend fun chargersNear(line: List<LL>, marginDeg: Double): List<EvRow>? {
        val idx = index() ?: return null
        if (idx.ev.isEmpty()) return null
        val out = ArrayList<EvRow>()
        for (c in cellsAlong(line, marginDeg).take(150)) {
            if (c !in idx.ev) continue
            val f = file("ev/$c.json", idx) ?: return null
            withContext(Dispatchers.IO) { rows(f, { out.add(EvRow(it)) }) { _, _ -> true } }
        }
        return out
    }

    /** Riassunto per le Opzioni: data dell'archivio e quanti elementi contiene. */
    fun summary(): String? = index?.let { tr("Archivio Europa del ${it.date}: ${it.camCount} autovelox, ${it.evCount} colonnine", "Europe archive of ${it.date}: ${it.camCount} cameras, ${it.evCount} chargers") }
}
