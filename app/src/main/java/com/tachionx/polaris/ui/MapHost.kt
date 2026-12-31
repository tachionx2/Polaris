package com.tachionx.polaris.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.map.MapController
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView

@Composable
fun MapHost(vm: MainVm, ready: MutableState<Boolean>, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    val mapView = remember { MapView(ctx).apply { onCreate(null) } }

    DisposableEffect(lifecycle) {
        val obs = LifecycleEventObserver { _, e ->
            when (e) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> {}
            }
        }
        lifecycle.addObserver(obs)
        onDispose {
            lifecycle.removeObserver(obs)
            mapView.onStop()
            mapView.onDestroy()
            vm.map = null
            ready.value = false
        }
    }

    LaunchedEffect(mapView) {
        mapView.getMapAsync { map ->
            val c = MapController(map, density, mapView)
            map.uiSettings.isCompassEnabled = false
            map.uiSettings.isLogoEnabled = false
            map.uiSettings.isAttributionEnabled = true
            map.uiSettings.setAttributionMargins(
                (12 * density).toInt(), 0, 0, (4 * density).toInt()
            )
            val start = Core.location.fix.value?.ll ?: LL(42.5, 12.5)
            map.cameraPosition = CameraPosition.Builder()
                .target(LatLng(start.lat, start.lon))
                .zoom(if (Core.location.fix.value != null) 15.5 else 5.2)
                .build()
            map.addOnCameraMoveStartedListener { reason ->
                if (reason == MapLibreMap.OnCameraMoveStartedListener.REASON_API_GESTURE) vm.followUser.value = false
            }
            map.addOnCameraMoveListener {
                val b = map.cameraPosition.bearing.toFloat()
                if (Math.abs(b - vm.mapBearing.value) > 0.5f) vm.mapBearing.value = b
            }
            map.addOnCameraIdleListener {
                vm.mapBearing.value = map.cameraPosition.bearing.toFloat()
                vm.onCameraIdle()
            }
            map.addOnMapClickListener { latLng ->
                android.util.Log.i("POLAPP", "mapClick")
                val ll = LL(latLng.latitude, latLng.longitude)
                val pt = map.projection.toScreenLocation(latLng)
                when {
                    // Con il mirino attivo il tocco porta il punto al centro: si conferma col pulsante
                    vm.pick.value != null -> c.moveToFocus(ll, durationMs = 350)
                    // durante la guida a un punto la mappa si può solo guardare
                    vm.survey.stake.value != null -> {}
                    vm.mode.value == Mode.PLAN -> {
                        val v = c.vertexNear(vm.planAnchors.value, pt)
                        if (v != null) vm.planSelect(v)
                        else if (vm.planSelected.value != null) vm.planSelect(null)
                        else vm.planTap(ll)
                    }
                    // tocco sul segnaposto del luogo scelto: riapre la sua scheda
                    vm.selected.value?.let { s ->
                        val sp = map.projection.toScreenLocation(LatLng(s.ll.lat, s.ll.lon))
                        Math.hypot((sp.x - pt.x).toDouble(), (sp.y - (pt.y + 30)).toDouble()) < 90
                    } == true -> vm.reopenSelected()
                    map.queryRenderedFeatures(pt, "parking-s").isNotEmpty() -> vm.showParking()
                    map.queryRenderedFeatures(pt, "myplaces-c").isNotEmpty() -> {
                        com.tachionx.polaris.data.MyPlaces.all.value.minByOrNull { Geo.dist(it.ll, ll) }?.let { m -> vm.showPlace(m.toPlace()) }
                    }
                    map.queryRenderedFeatures(pt, "pois-c", "pois-b").isNotEmpty() -> {
                        vm.pois.value.minByOrNull { Geo.dist(it.ll, ll) }?.let { vm.showPlace(it) }
                    }
                    map.queryRenderedFeatures(pt, "cameras-s").isNotEmpty() -> {
                        (Core.cameras.value + com.tachionx.polaris.data.MyCameras.all.value).minByOrNull { Geo.dist(it.ll, ll) }?.let { cam ->
                            // i tuoi si possono togliere con un tocco
                            if (cam.id < 0) vm.cameraToRemove.value = cam else Core.toast("📷 ${cam.kind}" + (cam.maxspeed?.let { " · ${tr("limite", "limit")} $it km/h" } ?: ""))
                        }
                    }
                    // attività mostrate da sole sulla mappa: il tocco apre la scheda del luogo
                    vm.mode.value == Mode.MAP && c.autoPoiAt(pt)?.let { vm.showPlace(it); true } == true -> {}
                    vm.sheet.value != Sheet.NONE -> vm.close()
                    // catasto acceso: il tocco su un terreno mostra la particella
                    vm.mode.value == Mode.MAP && vm.survey.tap(ll) -> {}
                }
                true
            }
            map.addOnMapLongClickListener { latLng ->
                if (vm.mode.value != Mode.PLAN && vm.survey.stake.value == null) vm.placeAt(LL(latLng.latitude, latLng.longitude))
                true
            }
            vm.map = c
            ready.value = true
        }
    }

    AndroidView(factory = { mapView }, modifier = modifier)
}

/** Zoom base in funzione della velocità: più veloce = più lontano. */
fun zoomForSpeed(kmh: Float): Double = when {
    kmh < 15 -> 17.6
    kmh < 35 -> 17.1
    kmh < 60 -> 16.5
    kmh < 90 -> 15.9
    kmh < 115 -> 15.3
    else -> 14.8
}

@Suppress("unused")
fun MapController.ensure(): MapController = this
