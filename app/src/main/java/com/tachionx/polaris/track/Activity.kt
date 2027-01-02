package com.tachionx.polaris.track

import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr

/**
 * Profilo di registrazione per attività: ogni sport ha campionamento, filtri e statistiche ottimizzati.
 * [stepM] distanza minima tra due punti · [gapMs] punto forzato ogni tot ms anche se lenti
 * [maxKmh] velocità oltre la quale un salto è un errore GPS · [movingKmh] sotto = fermo
 * [maxAcc] precisione GPS minima accettata (m) · [pace] mostra il passo (min/km) invece dei km/h
 * [splitM] lunghezza dei parziali · [gravity] sport in discesa (conta le discese) · [gateM] raggio del traguardo
 */
enum class Activity(
    private val it: String, private val en: String, val emoji: String,
    val stepM: Double, val gapMs: Long, val maxKmh: Double, val movingKmh: Double, val maxAcc: Float,
    val pace: Boolean, val splitM: Double, val gravity: Boolean, val gateM: Double,
) {
    /** Universale: va bene per qualsiasi cosa, lo sport si riconosce o si sceglie a fine registrazione. */
    AUTO("Automatica", "Automatic", "✨", 3.0, 3_000, 300.0, 1.0, 30f, false, 1000.0, false, 20.0),
    WALK("Camminata", "Walk", "🚶", 3.0, 8_000, 14.0, 1.2, 25f, true, 1000.0, false, 12.0),
    NORDIC("Nordic walking", "Nordic walking", "🚶‍♀️", 3.0, 8_000, 15.0, 1.2, 25f, true, 1000.0, false, 12.0),
    HIKE("Trekking", "Hiking", "🥾", 4.0, 10_000, 15.0, 0.8, 30f, true, 1000.0, false, 15.0),
    JOG("Jogging", "Jogging", "🏃", 3.0, 5_000, 25.0, 3.0, 25f, true, 1000.0, false, 12.0),
    RUN("Corsa", "Running", "🏃‍♂️", 2.5, 3_000, 40.0, 4.0, 25f, true, 1000.0, false, 12.0),
    SKI_XC("Sci di fondo", "Cross-country ski", "🎿", 3.0, 5_000, 60.0, 3.0, 25f, false, 1000.0, false, 15.0),
    SKI("Sci alpino", "Alpine ski", "⛷️", 3.0, 3_000, 140.0, 4.0, 30f, false, 1000.0, true, 20.0),
    BIKE("Bici", "Cycling", "🚴", 5.0, 5_000, 90.0, 4.0, 30f, false, 5000.0, false, 15.0),
    MTB("MTB / Downhill", "MTB / Downhill", "🚵", 3.0, 3_000, 100.0, 3.0, 30f, false, 1000.0, true, 15.0),
    MOTOCROSS("Motocross / Enduro", "Motocross / Enduro", "🏁", 3.0, 2_000, 170.0, 5.0, 30f, false, 1000.0, false, 20.0),
    MOTO("Moto", "Motorbike", "🏍️", 8.0, 10_000, 320.0, 5.0, 40f, false, 10_000.0, false, 25.0),
    CAR("Auto", "Car", "🚗", 10.0, 15_000, 300.0, 5.0, 50f, false, 10_000.0, false, 30.0),
    BOAT("Barca", "Boat", "⛵", 10.0, 15_000, 120.0, 1.5, 50f, false, 1852.0, false, 30.0),
    PADDLE("Pagaia / nuoto", "Paddle / swim", "🛶", 3.0, 6_000, 30.0, 0.8, 35f, false, 1000.0, false, 15.0),
    HORSE("Equitazione", "Horse riding", "🐎", 4.0, 5_000, 75.0, 1.5, 30f, false, 1000.0, false, 15.0),
    CLIMB("Arrampicata", "Climbing", "🧗", 2.0, 15_000, 10.0, 0.2, 30f, false, 100.0, false, 10.0);

    val label get() = tr(it, en)

    companion object {
        fun of(name: String?): Activity? = entries.firstOrNull { it.name == name } ?: Sports.of(name)?.profile

        fun fromVehicle(v: Vehicle): Activity = when (v) {
            Vehicle.CAR, Vehicle.ECAR -> CAR
            Vehicle.MOTO -> MOTO
            Vehicle.SCOOTER, Vehicle.BIKE -> BIKE
            Vehicle.MTB -> MTB
            Vehicle.FOOT -> WALK
            Vehicle.OFFROAD -> MOTOCROSS
            Vehicle.BOAT -> BOAT
        }

        /** Passo in min:ss al km. */
        fun pace(kmh: Double): String {
            if (kmh < 0.5) return "—"
            val s = (3600.0 / kmh).toInt()
            if (s >= 3600) return "—"
            return "%d:%02d".format(s / 60, s % 60)
        }
    }
}
