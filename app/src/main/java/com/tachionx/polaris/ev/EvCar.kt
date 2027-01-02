package com.tachionx.polaris.ev

import com.tachionx.polaris.data.Prefs
import com.tachionx.polaris.data.tr

/** Prese di ricarica: CCS e CHAdeMO sono rapide (corrente continua), Tipo 2 è lenta (alternata). */
enum class Plug(private val it: String, private val en: String, val dc: Boolean) {
    CCS("CCS", "CCS", true), CHADEMO("CHAdeMO", "CHAdeMO", true), TYPE2("Tipo 2", "Type 2", false);
    val label get() = tr(it, en)

    companion object {
        fun parse(s: String): Set<Plug> = s.split(',').mapNotNull { n -> entries.firstOrNull { it.name == n.trim() } }.toSet()
        fun format(p: Set<Plug>): String = entries.filter { it in p }.joinToString(",") { it.name }
    }
}

/** Dati dell'auto che servono ai calcoli. */
data class EvCar(
    /** Batteria utilizzabile, kWh. */
    val kwh: Double,
    /** Consumo medio reale, Wh/km. */
    val whKm: Double,
    val dcKw: Double,
    val acKw: Double,
    val plugs: Set<Plug>,
    val tesla: Boolean,
) {
    /** Massa indicativa, per il calcolo di salite e discese. */
    val massKg get() = 1250.0 + 9.0 * kwh
    val hasDc get() = dcKw >= 1 && plugs.any { it.dc }

    companion object {
        fun of(p: Prefs) = EvCar(
            kwh = p.evKwh.toDouble().coerceIn(5.0, 250.0),
            whKm = p.evWhKm.toDouble().coerceIn(60.0, 500.0),
            dcKw = p.evDcKw.toDouble().coerceAtLeast(0.0),
            acKw = p.evAcKw.toDouble().coerceAtLeast(0.0),
            plugs = Plug.parse(p.evPlugs).ifEmpty { setOf(Plug.TYPE2) },
            tesla = p.evTesla,
        )
    }
}

/** Modello pronto da scegliere: valori indicativi (batteria utilizzabile, consumo reale medio), tutti modificabili. */
data class EvModel(val name: String, val kwh: Float, val whKm: Int, val dcKw: Int, val acKw: Float, val plugs: String = "CCS,TYPE2", val tesla: Boolean = false) {
    fun apply(p: Prefs) = p.copy(evModel = name, evKwh = kwh, evWhKm = whKm, evDcKw = dcKw, evAcKw = acKw, evPlugs = plugs, evTesla = tesla)
}

object EvModels {
    val all = listOf(
        EvModel("Tesla Model Y (trazione posteriore)", 60f, 164, 175, 11f, tesla = true),
        EvModel("Tesla Model Y Long Range", 75f, 168, 250, 11f, tesla = true),
        EvModel("Tesla Model 3 (trazione posteriore)", 57.5f, 142, 170, 11f, tesla = true),
        EvModel("Tesla Model 3 Long Range", 75f, 149, 250, 11f, tesla = true),
        EvModel("Škoda Elroq 60", 59f, 160, 165, 11f),
        EvModel("Škoda Elroq 85", 77f, 171, 175, 11f),
        EvModel("Škoda Enyaq 85", 77f, 175, 175, 11f),
        EvModel("Volkswagen ID.3 Pro", 59f, 165, 165, 11f),
        EvModel("Volkswagen ID.4 Pro", 77f, 180, 175, 11f),
        EvModel("Volkswagen ID.7 Pro", 77f, 160, 175, 11f),
        EvModel("Cupra Born 59 kWh", 59f, 165, 165, 11f),
        EvModel("Audi Q4 e-tron 45", 77f, 180, 175, 11f),
        EvModel("Renault 5 E-Tech 52 kWh", 52f, 158, 100, 11f),
        EvModel("Renault 5 E-Tech 40 kWh", 40f, 155, 80, 11f),
        EvModel("Renault Megane E-Tech 60 kWh", 60f, 160, 130, 22f),
        EvModel("Renault Scenic E-Tech 87 kWh", 87f, 175, 150, 11f),
        EvModel("Renault Zoe R135 (52 kWh)", 52f, 165, 46, 22f),
        EvModel("Renault Twingo Electric (solo Tipo 2)", 21.3f, 160, 0, 22f, plugs = "TYPE2"),
        EvModel("Fiat 500e 42 kWh", 37.3f, 160, 85, 11f),
        EvModel("Fiat Grande Panda Elettrica", 43.8f, 170, 100, 7.4f),
        EvModel("Citroën ë-C3", 43.7f, 170, 100, 7.4f),
        EvModel("Peugeot e-208 51 kWh", 48.1f, 155, 100, 11f),
        EvModel("Opel Corsa Electric 51 kWh", 48.1f, 160, 100, 11f),
        EvModel("Jeep Avenger elettrica", 50.8f, 165, 100, 11f),
        EvModel("Dacia Spring", 25f, 150, 30, 7f),
        EvModel("Leapmotor T03", 37.3f, 165, 48, 6.6f),
        EvModel("BYD Dolphin 60 kWh", 60.5f, 165, 88, 11f),
        EvModel("BYD Atto 3", 60.5f, 185, 88, 11f),
        EvModel("BYD Seal 82 kWh", 82.5f, 175, 150, 11f),
        EvModel("MG4 Electric 64 kWh", 61.7f, 170, 140, 11f),
        EvModel("Hyundai Kona Electric 65 kWh", 64.8f, 160, 102, 11f),
        EvModel("Hyundai Ioniq 5 84 kWh", 80f, 185, 240, 11f),
        EvModel("Kia EV3 81 kWh", 78f, 170, 128, 11f),
        EvModel("Kia EV6 84 kWh", 80f, 180, 240, 11f),
        EvModel("Volvo EX30 Extended Range", 64f, 170, 153, 11f),
        EvModel("Mini Cooper SE (2024)", 49.2f, 155, 95, 11f),
        EvModel("BMW iX1 eDrive20", 64.7f, 170, 130, 11f),
        EvModel("BMW i4 eDrive40", 81f, 165, 205, 11f),
        EvModel("Mercedes EQA 250+", 70.5f, 170, 100, 11f),
        EvModel("Ford Explorer elettrica 77 kWh", 77f, 175, 135, 11f),
        EvModel("Polestar 2 Long Range", 79f, 170, 205, 11f),
        EvModel("Toyota bZ4X", 64f, 185, 150, 11f),
        EvModel("Nissan Leaf 40 kWh (CHAdeMO)", 39f, 170, 46, 6.6f, plugs = "CHADEMO,TYPE2"),
        EvModel("Nissan Leaf e+ 62 kWh (CHAdeMO)", 59f, 180, 70, 6.6f, plugs = "CHADEMO,TYPE2"),
        EvModel("Smart EQ fortwo (solo Tipo 2)", 16.7f, 165, 0, 4.6f, plugs = "TYPE2"),
    )
}
