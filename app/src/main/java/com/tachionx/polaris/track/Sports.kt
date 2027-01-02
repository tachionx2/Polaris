package com.tachionx.polaris.track

import com.tachionx.polaris.data.tr

/** Uno sport del catalogo: nome, icona e profilo tecnico di registrazione/analisi a cui appoggiarsi. */
data class Sport(val id: String, private val it: String, private val en: String, val emoji: String, val profile: Activity, val group: Int) {
    val label get() = tr(it, en)
}

/**
 * Catalogo sport: tanti nomi, pochi profili tecnici. Aggiungerne uno è una riga.
 * Gruppi: 0 a piedi · 1 ruote · 2 neve · 3 acqua · 4 motore · 5 altro.
 */
object Sports {
    val AUTO = Sport("auto", "Automatica", "Automatic", "✨", Activity.AUTO, -1)

    val all: List<Sport> = listOf(
        AUTO,
        Sport("walk", "Camminata", "Walking", "🚶", Activity.WALK, 0),
        Sport("nordic", "Nordic walking", "Nordic walking", "🚶‍♀️", Activity.NORDIC, 0),
        Sport("hike", "Trekking / escursione", "Hiking", "🥾", Activity.HIKE, 0),
        Sport("mountain", "Alpinismo", "Mountaineering", "🏔️", Activity.HIKE, 0),
        Sport("ferrata", "Via ferrata", "Via ferrata", "⛓️", Activity.CLIMB, 0),
        Sport("climb", "Arrampicata", "Climbing", "🧗", Activity.CLIMB, 0),
        Sport("jog", "Jogging", "Jogging", "🏃", Activity.JOG, 0),
        Sport("run", "Corsa", "Running", "🏃‍♂️", Activity.RUN, 0),
        Sport("trail", "Trail running", "Trail running", "⛰️", Activity.RUN, 0),
        Sport("orient", "Orienteering", "Orienteering", "🧭", Activity.RUN, 0),
        Sport("bike", "Bici da strada", "Road cycling", "🚴", Activity.BIKE, 1),
        Sport("gravel", "Gravel / cicloturismo", "Gravel / touring", "🚲", Activity.BIKE, 1),
        Sport("ebike", "E-bike", "E-bike", "🔋", Activity.BIKE, 1),
        Sport("mtb", "Mountain bike", "Mountain bike", "🚵", Activity.MTB, 1),
        Sport("downhill", "Downhill / enduro MTB", "Downhill / enduro MTB", "🚵‍♂️", Activity.MTB, 1),
        Sport("skate", "Pattini / skateboard", "Skates / skateboard", "🛼", Activity.BIKE, 1),
        Sport("scooter", "Monopattino", "E-scooter", "🛴", Activity.BIKE, 1),
        Sport("ski", "Sci alpino", "Alpine skiing", "⛷️", Activity.SKI, 2),
        Sport("snowboard", "Snowboard", "Snowboard", "🏂", Activity.SKI, 2),
        Sport("skitour", "Scialpinismo", "Ski touring", "🎿", Activity.SKI_XC, 2),
        Sport("xc", "Sci di fondo", "Cross-country ski", "🎿", Activity.SKI_XC, 2),
        Sport("snowshoe", "Ciaspole", "Snowshoeing", "❄️", Activity.HIKE, 2),
        Sport("skate_ice", "Pattinaggio su ghiaccio", "Ice skating", "⛸️", Activity.BIKE, 2),
        Sport("sled", "Slittino / motoslitta", "Sled / snowmobile", "🛷", Activity.MOTOCROSS, 2),
        Sport("swim", "Nuoto in acque libere", "Open-water swim", "🏊", Activity.PADDLE, 3),
        Sport("kayak", "Kayak / canoa", "Kayak / canoe", "🛶", Activity.PADDLE, 3),
        Sport("rafting", "Rafting / torrentismo", "Rafting / canyoning", "🌊", Activity.PADDLE, 3),
        Sport("sup", "SUP", "SUP", "🏄‍♀️", Activity.PADDLE, 3),
        Sport("row", "Canottaggio", "Rowing", "🚣", Activity.PADDLE, 3),
        Sport("surf", "Surf", "Surfing", "🏄", Activity.PADDLE, 3),
        Sport("sail", "Vela", "Sailing", "⛵", Activity.BOAT, 3),
        Sport("windsurf", "Windsurf / kitesurf", "Windsurf / kitesurf", "🪁", Activity.BOAT, 3),
        Sport("jetski", "Moto d'acqua", "Jet ski", "🚤", Activity.BOAT, 3),
        Sport("boat", "Barca a motore", "Motorboat", "🛥️", Activity.BOAT, 3),
        Sport("motocross", "Motocross", "Motocross", "🏁", Activity.MOTOCROSS, 4),
        Sport("enduro", "Enduro / trial", "Enduro / trial", "🏍️", Activity.MOTOCROSS, 4),
        Sport("quad", "Quad / fuoristrada", "Quad / off-road", "🚙", Activity.MOTOCROSS, 4),
        Sport("kart", "Kart / pista", "Karting / track", "🏎️", Activity.MOTOCROSS, 4),
        Sport("moto", "Moto su strada", "Road motorbike", "🏍️", Activity.MOTO, 4),
        Sport("car", "Auto / viaggio", "Car / trip", "🚗", Activity.CAR, 4),
        Sport("horse", "Equitazione", "Horse riding", "🐎", Activity.HORSE, 5),
        Sport("fly", "Parapendio / deltaplano", "Paragliding", "🪂", Activity.MOTO, 5),
        Sport("golf", "Golf", "Golf", "⛳", Activity.WALK, 5),
        Sport("dog", "Passeggiata col cane", "Dog walk", "🐕", Activity.WALK, 5),
        Sport("hunt", "Caccia / pesca", "Hunting / fishing", "🎣", Activity.HIKE, 5),
        Sport("other", "Altro", "Other", "📍", Activity.AUTO, 5),
    )

    fun groupLabel(g: Int) = when (g) {
        0 -> tr("A piedi", "On foot"); 1 -> tr("Ruote", "Wheels"); 2 -> tr("Neve", "Snow")
        3 -> tr("Acqua", "Water"); 4 -> tr("Motori", "Motor"); else -> tr("Altro", "Other")
    }

    /** Cerca per id, oppure per vecchio nome di profilo (compatibilità). */
    fun of(id: String?): Sport? {
        if (id.isNullOrBlank()) return null
        all.firstOrNull { it.id == id }?.let { return it }
        val prof = Activity.entries.firstOrNull { it.name == id } ?: return null
        return all.firstOrNull { it.profile == prof && it.group >= 0 } ?: Sport(prof.name, prof.label, prof.label, prof.emoji, prof, 5)
    }

    fun fromVehicle(v: com.tachionx.polaris.data.Vehicle): Sport = when (v) {
        com.tachionx.polaris.data.Vehicle.CAR, com.tachionx.polaris.data.Vehicle.ECAR -> of("car")!!
        com.tachionx.polaris.data.Vehicle.MOTO -> of("moto")!!
        com.tachionx.polaris.data.Vehicle.SCOOTER -> of("scooter")!!
        com.tachionx.polaris.data.Vehicle.BIKE -> of("bike")!!
        com.tachionx.polaris.data.Vehicle.MTB -> of("mtb")!!
        com.tachionx.polaris.data.Vehicle.FOOT -> of("walk")!!
        com.tachionx.polaris.data.Vehicle.OFFROAD -> of("enduro")!!
        com.tachionx.polaris.data.Vehicle.BOAT -> of("boat")!!
    }

    fun search(q: String): List<Sport> {
        val k = q.trim().lowercase()
        if (k.isEmpty()) return all
        return all.filter { s -> listOf(s.label, s.id, s.profile.label).any { it.lowercase().contains(k) } }
    }

    /**
     * Riconosce lo sport di una registrazione "Automatica" dalle velocità e dalle quote.
     * Prudente: in caso di dubbio resta generico. L'utente può sempre cambiarlo.
     */
    fun detect(st: TrackStats, durationS: Double): Sport {
        val v = st.avgMovingKmh
        val max = st.maxKmh
        val drop = st.descent
        return when {
            durationS < 30 || st.distanceM < 50 -> of("other")!!
            st.descents >= 2 && drop > 300 && max > 25 -> of("ski")!!
            v < 6.5 && max < 14 -> if (st.ascent > 300) of("hike")!! else of("walk")!!
            v < 14 && max < 25 -> of("run")!!
            v < 32 && max < 70 -> if (st.ascent > 400 || drop > 400) of("mtb")!! else of("bike")!!
            else -> of("car")!!
        }
    }
}
