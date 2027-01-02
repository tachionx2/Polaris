package com.tachionx.polaris

import android.app.Application
import com.tachionx.polaris.net.FuelPrices
import com.tachionx.polaris.net.Http
import com.tachionx.polaris.net.Overpass
import org.maplibre.android.MapLibre

class PolarisApp : Application() {
    override fun onCreate() {
        super.onCreate()
        MapLibre.getInstance(this)
        Http.init(cacheDir)
        Http.connectivity = getSystemService(CONNECTIVITY_SERVICE) as? android.net.ConnectivityManager
        com.tachionx.polaris.offline.OfflineData.init(this)
        // cache automatica più ampia: le zone viste (anche satellite e topografica) restano disponibili senza rete
        runCatching {
            org.maplibre.android.offline.OfflineManager.getInstance(this).setMaximumAmbientCacheSize(600L * 1024 * 1024,
                object : org.maplibre.android.offline.OfflineManager.FileSourceCallback {
                    override fun onSuccess() {}
                    override fun onError(message: String) {}
                })
        }
        Overpass.init(filesDir)
        com.tachionx.polaris.net.EuropeData.init(filesDir)
        com.tachionx.polaris.ev.Chargers.init(filesDir)
        FuelPrices.init(filesDir)
        com.tachionx.polaris.map.MapStyles.init(filesDir)
        Core.init(this)
    }
}
