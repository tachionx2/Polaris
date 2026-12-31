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
    class Kind(val cls: String, val emoji: String, val color: Int, val it: String, val en: String, val main: Boolean = false)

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
        Kind("hospital", "🏥", HEALTH, "Ospedale", "Hospital", main = true),
        Kind("fuel", "⛽", FUEL, "Distributore", "Fuel station", main = true),
        Kind("lodging", "🛏", SLEEP, "Albergo", "Lodging", main = true),
        Kind("railway", "🚆", MOVE, "Stazione", "Station", main = true),
        Kind("place_of_worship", "⛪", FAITH, "Luogo di culto", "Place of worship", main = true),
        Kind("museum", "🏛", CULTURE, "Museo", "Museum", main = true),
        Kind("castle", "🏰", CULTURE, "Castello", "Castle", main = true),
        Kind("attraction", "⭐", CULTURE, "Attrazione", "Attraction", main = true),
        Kind("town_hall", "🏛", SERVICE, "Municipio", "Town hall", main = true),
        Kind("college", "🎓", SERVICE, "Università", "University", main = true),
        Kind("harbor", "⚓", MOVE, "Porto", "Harbour", main = true),
        Kind("aerialway", "🚡", MOVE, "Impianto di risalita", "Lift", main = true),
        Kind("campsite", "⛺", OUT, "Campeggio", "Campsite", main = true),
        Kind("restaurant", "🍴", FOOD, "Ristorante", "Restaurant"),
        Kind("fast_food", "🍔", FOOD, "Fast food", "Fast food"),
        Kind("cafe", "☕", FOOD, "Bar / caffè", "Café"),
        Kind("bar", "🍸", FOOD, "Bar", "Bar"),
        Kind("beer", "🍺", FOOD, "Pub", "Pub"),
        Kind("ice_cream", "🍦", FOOD, "Gelateria", "Ice cream"),
        Kind("bakery", "🥐", FOOD, "Panetteria", "Bakery"),
        Kind("pharmacy", "💊", HEALTH, "Farmacia", "Pharmacy"),
        Kind("doctors", "🩺", HEALTH, "Medico", "Doctor"),
        Kind("dentist", "🦷", HEALTH, "Dentista", "Dentist"),
        Kind("veterinary", "🐾", HEALTH, "Veterinario", "Vet"),
        Kind("shop", "🛍", SHOP, "Negozio", "Shop"),
        Kind("grocery", "🛒", SHOP, "Alimentari", "Grocery"),
        Kind("clothing_store", "👕", SHOP, "Abbigliamento", "Clothing"),
        Kind("alcohol_shop", "🍷", SHOP, "Enoteca", "Wine shop"),
        Kind("laundry", "🧺", SHOP, "Lavanderia", "Laundry"),
        Kind("car", "🔧", SHOP, "Auto e officine", "Car services"),
        Kind("bicycle", "🚲", SHOP, "Biciclette", "Bicycles"),
        Kind("bank", "🏦", SERVICE, "Banca", "Bank"),
        Kind("atm", "🏧", SERVICE, "Bancomat", "ATM"),
        Kind("post", "✉️", SERVICE, "Poste", "Post office"),
        Kind("school", "🏫", SERVICE, "Scuola", "School"),
        Kind("library", "📚", CULTURE, "Biblioteca", "Library"),
        Kind("police", "👮", SERVICE, "Polizia", "Police"),
        Kind("fire_station", "🚒", SERVICE, "Vigili del fuoco", "Fire station"),
        Kind("cinema", "🎬", CULTURE, "Cinema", "Cinema"),
        Kind("theatre", "🎭", CULTURE, "Teatro", "Theatre"),
        Kind("art_gallery", "🖼", CULTURE, "Galleria d'arte", "Art gallery"),
        Kind("music", "🎵", CULTURE, "Musica", "Music"),
        Kind("bus", "🚌", MOVE, "Fermata", "Stop"),
        Kind("parking", "🅿️", MOVE, "Parcheggio", "Parking"),
        Kind("swimming", "🏊", OUT, "Piscina", "Swimming"),
        Kind("golf", "⛳", OUT, "Golf", "Golf"),
        Kind("pitch", "⚽", OUT, "Campo sportivo", "Sports pitch"),
        Kind("playground", "🛝", OUT, "Parco giochi", "Playground"),
        Kind("zoo", "🦁", OUT, "Zoo", "Zoo"),
    )

    /** Già scritti dalla mappa stessa (aree) o inutili come icona. */
    val hidden = listOf("park", "cemetery", "stadium", "entrance", "garden")

    const val OTHER = "ap-other"
    fun image(cls: String) = "ap-$cls"
    fun label(cls: String): String = kinds.firstOrNull { it.cls == cls }?.let { tr(it.it, it.en) } ?: ""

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
