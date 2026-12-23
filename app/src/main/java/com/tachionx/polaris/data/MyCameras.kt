package com.tachionx.polaris.data

import android.content.Context
import com.tachionx.polaris.net.SpeedCamera
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Autovelox segnalati dall'utente: restano salvati sul telefono finché non li toglie,
 * si vedono sulla mappa e danno lo stesso preavviso (banner, voce, vibrazione) di quelli di OpenStreetMap.
 * Identificativo negativo, così non si confondono mai con quelli ufficiali.
 */
object MyCameras {
    private lateinit var file: File
    private val _all = MutableStateFlow<List<SpeedCamera>>(emptyList())
    val all: StateFlow<List<SpeedCamera>> = _all
    private fun label() = tr("Autovelox segnalato da te", "Camera you reported")

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "mycameras.json")
        _all.value = runCatching {
            val a = JSONArray(file.readText())
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                SpeedCamera(o.getLong("id"), LL(o.getDouble("lat"), o.getDouble("lon")), if (o.has("max")) o.getInt("max") else null,
                    if (o.has("dir")) o.getDouble("dir") else null, label())
            }
        }.getOrDefault(emptyList())
    }

    private fun save(l: List<SpeedCamera>) {
        _all.value = l
        runCatching {
            val a = JSONArray()
            l.forEach { c -> a.put(JSONObject().put("id", c.id).put("lat", c.ll.lat).put("lon", c.ll.lon)
                .apply { c.maxspeed?.let { put("max", it) }; c.direction?.let { put("dir", it) } }) }
            val tmp = File(file.parentFile, "mycameras.tmp"); tmp.writeText(a.toString()); tmp.renameTo(file)
        }
    }

    /** Aggiunge un autovelox; se ce n'è già uno tuo entro 40 m non crea doppioni. Ritorna null in quel caso. */
    fun add(ll: LL, direction: Double?, maxspeed: Int?): SpeedCamera? {
        if (_all.value.any { Geo.dist(it.ll, ll) < 40 }) return null
        val c = SpeedCamera(-System.currentTimeMillis(), ll, maxspeed, direction, label())
        save(_all.value + c)
        return c
    }

    fun remove(id: Long) = save(_all.value.filterNot { it.id == id })
    fun clear() = save(emptyList())
}
