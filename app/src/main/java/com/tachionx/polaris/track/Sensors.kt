package com.tachionx.polaris.track

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.GeomagneticField
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Bundle
import android.os.Looper
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.sqrt

data class Fix(
    val ll: LL,
    /** m/s */
    val speed: Float,
    val bearing: Float?,
    val altitude: Double?,
    val accuracy: Float,
    val time: Long,
    /** Posizione fornita da un'app esterna (ricevitore GPS Bluetooth/USB collegato tramite "posizione fittizia"). */
    val external: Boolean = false,
    /** Arriva dal GPS (non dalla rete cellulare/Wi-Fi). */
    val gps: Boolean = true,
) {
    val kmh get() = speed * 3.6f
}

/** GPS diretto (LocationManager): nessuna dipendenza da Google Play Services. */
class LocationRepo(ctx: Context) {
    private val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val _fix = MutableStateFlow<Fix?>(null)
    val fix: StateFlow<Fix?> = _fix
    private var running = false
    private var prev: Location? = null
    private var lastBearing: Float? = null

    private val listener = object : LocationListener {
        override fun onLocationChanged(location: Location) { if (!simulated) handle(location) }
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    /** Solo per le prove automatiche: posizioni simulate lungo il percorso al posto del GPS. */
    @Volatile var simulated = false
    fun inject(l: Location) = handle(l)

    private fun handle(l: Location) {
        // Ignora le posizioni di rete quando c'è un GPS buono e recente
        val cur = _fix.value
        if (l.provider == LocationManager.NETWORK_PROVIDER && cur != null &&
            System.currentTimeMillis() - cur.time < 10_000 && cur.accuracy < 50
        ) return
        val p = prev
        var speed = if (l.hasSpeed()) l.speed else 0f
        if (!l.hasSpeed() && p != null) {
            val dt = (l.time - p.time) / 1000f
            if (dt > 0) speed = l.distanceTo(p) / dt
        }
        var bearing: Float? = if (l.hasBearing() && speed > 1.0f) l.bearing else null
        if (bearing == null && p != null && l.distanceTo(p) > 8) bearing = p.bearingTo(l).let { (it + 360) % 360 }
        if (bearing != null) lastBearing = bearing
        val alt = if (Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude()) l.mslAltitudeMeters
        else if (l.hasAltitude()) l.altitude else null
        val ext = runCatching { if (Build.VERSION.SDK_INT >= 31) l.isMock else @Suppress("DEPRECATION") l.isFromMockProvider }.getOrDefault(false)
        _fix.value = Fix(LL(l.latitude, l.longitude), speed, bearing ?: lastBearing, alt, l.accuracy, System.currentTimeMillis(),
            external = ext, gps = l.provider != LocationManager.NETWORK_PROVIDER)
        prev = l
    }

    @SuppressLint("MissingPermission")
    fun start() {
        if (running) return
        running = true
        runCatching {
            lm.getLastKnownLocation(LocationManager.GPS_PROVIDER)?.let { handle(it) }
                ?: lm.getLastKnownLocation(LocationManager.NETWORK_PROVIDER)?.let { handle(it) }
        }
        runCatching { lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 500L, 0f, listener, Looper.getMainLooper()) }
        runCatching {
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER))
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, 3000L, 10f, listener, Looper.getMainLooper())
        }
    }

    fun stop() {
        if (!running) return
        running = false
        runCatching { lm.removeUpdates(listener) }
    }

    /** Posizione simulata (prova della navigazione senza muoversi). */
    fun inject(f: Fix) { _fix.value = f }
}

/** Bussola (vettore di rotazione) con correzione della declinazione magnetica. */
class Compass(ctx: Context) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val _heading = MutableStateFlow<Float?>(null)
    val heading: StateFlow<Float?> = _heading
    private val rot = FloatArray(9)
    private val orient = FloatArray(3)
    private var declination = 0f
    private var users = 0
    private var smooth: Float? = null

    fun setLocation(ll: LL, alt: Double?) {
        declination = GeomagneticField(ll.lat.toFloat(), ll.lon.toFloat(), (alt ?: 0.0).toFloat(), System.currentTimeMillis()).declination
    }

    fun start() {
        users++
        if (users > 1) return
        val s = sm.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR) ?: sm.getDefaultSensor(Sensor.TYPE_GEOMAGNETIC_ROTATION_VECTOR)
        s?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_UI) }
    }

    fun stop() {
        users = (users - 1).coerceAtLeast(0)
        if (users == 0) sm.unregisterListener(this)
    }

    override fun onSensorChanged(e: SensorEvent) {
        SensorManager.getRotationMatrixFromVector(rot, e.values)
        SensorManager.getOrientation(rot, orient)
        val az = ((Math.toDegrees(orient[0].toDouble()).toFloat() + declination) + 360) % 360
        val prevV = smooth
        smooth = if (prevV == null) az else {
            val d = Geo.angleDiff(prevV.toDouble(), az.toDouble()).toFloat()
            (prevV + d * 0.2f + 360) % 360
        }
        _heading.value = smooth
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}

/** Rilevamento urti (possibile incidente/caduta): picco > ~4 g mentre ci si muoveva. */
class CrashDetector(ctx: Context, private val onCrash: (Float) -> Unit) : SensorEventListener {
    private val sm = ctx.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private var lastTrigger = 0L
    var lastSpeedKmh = 0f

    fun start() {
        sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_GAME) }
    }

    fun stop() = sm.unregisterListener(this)

    override fun onSensorChanged(e: SensorEvent) {
        val g = sqrt(e.values[0] * e.values[0] + e.values[1] * e.values[1] + e.values[2] * e.values[2]) / SensorManager.GRAVITY_EARTH
        val now = System.currentTimeMillis()
        if (g > 4.0f && lastSpeedKmh > 15f && now - lastTrigger > 60_000) {
            lastTrigger = now
            onCrash(g)
        }
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
}
