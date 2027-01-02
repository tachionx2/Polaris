package com.tachionx.polaris.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

enum class Vehicle(private val it: String, private val en: String, val emoji: String) {
    CAR("Auto", "Car", "🚗"), ECAR("Auto elettrica", "Electric car", "⚡"), MOTO("Moto", "Motorbike", "🏍️"), SCOOTER("Monopattino", "E-scooter", "🛴"),
    BIKE("Bici", "Bike", "🚲"), MTB("Mountain bike", "Mountain bike", "🚵"), FOOT("A piedi", "Walking", "🚶"),
    OFFROAD("Fuoristrada / Cross", "Off-road / Enduro", "🏁"), BOAT("Barca", "Boat", "⛵");
    val label get() = tr(it, en)
    /** Auto, a benzina o elettrica: stesse strade e stesse regole. */
    val isCar get() = this == CAR || this == ECAR
}

enum class RouteMode(private val it: String, private val en: String) {
    FAST("Più veloce", "Fastest"), SHORT("Risparmio carburante", "Fuel saving"), SCENIC("Panoramico", "Scenic");
    val label get() = tr(it, en)
}
enum class ThemeMode(private val it: String, private val en: String) {
    AUTO("Automatico (alba/tramonto)", "Automatic (sunrise/sunset)"), LIGHT("Sempre chiaro · Sabbia", "Always light · Sand"), DARK("Sempre scuro · Roccia", "Always dark · Rock");
    val label get() = tr(it, en)
}
enum class MapLayer(private val it: String, private val en: String) {
    STREET("Stradale", "Road"), SATELLITE("Satellite", "Satellite"), HYBRID("Ibrida", "Hybrid"),
    /** Foto satellitare con sopra strade, sterrate e sentieri in colori vivaci. */
    TRAILS("Satellite + sentieri", "Satellite + trails"), TOPO("Topografica / rilievo", "Topographic / relief");
    val label get() = tr(it, en)
}
enum class Fuel(private val it: String, private val en: String, val unit: String) {
    BENZINA("Benzina", "Petrol", "€/l"), DIESEL("Gasolio", "Diesel", "€/l"), GPL("GPL", "LPG", "€/l"),
    METANO("Metano", "CNG", "€/kg"), ELETTRICO("Elettrico", "Electric", "€/kWh");
    val label get() = tr(it, en)
}
enum class HudFlip(private val it: String, private val en: String) {
    VERTICAL("Capovolta (riflesso parabrezza)", "Upside down (windshield reflection)"),
    HORIZONTAL("Specchiata sinistra-destra", "Mirrored left-right"),
    NONE("Normale", "Normal");
    val label get() = tr(it, en)
}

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
    /** Motore di sintesi (pacchetto voce) e voce scelti; "" = predefiniti. Velocità in %. */
    val voiceEngine: String = "",
    val voiceName: String = "",
    val voiceRate: Int = 100,
    val voiceDuck: Boolean = true,
    /** Andata e ritorno: all'arrivo prepara da solo il percorso per tornare alla partenza. */
    val autoReturn: Boolean = false,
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
    /** Chiave personale gratuita Tankerkönig: prezzi dei carburanti in Germania. */
    val tankerKey: String = "",
    /** Mappa catastale italiana sovrapposta (Agenzia delle Entrate) e sua opacità in %. */
    /** Bar, ristoranti, ospedali, negozi… mostrati da soli sulla mappa quando ci si avvicina. */
    val autoPois: Boolean = true,
    val cadastre: Boolean = false,
    val cadastreOpacity: Int = 85,
    val hudFlip: HudFlip = HudFlip.VERTICAL,
    val crashDetection: Boolean = false,
    val fatigueMinutes: Int = 120,
    val seamarks: Boolean = false,
    val knots: Boolean = false,
    val keepScreenOn: Boolean = true,
    /** Navigazione/registrazione visibili sopra il blocco schermo (come Google Maps). */
    val overLockScreen: Boolean = true,
    /** Sopra il blocco schermo sempre, anche a mappa ferma (non solo in navigazione o registrazione). */
    val overLockAlways: Boolean = false,
    /** Finestra ridotta quando si esce dall'app: 0 mai, 1 in navigazione/registrazione, 2 sempre. */
    val pip: Int = 1,
    val offTrackMeters: Int = 60,
    val english: Boolean = false,
    /** Avvisi autovelox completi anche dove la legge li limita (CH, DE, FR): scelta e responsabilità dell'utente. */
    val camerasEverywhere: Boolean = false,
    /** Nome mostrato a chi segue la tua posizione in tempo reale. */
    val shareName: String = "",
    /** Ultima attività scelta per registrare e traguardo automatico. */
    val recActivity: String = "",
    val recGate: Boolean = false,
    val shareFast: Boolean = false,
    // ---- Fitness (facoltativo) ----
    val fitnessOn: Boolean = false,
    /** "" non indicato · "M" · "F" */
    val sex: String = "",
    val age: Int = 0,
    val heightCm: Int = 0,
    val weightKg: Int = 0,
    val goalSteps: Int = 8000,
    val goalKm: Int = 0,
    val goalNotify: Boolean = true,
    /** Monitoraggio continuo in tempo reale con notifica fissa (anche ad app chiusa). */
    val fitnessLive: Boolean = false,
    // ---- Auto elettrica ----
    /** Modello scelto (solo nome mostrato) e suoi dati, tutti modificabili a mano. */
    val evModel: String = "",
    /** Batteria utilizzabile in kWh e consumo medio reale in Wh/km. */
    val evKwh: Float = 60f,
    val evWhKm: Int = 165,
    /** Potenza massima di ricarica rapida (corrente continua) e lenta (alternata), in kW. 0 = non disponibile. */
    val evDcKw: Int = 150,
    val evAcKw: Float = 11f,
    /** Prese dell'auto: nomi di [Plug] separati da virgola. */
    val evPlugs: String = "CCS,TYPE2",
    /** Può usare i Supercharger Tesla. */
    val evTesla: Boolean = false,
    /** Carica minima con cui arrivare a una colonnina o a destinazione, e fino a quanto ricaricare (%). */
    val evMinPct: Int = 15,
    val evMaxPct: Int = 80,
    /** Carica attuale stimata (%): la imposta l'utente, poi cala da sola viaggiando. */
    val evSoc: Int = 80,
    /** Prezzo medio della ricarica in €/kWh, per il costo stimato. */
    val evPrice: Float = 0.65f,
    /** Scelta tra i viaggi proposti: FAST, FEW o SAFE. */
    val evPlan: String = "FAST",
    /** Cerchio dell'autonomia sulla mappa. */
    val evRange: Boolean = false,
    /** Chiave personale gratuita Open Charge Map: colonnine con potenze e prese più complete. */
    val ocmKey: String = "",
)

/** Preferenze persistenti, osservabili come StateFlow. */
class Settings(ctx: Context) {
    private val sp = ctx.getSharedPreferences("polaris_prefs", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(load().also { Lang.english = it.english })
    val state: StateFlow<Prefs> = _state
    val value: Prefs get() = _state.value

    fun update(f: (Prefs) -> Prefs) {
        val n = f(_state.value)
        Lang.english = n.english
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
            voiceEngine = sp.getString("voiceEngine", d.voiceEngine) ?: "",
            voiceName = sp.getString("voiceName", d.voiceName) ?: "",
            voiceRate = sp.getInt("voiceRate", d.voiceRate),
            voiceDuck = sp.getBoolean("voiceDuck", d.voiceDuck),
            autoReturn = sp.getBoolean("autoReturn", d.autoReturn),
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
            tankerKey = sp.getString("tankerKey", d.tankerKey) ?: "",
            autoPois = sp.getBoolean("autoPois", d.autoPois),
            cadastre = sp.getBoolean("cadastre", d.cadastre),
            cadastreOpacity = sp.getInt("cadastreOpacity", d.cadastreOpacity),
            hudFlip = en("hudFlip", d.hudFlip),
            crashDetection = sp.getBoolean("crashDetection", d.crashDetection),
            fatigueMinutes = sp.getInt("fatigueMinutes", d.fatigueMinutes),
            seamarks = sp.getBoolean("seamarks", d.seamarks),
            knots = sp.getBoolean("knots", d.knots),
            keepScreenOn = sp.getBoolean("keepScreenOn", d.keepScreenOn),
            overLockScreen = sp.getBoolean("overLockScreen", d.overLockScreen),
            overLockAlways = sp.getBoolean("overLockAlways", d.overLockAlways),
            pip = sp.getInt("pip", d.pip),
            offTrackMeters = sp.getInt("offTrackMeters", d.offTrackMeters),
            english = sp.getBoolean("english", d.english),
            camerasEverywhere = sp.getBoolean("camerasEverywhere", d.camerasEverywhere),
            shareName = sp.getString("shareName", d.shareName) ?: "",
            recActivity = sp.getString("recActivity", d.recActivity) ?: "",
            recGate = sp.getBoolean("recGate", d.recGate),
            shareFast = sp.getBoolean("shareFast", d.shareFast),
            fitnessOn = sp.getBoolean("fitnessOn", d.fitnessOn),
            sex = sp.getString("sex", d.sex) ?: "",
            age = sp.getInt("age", d.age),
            heightCm = sp.getInt("heightCm", d.heightCm),
            weightKg = sp.getInt("weightKg", d.weightKg),
            goalSteps = sp.getInt("goalSteps", d.goalSteps),
            goalKm = sp.getInt("goalKm", d.goalKm),
            goalNotify = sp.getBoolean("goalNotify", d.goalNotify),
            fitnessLive = sp.getBoolean("fitnessLive", d.fitnessLive),
            evModel = sp.getString("evModel", d.evModel) ?: "",
            evKwh = sp.getFloat("evKwh", d.evKwh),
            evWhKm = sp.getInt("evWhKm", d.evWhKm),
            evDcKw = sp.getInt("evDcKw", d.evDcKw),
            evAcKw = sp.getFloat("evAcKw", d.evAcKw),
            evPlugs = sp.getString("evPlugs", d.evPlugs) ?: d.evPlugs,
            evTesla = sp.getBoolean("evTesla", d.evTesla),
            evMinPct = sp.getInt("evMinPct", d.evMinPct),
            evMaxPct = sp.getInt("evMaxPct", d.evMaxPct),
            evSoc = sp.getInt("evSoc", d.evSoc),
            evPrice = sp.getFloat("evPrice", d.evPrice),
            evPlan = sp.getString("evPlan", d.evPlan) ?: d.evPlan,
            evRange = sp.getBoolean("evRange", d.evRange),
            ocmKey = sp.getString("ocmKey", d.ocmKey) ?: "",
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
            .putString("voiceEngine", p.voiceEngine)
            .putString("voiceName", p.voiceName)
            .putInt("voiceRate", p.voiceRate)
            .putBoolean("voiceDuck", p.voiceDuck)
            .putBoolean("autoReturn", p.autoReturn)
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
            .putString("tankerKey", p.tankerKey)
            .putBoolean("autoPois", p.autoPois)
            .putBoolean("cadastre", p.cadastre)
            .putInt("cadastreOpacity", p.cadastreOpacity)
            .putString("hudFlip", p.hudFlip.name)
            .putBoolean("crashDetection", p.crashDetection)
            .putInt("fatigueMinutes", p.fatigueMinutes)
            .putBoolean("seamarks", p.seamarks)
            .putBoolean("knots", p.knots)
            .putBoolean("keepScreenOn", p.keepScreenOn)
            .putBoolean("overLockScreen", p.overLockScreen)
            .putBoolean("overLockAlways", p.overLockAlways)
            .putInt("pip", p.pip)
            .putInt("offTrackMeters", p.offTrackMeters)
            .putBoolean("english", p.english)
            .putBoolean("camerasEverywhere", p.camerasEverywhere)
            .putString("shareName", p.shareName)
            .putString("recActivity", p.recActivity)
            .putBoolean("recGate", p.recGate)
            .putBoolean("shareFast", p.shareFast)
            .putBoolean("fitnessOn", p.fitnessOn)
            .putString("sex", p.sex)
            .putInt("age", p.age)
            .putInt("heightCm", p.heightCm)
            .putInt("weightKg", p.weightKg)
            .putInt("goalSteps", p.goalSteps)
            .putInt("goalKm", p.goalKm)
            .putBoolean("goalNotify", p.goalNotify)
            .putBoolean("fitnessLive", p.fitnessLive)
            .putString("evModel", p.evModel)
            .putFloat("evKwh", p.evKwh)
            .putInt("evWhKm", p.evWhKm)
            .putInt("evDcKw", p.evDcKw)
            .putFloat("evAcKw", p.evAcKw)
            .putString("evPlugs", p.evPlugs)
            .putBoolean("evTesla", p.evTesla)
            .putInt("evMinPct", p.evMinPct)
            .putInt("evMaxPct", p.evMaxPct)
            .putInt("evSoc", p.evSoc)
            .putFloat("evPrice", p.evPrice)
            .putString("evPlan", p.evPlan)
            .putBoolean("evRange", p.evRange)
            .putString("ocmKey", p.ocmKey)
            .apply()
    }

    // Piccole cose persistenti fuori dalle preferenze principali
    fun putString(key: String, v: String?) = sp.edit().putString("x_$key", v).apply()
    fun getString(key: String): String? = sp.getString("x_$key", null)
}
