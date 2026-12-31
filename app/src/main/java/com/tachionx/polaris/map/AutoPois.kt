package com.tachionx.polaris.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import com.tachionx.polaris.data.tr

/**
 * Attività e luoghi mostrati da soli sulla mappa (bar, ristoranti, ospedali, chiese, distributori, negozi…),
 * presi dal livello "poi" degli stessi dati vettoriali della mappa: nessuna richiesta in più.
 * Qui: quali tipi si mostrano, con che simbolo e colore, e i disegni delle icone.
 */
object AutoPois {
    /**
     * [cls]: nome del tipo nei dati "OpenMapTiles" (satellite con nomi / con sentieri); [osm]: valori equivalenti nei dati
     * della mappa stradale, che usano direttamente le voci di OpenStreetMap.
     */
    class Kind(val cls: String, val emoji: String, val color: Int, val it: String, val en: String, val main: Boolean = false, val osm: List<String> = listOf(cls))

    private const val FOOD = 0xFFF57C00.toInt()
    private const val HEALTH = 0xFFE53935.toInt()
    private const val FUEL = 0xFF1E88E5.toInt()
    private const val SHOP = 0xFF3F7FD9.toInt()
    private const val SLEEP = 0xFFAD4BC4.toInt()
    private const val FAITH = 0xFF8D6E63.toInt()
    private const val CULTURE = 0xFF00897B.toInt()
    private const val SERVICE = 0xFF607D8B.toInt()
    private const val MOVE = 0xFF3949AB.toInt()
    private const val OUT = 0xFF43A047.toInt()

    /** "main": tipi che conviene vedere già da più lontano. */
    val kinds = listOf(
        Kind("hospital", "🏥", HEALTH, "Ospedale", "Hospital", main = true, osm = listOf("hospital", "clinic")),
        Kind("fuel", "⛽", FUEL, "Distributore", "Fuel station", main = true),
        Kind("lodging", "🛏", SLEEP, "Albergo", "Lodging", main = true, osm = listOf("hotel", "motel", "hostel", "guest_house", "alpine_hut", "chalet")),
        Kind("railway", "🚆", MOVE, "Stazione", "Station", main = true, osm = listOf("station", "train_station", "halt")),
        Kind("place_of_worship", "⛪", FAITH, "Luogo di culto", "Place of worship", main = true),
        Kind("museum", "🏛", CULTURE, "Museo", "Museum", main = true),
        Kind("castle", "🏰", CULTURE, "Castello", "Castle", main = true),
        Kind("attraction", "⭐", CULTURE, "Attrazione", "Attraction", main = true, osm = listOf("attraction", "viewpoint")),
        Kind("town_hall", "🏛", SERVICE, "Municipio", "Town hall", main = true, osm = listOf("townhall")),
        Kind("college", "🎓", SERVICE, "Università", "University", main = true, osm = listOf("university", "college")),
        Kind("harbor", "⚓", MOVE, "Porto", "Harbour", main = true, osm = listOf("marina", "ferry_terminal", "harbour")),
        Kind("aerialway", "🚡", MOVE, "Impianto di risalita", "Lift", main = true, osm = listOf("aerialway", "cable_car", "gondola", "chair_lift")),
        Kind("campsite", "⛺", OUT, "Campeggio", "Campsite", main = true, osm = listOf("camp_site", "caravan_site")),
        Kind("restaurant", "🍴", FOOD, "Ristorante", "Restaurant"),
        Kind("fast_food", "🍔", FOOD, "Fast food", "Fast food", osm = listOf("fast_food", "food_court")),
        Kind("cafe", "☕", FOOD, "Bar / caffè", "Café"),
        Kind("bar", "🍸", FOOD, "Bar", "Bar"),
        Kind("beer", "🍺", FOOD, "Pub", "Pub", osm = listOf("pub", "biergarten")),
        Kind("ice_cream", "🍦", FOOD, "Gelateria", "Ice cream"),
        Kind("bakery", "🥐", FOOD, "Panetteria", "Bakery", osm = listOf("bakery", "pastry")),
        Kind("pharmacy", "💊", HEALTH, "Farmacia", "Pharmacy"),
        Kind("doctors", "🩺", HEALTH, "Medico", "Doctor"),
        Kind("dentist", "🦷", HEALTH, "Dentista", "Dentist"),
        Kind("veterinary", "🐾", HEALTH, "Veterinario", "Vet"),
        Kind("shop", "🛍", SHOP, "Negozio", "Shop", osm = listOf("department_store", "mall", "books", "electronics", "hardware", "doityourself", "furniture", "florist", "jewelry", "optician", "shoes", "sports", "toys", "gift", "beauty", "hairdresser", "butcher", "greengrocer", "mobile_phone", "computer", "stationery", "kiosk", "newsagent", "tobacco", "chemist", "cosmetics", "pet", "garden_centre", "variety_store", "marketplace", "shop", "antiques", "houseware", "perfumery", "bag", "art", "music", "photo", "outdoor", "second_hand", "copyshop", "travel_agency", "confectionery", "chocolate", "deli", "seafood", "cheese", "tea", "coffee")),
        Kind("grocery", "🛒", SHOP, "Alimentari", "Grocery", osm = listOf("supermarket", "grocery", "convenience")),
        Kind("clothing_store", "👕", SHOP, "Abbigliamento", "Clothing", osm = listOf("clothes", "fashion", "boutique")),
        Kind("alcohol_shop", "🍷", SHOP, "Enoteca", "Wine shop", osm = listOf("alcohol", "wine")),
        Kind("laundry", "🧺", SHOP, "Lavanderia", "Laundry", osm = listOf("laundry", "dry_cleaning")),
        Kind("car", "🔧", SHOP, "Auto e officine", "Car services", osm = listOf("car_repair", "car", "car_wash", "car_parts", "tyres")),
        Kind("bicycle", "🚲", SHOP, "Biciclette", "Bicycles"),
        Kind("bank", "🏦", SERVICE, "Banca", "Bank"),
        Kind("atm", "🏧", SERVICE, "Bancomat", "ATM"),
        Kind("post", "✉️", SERVICE, "Poste", "Post office", osm = listOf("post_office")),
        Kind("school", "🏫", SERVICE, "Scuola", "School", osm = listOf("school", "kindergarten")),
        Kind("library", "📚", CULTURE, "Biblioteca", "Library"),
        Kind("police", "👮", SERVICE, "Polizia", "Police"),
        Kind("fire_station", "🚒", SERVICE, "Vigili del fuoco", "Fire station"),
        Kind("cinema", "🎬", CULTURE, "Cinema", "Cinema"),
        Kind("theatre", "🎭", CULTURE, "Teatro", "Theatre"),
        Kind("art_gallery", "🖼", CULTURE, "Galleria d'arte", "Art gallery", osm = listOf("gallery", "arts_centre")),
        Kind("music", "🎵", CULTURE, "Musica", "Music", osm = listOf("nightclub")),
        Kind("bus", "🚌", MOVE, "Fermata", "Stop", osm = listOf("bus_stop", "bus_station", "tram_stop")),
        Kind("parking", "🅿️", MOVE, "Parcheggio", "Parking"),
        Kind("swimming", "🏊", OUT, "Piscina", "Swimming", osm = listOf("swimming_pool", "water_park")),
        Kind("golf", "⛳", OUT, "Golf", "Golf", osm = listOf("golf_course")),
        Kind("pitch", "⚽", OUT, "Campo sportivo", "Sports pitch", osm = listOf("pitch", "sports_centre")),
        Kind("playground", "🛝", OUT, "Parco giochi", "Playground"),
        Kind("zoo", "🦁", OUT, "Zoo", "Zoo"),
        Kind("toilets", "🚻", SERVICE, "Bagni pubblici", "Toilets"),
        Kind("drinking_water", "🚰", FUEL, "Acqua potabile", "Drinking water"),
    )

    /** Già scritti dalla mappa stessa (aree) o inutili come icona. */
    val hidden = listOf("park", "cemetery", "stadium", "entrance", "garden", "forest", "nature_reserve", "wood", "waste_basket", "bollard", "gate",
        "lift_gate", "sally_port", "bicycle_parking", "recycling", "telephone", "bench", "information", "shelter", "dog_park", "office",
        "motorcycle_parking", "parking_space", "vending_machine", "post_box", "fountain", "picnic_table", "street_lamp", "tree", "platform",
        "crossing", "tram_level_crossing", "tram_crossing", "railway_crossing", "level_crossing", "traffic_signals", "switch", "signal", "give_way",
        "stop", "chair", "table", "parking_entrance", "pedestrian", "administrative", "place", "tomb", "buffer_stop", "turning_circle",
        "mini_roundabout", "speed_camera", "motorway_junction", "elevator", "steps", "subway_entrance", "clock", "hunting_stand", "surveillance")

    const val OTHER = "ap-other"
    fun image(cls: String) = "ap-$cls"
    fun label(cls: String): String = kinds.firstOrNull { it.cls == cls || cls in it.osm }?.let { tr(it.it, it.en) } ?: ""

    /** Dischetto bianco con bordo colorato e simbolo al centro (come i segnaposto delle mappe più diffuse). */
    fun badge(density: Float, emoji: String?, color: Int, sizeDp: Float): Bitmap {
        val s = (sizeDp * density).toInt().coerceAtLeast(8)
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = s / 2f
        // filo scuro esterno: stacca il dischetto anche su mappe chiare e su neve
        p.color = 0x55000000; c.drawCircle(r, r, r, p)
        p.color = color; c.drawCircle(r, r, r - density * 0.8f, p)
        p.color = 0xFFFFFFFF.toInt(); c.drawCircle(r, r, r - density * (if (emoji == null) 3.2f else 2.6f), p)
        if (emoji != null) {
            p.textSize = s * 0.50f; p.textAlign = Paint.Align.CENTER
            val fm = p.fontMetrics
            c.drawText(emoji, r, r - (fm.ascent + fm.descent) / 2f, p)
        } else { p.color = color; c.drawCircle(r, r, r * 0.34f, p) }
        return bmp
    }
}
