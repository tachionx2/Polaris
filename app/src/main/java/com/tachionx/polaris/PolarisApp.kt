package com.tachionx.polaris

import android.app.Application
import com.tachionx.polaris.net.Http
import com.tachionx.polaris.net.Overpass
import org.maplibre.android.MapLibre

class PolarisApp : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        MapLibre.getInstance(this)
        Http.init(cacheDir)
        Overpass.init(filesDir)
    }
    companion object { lateinit var instance: PolarisApp; private set }
}
