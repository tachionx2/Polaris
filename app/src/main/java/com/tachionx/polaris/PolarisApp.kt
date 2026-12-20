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
        Overpass.init(filesDir)
        FuelPrices.init(filesDir)
        com.tachionx.polaris.map.MapStyles.init(filesDir)
        Core.init(this)
    }
}
