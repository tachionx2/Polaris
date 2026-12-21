package com.tachionx.polaris.map

import android.content.Context
import com.tachionx.polaris.data.tr
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition

data class OfflineArea(
    val id: Long,
    val name: String,
    val created: Long,
    val progress: Float,
    val bytes: Long,
    val complete: Boolean,
    val downloading: Boolean,
    val region: OfflineRegion,
    /** Gruppo: più regioni (giorno/notte, zoom bassi/alti) formano una sola mappa offline. */
    val pack: String = id.toString(),
    /** "rect" area rettangolare · "circle" area circolare · "route" lungo il percorso. */
    val kind: String = "rect",
    val meta: JSONObject? = null,
)

/** Una mappa offline come la vede l'utente (somma delle sue regioni). */
data class OfflinePack(
    val id: String,
    val name: String,
    val kind: String,
    val created: Long,
    val bytes: Long,
    val progress: Float,
    val complete: Boolean,
    val downloading: Boolean,
    val meta: JSONObject?,
    val regions: List<OfflineArea>,
)

/**
 * Mappe offline vettoriali: occupano poco (tile vettoriali compressi).
 * Una provincia italiana a zoom 6–14 occupa tipicamente 20–80 MB.
 */
class OfflineMaps(ctx: Context) {
    private val om = OfflineManager.getInstance(ctx).apply { setOfflineMapboxTileCountLimit(250_000) }
    private val _areas = MutableStateFlow<List<OfflineArea>>(emptyList())
    val areas: StateFlow<List<OfflineArea>> = _areas
    private val _error = MutableStateFlow<String?>(null)
    val error: StateFlow<String?> = _error

    fun refresh() {
        om.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) {
                val list = offlineRegions.orEmpty().map { r ->
                    val meta = runCatching { JSONObject(String(r.metadata)) }.getOrNull()
                    val existing = _areas.value.firstOrNull { it.id == r.id }
                    OfflineArea(
                        pack = meta?.optString("pack")?.ifBlank { null } ?: r.id.toString(),
                        kind = meta?.optString("kind")?.ifBlank { null } ?: "rect",
                        meta = meta,
                        id = r.id,
                        name = meta?.optString("name") ?: "Area ${r.id}",
                        created = meta?.optLong("created") ?: 0L,
                        progress = existing?.progress ?: 1f,
                        bytes = existing?.bytes ?: meta?.optLong("bytes") ?: 0L,
                        complete = existing?.complete ?: true,
                        downloading = existing?.downloading ?: false,
                        region = r,
                    )
                }
                setAreas(list.sortedByDescending { it.created })
                list.forEach { a -> observeStatus(a.region) }
            }

            override fun onError(error: String) { _error.value = error }
        })
    }

    private fun observeStatus(r: OfflineRegion) {
        r.getStatus(object : OfflineRegion.OfflineRegionStatusCallback {
            override fun onStatus(status: OfflineRegionStatus?) {
                status ?: return
                update(r.id) {
                    it.copy(
                        bytes = status.completedResourceSize,
                        complete = status.isComplete,
                        progress = if (status.requiredResourceCount > 0) status.completedResourceCount.toFloat() / status.requiredResourceCount else 0f,
                    )
                }
            }

            override fun onError(error: String?) {}
        })
    }

    private fun update(id: Long, f: (OfflineArea) -> OfflineArea) {
        setAreas(_areas.value.map { if (it.id == id) f(it) else it })
    }

    /** Mappe offline raggruppate (una voce per mappa). */
    val packs: StateFlow<List<OfflinePack>> get() = _packs
    private val _packs = MutableStateFlow<List<OfflinePack>>(emptyList())

    private fun regroup(list: List<OfflineArea>) {
        _packs.value = list.groupBy { it.pack }.map { (id, rs) ->
            val first = rs.minByOrNull { it.id }!!
            OfflinePack(
                id = id,
                name = first.meta?.optString("title")?.ifBlank { null } ?: first.name.substringBefore(" · "),
                kind = first.kind,
                created = rs.maxOf { it.created },
                bytes = rs.sumOf { it.bytes },
                progress = rs.map { it.progress }.average().toFloat(),
                complete = rs.all { it.complete },
                downloading = rs.any { it.downloading },
                meta = first.meta,
                regions = rs,
            )
        }.sortedByDescending { it.created }
    }

    /** Scarica l'area visibile per lo stile indicato (stradale chiaro e scuro condividono la base OSM). */
    fun download(name: String, bounds: LatLngBounds, styleUrl: String, minZoom: Double = 5.0, maxZoom: Double = 14.0, pixelRatio: Float, extra: JSONObject? = null) =
        create(name, OfflineTilePyramidRegionDefinition(styleUrl, bounds, minZoom, maxZoom, pixelRatio), extra)

    /** Scarica solo i tile che toccano la forma (cerchio, fascia lungo il percorso…). */
    fun downloadShape(name: String, polys: List<List<com.tachionx.polaris.util.LL>>, styleUrl: String, minZoom: Double, maxZoom: Double, pixelRatio: Float, extra: JSONObject? = null) {
        val geom = org.maplibre.geojson.MultiPolygon.fromLngLats(polys.map { ring ->
            listOf(ring.map { org.maplibre.geojson.Point.fromLngLat(it.lon, it.lat) })
        })
        create(name, org.maplibre.android.offline.OfflineGeometryRegionDefinition(styleUrl, geom, minZoom, maxZoom, pixelRatio), extra)
    }

    private fun create(name: String, def: org.maplibre.android.offline.OfflineRegionDefinition, extra: JSONObject?) {
        val metaObj = (extra?.let { JSONObject(it.toString()) } ?: JSONObject()).put("name", name).put("created", System.currentTimeMillis())
        val meta = metaObj.toString().toByteArray()
        om.createOfflineRegion(def, meta, object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                val a = OfflineArea(offlineRegion.id, name, System.currentTimeMillis(), 0f, 0L, false, true, offlineRegion,
                    pack = metaObj.optString("pack").ifBlank { offlineRegion.id.toString() }, kind = metaObj.optString("kind").ifBlank { "rect" }, meta = metaObj)
                setAreas(listOf(a) + _areas.value)
                offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) {
                        val p = if (status.requiredResourceCount > 0) status.completedResourceCount.toFloat() / status.requiredResourceCount else 0f
                        update(offlineRegion.id) { it.copy(progress = p, bytes = status.completedResourceSize, complete = status.isComplete, downloading = !status.isComplete) }
                        if (status.isComplete) offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                    }

                    override fun onError(error: OfflineRegionError) {
                        _error.value = tr("Errore download: ", "Download error: ") + error.message
                    }

                    override fun mapboxTileCountLimitExceeded(limit: Long) {
                        _error.value = tr("Area troppo grande: riduci lo zoom o l'area.", "Area too large: zoom in or pick a smaller area.")
                        offlineRegion.setDownloadState(OfflineRegion.STATE_INACTIVE)
                        update(offlineRegion.id) { it.copy(downloading = false) }
                    }
                })
                offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
            }

            override fun onError(error: String) { _error.value = error }
        })
    }

    fun deletePack(p: OfflinePack) {
        p.regions.forEach { delete(it) }
        com.tachionx.polaris.nav.RouteStore.deletePack(p.id)
        com.tachionx.polaris.offline.OfflineData.delete(p.id)
    }

    fun delete(a: OfflineArea) {
        a.region.setDownloadState(OfflineRegion.STATE_INACTIVE)
        a.region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() { setAreas(_areas.value.filterNot { it.id == a.id }) }
            override fun onError(error: String) { _error.value = error }
        })
    }

    fun clearError() { _error.value = null }

    @Synchronized private fun setAreas(l: List<OfflineArea>) { _areas.value = l; regroup(l) }

    companion object {
        /** Stima approssimativa del numero di tile (per avvisare prima del download). */
        fun estimateTiles(b: LatLngBounds, minZ: Int, maxZ: Int): Long {
            var total = 0L
            for (z in minZ..maxZ) {
                val n = 1 shl z
                fun x(lon: Double) = ((lon + 180) / 360 * n).toInt()
                fun y(lat: Double): Int {
                    val r = Math.toRadians(lat)
                    return ((1 - Math.log(Math.tan(r) + 1 / Math.cos(r)) / Math.PI) / 2 * n).toInt()
                }
                val dx = (x(b.longitudeEast) - x(b.longitudeWest) + 1).toLong()
                val dy = (y(b.latitudeSouth) - y(b.latitudeNorth) + 1).toLong()
                total += dx * dy
            }
            return total
        }
    }
}
