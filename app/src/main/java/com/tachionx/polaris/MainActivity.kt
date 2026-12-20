package com.tachionx.polaris

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Text
import androidx.compose.ui.Modifier
import androidx.compose.ui.viewinterop.AndroidView
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.offline.OfflineManager
import org.maplibre.android.offline.OfflineRegion
import org.maplibre.android.offline.OfflineRegionError
import org.maplibre.android.offline.OfflineRegionStatus
import org.maplibre.android.offline.OfflineTilePyramidRegionDefinition
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.geojson.FeatureCollection

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            AndroidView(factory = { ctx ->
                MapView(ctx).apply {
                    onCreate(null)
                    getMapAsync { map ->
                        map.setStyle(Style.Builder().fromUri("https://basemaps.cartocdn.com/gl/voyager-gl-style/style.json")) { st ->
                            st.addSource(GeoJsonSource("r", FeatureCollection.fromFeatures(emptyList())))
                            st.addLayer(LineLayer("r", "r").withProperties(PropertyFactory.lineWidth(4f)))
                        }
                        map.cameraPosition = CameraPosition.Builder().target(LatLng(45.0, 7.0)).zoom(10.0).padding(0.0, 300.0, 0.0, 0.0).build()
                    }
                }
            }, modifier = Modifier.fillMaxSize())
        }
        val om = OfflineManager.getInstance(this)
        om.setOfflineMapboxTileCountLimit(100000)
        val def = OfflineTilePyramidRegionDefinition("u", LatLngBounds.from(46.0, 8.0, 45.0, 7.0), 5.0, 14.0, 2f)
        om.createOfflineRegion(def, ByteArray(0), object : OfflineManager.CreateOfflineRegionCallback {
            override fun onCreate(offlineRegion: OfflineRegion) {
                offlineRegion.setObserver(object : OfflineRegion.OfflineRegionObserver {
                    override fun onStatusChanged(status: OfflineRegionStatus) { status.completedResourceCount; status.requiredResourceCount; status.isComplete; status.completedResourceSize }
                    override fun onError(error: OfflineRegionError) {}
                    override fun mapboxTileCountLimitExceeded(limit: Long) {}
                })
                offlineRegion.setDownloadState(OfflineRegion.STATE_ACTIVE)
            }
            override fun onError(error: String) {}
        })
        om.listOfflineRegions(object : OfflineManager.ListOfflineRegionsCallback {
            override fun onList(offlineRegions: Array<OfflineRegion>?) { offlineRegions?.forEach { it.metadata; it.id; it.delete(object : OfflineRegion.OfflineRegionDeleteCallback { override fun onDelete() {}; override fun onError(error: String) {} }) } }
            override fun onError(error: String) {}
        })
    }
}
