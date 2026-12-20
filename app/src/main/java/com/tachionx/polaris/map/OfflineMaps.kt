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
                _areas.value = list.sortedByDescending { it.created }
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
        _areas.value = _areas.value.map { if (it.id == id) f(it) else it }
    }

    /** Scarica l'area visibile per lo stile indicato (stradale chiaro e scuro condividono la base OSM). */
    fun download(name: String, bounds: LatLngBounds, styleUrl: String, minZoom: Double = 5.0, maxZoom: Double = 14.0, pixelRatio: Float) {
        val def = OfflineTilePyramidRegionDefinition(styleUrl, bounds, minZoom, maxZoom, pixelRatio)
        val meta = JSONObject().put("name", name).put("created", System.currentTimeMillis()).toString().toByteArray()
        om.createOfflineRegion(def, meta, object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                val a = OfflineArea(offlineRegion.id, name, System.currentTimeMillis(), 0f, 0L, false, true, offlineRegion)
                _areas.value = listOf(a) + _areas.value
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

    fun delete(a: OfflineArea) {
        a.region.setDownloadState(OfflineRegion.STATE_INACTIVE)
        a.region.delete(object : OfflineRegion.OfflineRegionDeleteCallback {
            override fun onDelete() { _areas.value = _areas.value.filterNot { it.id == a.id } }
            override fun onError(error: String) { _error.value = error }
        })
    }

    fun clearError() { _error.value = null }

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
