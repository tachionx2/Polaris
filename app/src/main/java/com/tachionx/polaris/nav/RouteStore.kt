package com.tachionx.polaris.nav

import android.content.Context
import com.tachionx.polaris.net.Maneuver
import com.tachionx.polaris.net.Route
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

/** Un percorso completo (geometria + tutte le svolte + tappe): basta il GPS per seguirlo, senza rete. */
data class SavedRoute(val route: Route, val stops: List<Stop>, val savedAt: Long, val name: String)

/**
 * Archivio dei percorsi: la navigazione in corso (per riprenderla anche se l'app si chiude senza rete)
 * e i percorsi salvati insieme alle mappe offline "lungo il percorso".
 */
object RouteStore {
    private lateinit var dir: File

    fun init(ctx: Context) { dir = File(ctx.filesDir, "routes").apply { mkdirs() } }

    fun toJson(s: SavedRoute): JSONObject {
        val r = s.route
        val la = JSONArray(); val lo = JSONArray()
        var a = 0L; var b = 0L
        for (p in r.points) {
            val x = Math.round(p.lat * 1e6); val y = Math.round(p.lon * 1e6)
            la.put(x - a); lo.put(y - b); a = x; b = y
        }
        val ms = JSONArray()
        for (m in r.maneuvers) ms.put(JSONArray().put(m.type).put(m.instruction).put(m.alert).put(m.pre).put(m.streets)
            .put(m.lengthM).put(m.timeS).put(m.begin).put(m.end).put(m.toll).put(m.roundaboutExit).put(m.leg))
        val st = JSONArray()
        for (x in s.stops) st.put(JSONArray().put(x.ll.lat).put(x.ll.lon).put(x.name).put(x.emoji))
        return JSONObject().put("v", 1).put("name", s.name).put("at", s.savedAt)
            .put("la", la).put("lo", lo).put("m", ms).put("stops", st)
            .put("len", r.lengthM).put("time", r.timeS).put("legs", JSONArray(r.legEnds))
            .put("toll", r.hasToll).put("hw", r.hasHighway).put("ferry", r.hasFerry).put("tollM", r.tollMeters).put("label", r.label)
    }

    fun fromJson(o: JSONObject): SavedRoute {
        val la = o.getJSONArray("la"); val lo = o.getJSONArray("lo")
        val pts = ArrayList<LL>(la.length())
        var a = 0L; var b = 0L
        for (i in 0 until la.length()) { a += la.getLong(i); b += lo.getLong(i); pts.add(LL(a / 1e6, b / 1e6)) }
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + Geo.dist(pts[i - 1], pts[i])
        val ms = o.getJSONArray("m")
        val mans = (0 until ms.length()).map { i ->
            val m = ms.getJSONArray(i)
            Maneuver(m.getInt(0), m.getString(1), m.getString(2), m.getString(3), m.getString(4), m.getDouble(5), m.getDouble(6),
                m.getInt(7), m.getInt(8), m.getBoolean(9), m.getInt(10), m.getInt(11))
        }
        val st = o.getJSONArray("stops")
        val stops = (0 until st.length()).map { i -> val x = st.getJSONArray(i); Stop(LL(x.getDouble(0), x.getDouble(1)), x.getString(2), x.optString(3, "📍")) }
        val legs = o.getJSONArray("legs")
        val r = Route(pts, cum, mans, o.getDouble("len"), o.getDouble("time"), (0 until legs.length()).map { legs.getInt(it) },
            o.optBoolean("toll"), o.optBoolean("hw"), o.optBoolean("ferry"), o.optDouble("tollM", 0.0), o.optString("label"))
        return SavedRoute(r, stops, o.optLong("at"), o.optString("name"))
    }

    private fun write(f: File, s: SavedRoute) = runCatching {
        val tmp = File(f.parentFile, f.name + ".tmp")
        GZIPOutputStream(tmp.outputStream()).use { it.write(toJson(s).toString().toByteArray()) }
        if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
    }

    private fun read(f: File): SavedRoute? = runCatching {
        if (!f.exists()) return null
        fromJson(JSONObject(GZIPInputStream(f.inputStream()).use { String(it.readBytes()) }))
    }.getOrNull()

    // --- navigazione in corso ---
    private val activeFile get() = File(dir, "active.rz")
    fun saveActive(s: SavedRoute) { if (::dir.isInitialized) write(activeFile, s) }
    fun clearActive() { if (::dir.isInitialized) activeFile.delete() }
    /** Navigazione interrotta negli ultimi 2 giorni (app chiusa, telefono riavviato…). */
    fun loadActive(): SavedRoute? = if (!::dir.isInitialized) null else read(activeFile)?.takeIf { System.currentTimeMillis() - it.savedAt < 48 * 3600_000L }

    // --- percorsi legati alle mappe offline ---
    fun savePack(packId: String, s: SavedRoute) { if (::dir.isInitialized) write(File(dir, "pack_$packId.rz"), s) }
    fun loadPack(packId: String): SavedRoute? = if (!::dir.isInitialized) null else read(File(dir, "pack_$packId.rz"))
    fun deletePack(packId: String) { if (::dir.isInitialized) File(dir, "pack_$packId.rz").delete() }
}
