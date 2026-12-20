package com.tachionx.polaris.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Vehicle(val label: String, val emoji: String) {
    CAR("Auto", "🚗"), MOTO("Moto", "🏍️"), SCOOTER("Monopattino", "🛴"),
    BIKE("Bici", "🚲"), MTB("Mountain bike", "🚵"), FOOT("A piedi", "🚶"),
    OFFROAD("Fuoristrada / Cross", "🏁"), BOAT("Barca", "⛵")
}

enum class RouteMode(val label: String) { FAST("Più veloce"), SHORT("Risparmio carburante"), SCENIC("Panoramico") }
enum class ThemeMode(val label: String) { AUTO("Automatico (alba/tramonto)"), LIGHT("Sempre chiaro"), DARK("Sempre scuro") }
enum class MapLayer(val label: String) { STREET("Stradale"), SATELLITE("Satellite"), HYBRID("Ibrida"), TOPO("Topografica / rilievo") }
enum class Fuel(val label: String, val unit: String) {
    BENZINA("Benzina", "€/l"), DIESEL("Gasolio", "€/l"), GPL("GPL", "€/l"),
    METANO("Metano", "€/kg"), ELETTRICO("Elettrico", "€/kWh")
}
enum class HudFlip(val label: String) { VERTICAL("Capovolta (riflesso parabrezza)"), HORIZONTAL("Specchiata sinistra-destra"), NONE("Normale") }

data class Prefs(
    val vehicle: Vehicle = Vehicle.CAR,
    val routeMode: RouteMode = RouteMode.FAST,
    val avoidHighways: Boolean = false,
    val avoidTolls: Boolean = false,
    val avoidFerries: Boolean = false,
    val avoidUnpaved: Boolean = true,
    val theme: ThemeMode = ThemeMode.AUTO,
    val layer: MapLayer = MapLayer.STREET,
    val autoZoomTurns: Boolean = true,
    val autoZoomBelowKmh: Int = 60,
    val tilt3d: Boolean = true,
    val voice: Boolean = true,
    val cameraAlerts: Boolean = true,
    val cameraAlertMeters: Int = 600,
    val speedTolerance: Int = 3,
    val speedLimitBeep: Boolean = true,
    val fuel: Fuel = Fuel.BENZINA,
    val consumption: Float = 6.5f,
    val fuelPrice: Float = 1.85f,
    val tollPerKm: Float = 0.08f,
    val emergencyNumber: String = "112",
    val emergencyContacts: String = "",
    val tomtomKey: String = "",
    val hudFlip: HudFlip = HudFlip.VERTICAL,
    val crashDetection: Boolean = false,
    val fatigueMinutes: Int = 120,
    val seamarks: Boolean = false,
    val knots: Boolean = false,
    val keepScreenOn: Boolean = true,
    val offTrackMeters: Int = 60,
)

/** Preferenze persistenti, osservabili come StateFlow. */
class Settings(ctx: Context) {
    private val sp = ctx.getSharedPreferences("polaris_prefs", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load())
    val state: StateFlow<Prefs> = _state
    val value: Prefs get() = _state.value

    fun update(f: (Prefs) -> Prefs) {
        val n = f(_state.value)
        _state.value = n
        save(n)
    }

    private inline fun <reified E : Enum<E>> en(key: String, def: E): E =
        runCatching { enumValueOf<E>(sp.getString(key, def.name)!!) }.getOrDefault(def)

    private fun load(): Prefs {
        val d = Prefs()
        return Prefs(
            vehicle = en("vehicle", d.vehicle),
            routeMode = en("routeMode", d.routeMode),
            avoidHighways = sp.getBoolean("avoidHighways", d.avoidHighways),
            avoidTolls = sp.getBoolean("avoidTolls", d.avoidTolls),
            avoidFerries = sp.getBoolean("avoidFerries", d.avoidFerries),
            avoidUnpaved = sp.getBoolean("avoidUnpaved", d.avoidUnpaved),
            theme = en("theme", d.theme),
            layer = en("layer", d.layer),
            autoZoomTurns = sp.getBoolean("autoZoomTurns", d.autoZoomTurns),
            autoZoomBelowKmh = sp.getInt("autoZoomBelowKmh", d.autoZoomBelowKmh),
            tilt3d = sp.getBoolean("tilt3d", d.tilt3d),
            voice = sp.getBoolean("voice", d.voice),
            cameraAlerts = sp.getBoolean("cameraAlerts", d.cameraAlerts),
            cameraAlertMeters = sp.getInt("cameraAlertMeters", d.cameraAlertMeters),
            speedTolerance = sp.getInt("speedTolerance", d.speedTolerance),
            speedLimitBeep = sp.getBoolean("speedLimitBeep", d.speedLimitBeep),
            fuel = en("fuel", d.fuel),
            consumption = sp.getFloat("consumption", d.consumption),
            fuelPrice = sp.getFloat("fuelPrice", d.fuelPrice),
            tollPerKm = sp.getFloat("tollPerKm", d.tollPerKm),
            emergencyNumber = sp.getString("emergencyNumber", d.emergencyNumber) ?: d.emergencyNumber,
            emergencyContacts = sp.getString("emergencyContacts", d.emergencyContacts) ?: "",
            tomtomKey = sp.getString("tomtomKey", d.tomtomKey) ?: "",
            hudFlip = en("hudFlip", d.hudFlip),
            crashDetection = sp.getBoolean("crashDetection", d.crashDetection),
            fatigueMinutes = sp.getInt("fatigueMinutes", d.fatigueMinutes),
            seamarks = sp.getBoolean("seamarks", d.seamarks),
            knots = sp.getBoolean("knots", d.knots),
            keepScreenOn = sp.getBoolean("keepScreenOn", d.keepScreenOn),
            offTrackMeters = sp.getInt("offTrackMeters", d.offTrackMeters),
        )
    }

    private fun save(p: Prefs) {
        sp.edit()
            .putString("vehicle", p.vehicle.name)
            .putString("routeMode", p.routeMode.name)
            .putBoolean("avoidHighways", p.avoidHighways)
            .putBoolean("avoidTolls", p.avoidTolls)
            .putBoolean("avoidFerries", p.avoidFerries)
            .putBoolean("avoidUnpaved", p.avoidUnpaved)
            .putString("theme", p.theme.name)
            .putString("layer", p.layer.name)
            .putBoolean("autoZoomTurns", p.autoZoomTurns)
            .putInt("autoZoomBelowKmh", p.autoZoomBelowKmh)
            .putBoolean("tilt3d", p.tilt3d)
            .putBoolean("voice", p.voice)
            .putBoolean("cameraAlerts", p.cameraAlerts)
            .putInt("cameraAlertMeters", p.cameraAlertMeters)
            .putInt("speedTolerance", p.speedTolerance)
            .putBoolean("speedLimitBeep", p.speedLimitBeep)
            .putString("fuel", p.fuel.name)
            .putFloat("consumption", p.consumption)
            .putFloat("fuelPrice", p.fuelPrice)
            .putFloat("tollPerKm", p.tollPerKm)
            .putString("emergencyNumber", p.emergencyNumber)
            .putString("emergencyContacts", p.emergencyContacts)
            .putString("tomtomKey", p.tomtomKey)
            .putString("hudFlip", p.hudFlip.name)
            .putBoolean("crashDetection", p.crashDetection)
            .putInt("fatigueMinutes", p.fatigueMinutes)
            .putBoolean("seamarks", p.seamarks)
            .putBoolean("knots", p.knots)
            .putBoolean("keepScreenOn", p.keepScreenOn)
            .putInt("offTrackMeters", p.offTrackMeters)
            .apply()
    }

    // Piccole cose persistenti fuori dalle preferenze principali
    fun putString(key: String, v: String?) = sp.edit().putString("x_$key", v).apply()
    fun getString(key: String): String? = sp.getString("x_$key", null)
}
