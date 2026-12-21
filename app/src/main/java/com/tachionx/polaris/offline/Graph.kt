package com.tachionx.polaris.offline

import android.util.JsonReader
import com.tachionx.polaris.util.LL
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlin.math.cos
import kotlin.math.sqrt

/** Mappa long→int ad indirizzamento aperto: pochi MB anche con milioni di nodi. */
internal class LongIntMap(cap: Int = 1 shl 16) {
    private var keys = LongArray(cap) { EMPTY }
    private var vals = IntArray(cap)
    var size = 0; private set

    fun get(k: Long): Int {
        var i = slot(k, keys.size)
        while (true) { val x = keys[i]; if (x == EMPTY) return -1; if (x == k) return vals[i]; i = (i + 1) and (keys.size - 1) }
    }

    fun put(k: Long, v: Int) {
        if (size * 10 >= keys.size * 6) grow()
        var i = slot(k, keys.size)
        while (true) {
            val x = keys[i]
            if (x == EMPTY) { keys[i] = k; vals[i] = v; size++; return }
            if (x == k) { vals[i] = v; return }
            i = (i + 1) and (keys.size - 1)
        }
    }

    private fun grow() {
        val ok = keys; val ov = vals
        keys = LongArray(ok.size * 2) { EMPTY }; vals = IntArray(ok.size * 2); size = 0
        for (i in ok.indices) if (ok[i] != EMPTY) put(ok[i], ov[i])
    }

    private fun slot(k: Long, n: Int): Int { var h = k * -0x61c8864680b583ebL; h = h xor (h ushr 29); return (h.toInt()) and (n - 1) }

    companion object { const val EMPTY = Long.MIN_VALUE }
}

/** Classi di strada (indice = codice salvato). */
internal object Hw {
    val names = arrayOf("motorway", "trunk", "primary", "secondary", "tertiary", "unclassified", "residential", "living_street", "service",
        "motorway_link", "trunk_link", "primary_link", "secondary_link", "tertiary_link", "track", "path", "footway", "cycleway", "pedestrian", "steps", "bridleway")
    val code = names.withIndex().associate { it.value to it.index }
    const val MOTORWAY = 0; const val TRUNK = 1; const val TRACK = 14; const val STEPS = 19
    fun isLink(c: Int) = c in 9..13
    fun isMotorwayLike(c: Int) = c == 0 || c == 9

    // bit dei flag
    const val ROUNDABOUT = 1; const val TOLL = 2; const val UNPAVED = 4; const val NO_CAR = 8; const val NO_BIKE = 16; const val NO_FOOT = 32; const val FERRY = 64
}

/** Costruisce il grafo stradale mentre arrivano i dati (deduplica vie e nodi tra le celle). */
internal class GraphBuilder {
    private val nodeIdx = LongIntMap(1 shl 18)
    private var lat = IntArray(1 shl 16); private var lon = IntArray(1 shl 16)
    var nodeCount = 0; private set
    private val seenWays = HashSet<Long>()
    private val wayNodes = ArrayList<IntArray>()
    private val wayCls = ArrayList<Byte>(); private val wayOne = ArrayList<Byte>(); private val waySpeed = ArrayList<Byte>()
    private val wayFlags = ArrayList<Byte>(); private val wayName = ArrayList<Int>()
    private val names = ArrayList<String>(); private val nameIdx = HashMap<String, Int>()

    fun read(r: JsonReader) {
        val pending = ArrayList<Pair<OfflineData.El, LongArray>>()
        OfflineData.elements(r) { e ->
            when (e.type) {
                "way" -> if (seenWays.add(e.id)) e.nodes?.let { pending.add(e to it) }
                "node" -> if (nodeIdx.get(e.id) < 0 && !e.lat.isNaN()) {
                    if (nodeCount == lat.size) { lat = lat.copyOf(lat.size * 2); lon = lon.copyOf(lon.size * 2) }
                    lat[nodeCount] = Math.round(e.lat * 1e6).toInt(); lon[nodeCount] = Math.round(e.lon * 1e6).toInt()
                    nodeIdx.put(e.id, nodeCount); nodeCount++
                }
            }
        }
        for ((e, ids) in pending) addWay(e.tags ?: emptyMap(), ids)
    }

    private fun addWay(t: Map<String, String>, ids: LongArray) {
        val cls = Hw.code[t["highway"]] ?: return
        val idx = ids.map { nodeIdx.get(it) }.filter { it >= 0 }.toIntArray()
        if (idx.size < 2) return
        var one = when (t["oneway"]) { "yes", "1", "true" -> 1; "-1", "reverse" -> -1; "no", "false", "0" -> 0; else -> -2 }
        val round = t["junction"] == "roundabout" || t["junction"] == "circular"
        if (one == -2) one = if (round || cls == Hw.MOTORWAY || cls == 9) 1 else 0
        var flags = 0
        if (round) flags = flags or Hw.ROUNDABOUT
        if (t["toll"] == "yes") flags = flags or Hw.TOLL
        val surf = t["surface"] ?: ""
        if (surf in UNPAVED || cls == Hw.TRACK && t["tracktype"] != "grade1") flags = flags or Hw.UNPAVED
        val acc = t["access"]
        val closed = acc == "no" || acc == "private"
        fun no(k: String, base: Boolean) = when (t[k]) { "no", "private" -> true; "yes", "designated", "permissive", "destination" -> false; else -> base }
        if (no("motor_vehicle", no("motorcar", closed || no("vehicle", false)))) flags = flags or Hw.NO_CAR
        if (no("bicycle", closed)) flags = flags or Hw.NO_BIKE
        if (no("foot", closed)) flags = flags or Hw.NO_FOOT
        val sp = parseSpeed(t["maxspeed"])
        val name = (t["name"] ?: t["ref"] ?: "").trim()
        val ni = if (name.isEmpty()) -1 else nameIdx.getOrPut(name) { names.add(name); names.size - 1 }
        wayNodes.add(idx); wayCls.add(cls.toByte()); wayOne.add(one.toByte()); waySpeed.add(sp.coerceIn(0, 127).toByte())
        wayFlags.add(flags.toByte()); wayName.add(ni)
    }

    private fun parseSpeed(s: String?): Int {
        if (s == null) return 0
        val n = Regex("\\d+").find(s)?.value?.toIntOrNull() ?: return when (s.lowercase()) {
            "it:urban", "fr:urban", "de:urban", "ch:urban", "es:urban", "at:urban" -> 50
            "it:rural", "fr:rural", "es:rural" -> 90; "de:rural", "at:rural", "ch:rural" -> 100
            "it:motorway", "fr:motorway", "es:motorway", "at:motorway" -> 130; "ch:motorway" -> 120; "walk" -> 6
            else -> 0
        }
        return if (s.contains("mph")) (n * 1.609).toInt() else n
    }

    /** Una voce di ricerca per ogni nome di strada e zona (~1 km). */
    fun streetEntries(add: (String, LL) -> Unit) {
        val seen = HashSet<String>()
        for (w in wayNodes.indices) {
            val ni = wayName[w]
            if (ni < 0 || wayCls[w].toInt() >= 14) continue
            val mid = wayNodes[w][wayNodes[w].size / 2]
            val ll = LL(lat[mid] / 1e6, lon[mid] / 1e6)
            val key = names[ni] + "|" + (ll.lat * 100).toInt() + "|" + (ll.lon * 100).toInt()
            if (seen.add(key)) add(names[ni], ll)
        }
    }

    fun write(f: File) {
        DataOutputStream(BufferedOutputStream(GZIPOutputStream(f.outputStream()), 1 shl 16)).use { o ->
            o.writeInt(0x504C4731) // "PLG1"
            o.writeInt(nodeCount)
            for (i in 0 until nodeCount) { o.writeInt(lat[i]); o.writeInt(lon[i]) }
            o.writeInt(names.size); names.forEach { o.writeUTF(it.take(200)) }
            o.writeInt(wayNodes.size)
            for (w in wayNodes.indices) {
                o.writeByte(wayCls[w].toInt()); o.writeByte(wayOne[w].toInt()); o.writeByte(waySpeed[w].toInt()); o.writeByte(wayFlags[w].toInt())
                o.writeInt(wayName[w]); val n = wayNodes[w]; o.writeInt(n.size); n.forEach { o.writeInt(it) }
            }
        }
    }

    companion object {
        val UNPAVED = setOf("unpaved", "gravel", "dirt", "ground", "grass", "sand", "mud", "earth", "fine_gravel", "pebblestone", "rock", "woodchips", "salt", "snow", "ice")
    }
}

/** Grafo caricato: coordinate dei nodi + adiacenze compatte (CSR) con la via di ciascun arco. */
internal class Graph(
    val lat: IntArray, val lon: IntArray,
    val names: Array<String>,
    val cls: ByteArray, val one: ByteArray, val speed: ByteArray, val flags: ByteArray, val name: IntArray,
    /** archi in uscita: off[i] until off[i+1] */
    val off: IntArray, val to: IntArray, val way: IntArray, val len: FloatArray, val forward: BooleanArray,
) {
    val n get() = lat.size
    fun ll(i: Int) = LL(lat[i] / 1e6, lon[i] / 1e6)
    /** Numero di vie diverse che toccano il nodo (incrocio se > 2 direzioni). */
    fun degree(i: Int): Int = off[i + 1] - off[i]

    companion object {
        fun load(f: File): Graph {
            DataInputStream(BufferedInputStream(GZIPInputStream(f.inputStream()), 1 shl 16)).use { r ->
                require(r.readInt() == 0x504C4731)
                val n = r.readInt()
                val lat = IntArray(n); val lon = IntArray(n)
                for (i in 0 until n) { lat[i] = r.readInt(); lon[i] = r.readInt() }
                val names = Array(r.readInt()) { r.readUTF() }
                val wc = r.readInt()
                val cls = ByteArray(wc); val one = ByteArray(wc); val sp = ByteArray(wc); val fl = ByteArray(wc); val nm = IntArray(wc)
                val wn = arrayOfNulls<IntArray>(wc)
                val deg = IntArray(n + 1)
                for (w in 0 until wc) {
                    cls[w] = r.readByte(); one[w] = r.readByte(); sp[w] = r.readByte(); fl[w] = r.readByte(); nm[w] = r.readInt()
                    val k = r.readInt(); val a = IntArray(k) { r.readInt() }; wn[w] = a
                    for (j in 0 until k - 1) { deg[a[j]]++; deg[a[j + 1]]++ }
                }
                // CSR: ogni segmento in entrambe le direzioni; il senso unico si controlla in fase di calcolo
                val off = IntArray(n + 1)
                for (i in 0 until n) off[i + 1] = off[i] + deg[i]
                val e = off[n]
                val to = IntArray(e); val way = IntArray(e); val len = FloatArray(e); val fwd = BooleanArray(e)
                val pos = off.copyOf(n)
                val kLat = 111_320.0
                for (w in 0 until wc) {
                    val a = wn[w]!!
                    for (j in 0 until a.size - 1) {
                        val u = a[j]; val v = a[j + 1]
                        val dy = (lat[v] - lat[u]) / 1e6 * kLat
                        val dx = (lon[v] - lon[u]) / 1e6 * kLat * cos(Math.toRadians(lat[u] / 1e6))
                        val d = sqrt(dx * dx + dy * dy).toFloat()
                        to[pos[u]] = v; way[pos[u]] = w; len[pos[u]] = d; fwd[pos[u]] = true; pos[u]++
                        to[pos[v]] = u; way[pos[v]] = w; len[pos[v]] = d; fwd[pos[v]] = false; pos[v]++
                    }
                }
                return Graph(lat, lon, names, cls, one, sp, fl, nm, off, to, way, len, fwd)
            }
        }
    }
}
