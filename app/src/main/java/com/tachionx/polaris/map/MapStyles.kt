package com.tachionx.polaris.map

import com.tachionx.polaris.data.MapLayer
import com.tachionx.polaris.net.Http
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Stili mappa gratuiti. La mappa stradale vettoriale (CARTO/OSM) viene "ritinta" con le palette
 * Polaris: Sabbia (chiaro, beige opaco) e Roccia (scuro, bruno caldo satinato).
 */
object MapStyles {
    const val LIGHT_URL = "https://basemaps.cartocdn.com/gl/voyager-gl-style/style.json"
    const val DARK_URL = "https://basemaps.cartocdn.com/gl/dark-matter-gl-style/style.json"

    private const val ESRI_SAT = "https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/{z}/{y}/{x}"
    private const val TOPO = "https://tile.opentopomap.org/{z}/{x}/{y}.png"
    private const val LABELS = "https://basemaps.cartocdn.com/rastertiles/voyager_only_labels/{z}/{x}/{y}.png"
    private const val SEAMARKS = "https://tiles.openseamap.org/seamark/{z}/{x}/{y}.png"

    private var cacheDir: File? = null
    fun init(dir: File) { cacheDir = File(dir, "styles").apply { mkdirs() } }

    /** Palette di ritintura. */
    private data class Tint(
        val neutralHue: Float, val neutralSat: Float,
        val waterHue: Float, val waterSat: Float,
        val greenHue: Float, val greenSatMul: Float,
        val accentSatMul: Float, val lightCap: Float, val darkFloor: Float,
    )

    private val SAND = Tint(38f, 0.30f, 192f, 0.22f, 72f, 0.45f, 0.70f, 0.93f, 0.0f)
    private val ROCK = Tint(26f, 0.22f, 200f, 0.18f, 60f, 0.35f, 0.65f, 1.0f, 0.07f)

    suspend fun styleJson(layer: MapLayer, dark: Boolean, seamarks: Boolean): String = withContext(Dispatchers.Default) {
        val base = when (layer) {
            MapLayer.STREET -> tintedVector(dark)
            MapLayer.SATELLITE -> raster(listOf("sat" to ESRI_SAT), 19, "© Esri, Maxar, Earthstar")
            MapLayer.HYBRID -> raster(listOf("sat" to ESRI_SAT, "lbl" to LABELS), 19, "© Esri · © CARTO · © OpenStreetMap")
            MapLayer.TRAILS -> trails()
            MapLayer.TOPO -> raster(listOf("topo" to TOPO), 17, "© OpenTopoMap (CC-BY-SA) · © OpenStreetMap")
        }
        if (!seamarks) base else addRaster(base, "seamarks", SEAMARKS, 18)
    }

    private fun raster(sources: List<Pair<String, String>>, maxZoom: Int, attribution: String): String {
        val src = JSONObject()
        val layers = JSONArray()
        layers.put(JSONObject().put("id", "bg").put("type", "background").put("paint", JSONObject().put("background-color", "#1b1714")))
        for ((id, url) in sources) {
            src.put(id, JSONObject().put("type", "raster").put("tiles", JSONArray().put(url))
                .put("tileSize", 256).put("maxzoom", maxZoom).put("attribution", attribution))
            layers.put(JSONObject().put("id", id).put("type", "raster").put("source", id))
        }
        return JSONObject().put("version", 8).put("name", "polaris-raster").put("sources", src).put("layers", layers).toString()
    }

    private const val CARTO_VECTOR = "https://tiles.basemaps.cartocdn.com/vector/carto.streets/v1/tiles.json"

    /**
     * Satellite con sopra la rete di strade e sentieri di OpenStreetMap (gli stessi dati della mappa stradale),
     * in colori che risaltano sulla foto: sentieri e mulattiere in giallo acceso tratteggiato, sterrate in arancione,
     * strade in chiaro. Sopra a tutto i nomi, come nella mappa ibrida.
     */
    private fun trails(): String {
        val o = JSONObject(raster(listOf("sat" to ESRI_SAT), 19, "© Esri, Maxar, Earthstar · © CARTO · © OpenStreetMap"))
        val src = o.getJSONObject("sources")
        src.put("roads", JSONObject().put("type", "vector").put("url", CARTO_VECTOR))
        val layers = o.getJSONArray("layers")
        fun width(vararg stops: Double) = JSONArray().put("interpolate").put(JSONArray().put("linear")).put(JSONArray().put("zoom")).also { a -> stops.forEach { a.put(it) } }
        fun line(id: String, classes: List<String>, color: String, opacity: Double, minZoom: Int, w: JSONArray, dash: List<Double>? = null, round: Boolean = true) {
            val filter = JSONArray().put("all").put(JSONArray().put("==").put("\$type").put("LineString"))
                .put(JSONArray().put("in").put("class").also { f -> classes.forEach { f.put(it) } })
            val paint = JSONObject().put("line-color", color).put("line-opacity", opacity).put("line-width", w)
            if (dash != null) paint.put("line-dasharray", JSONArray().also { d -> dash.forEach { d.put(it) } })
            layers.put(JSONObject().put("id", id).put("type", "line").put("source", "roads").put("source-layer", "transportation")
                .put("minzoom", minZoom).put("filter", filter)
                .put("layout", JSONObject().put("line-join", "round").put("line-cap", if (round) "round" else "butt")).put("paint", paint))
        }
        val main = listOf("motorway", "trunk", "primary", "secondary", "tertiary")
        val small = listOf("minor", "service")
        // bordo scuro sotto ogni tratto: lo stacca dalla foto qualunque sia il colore del terreno
        line("tr-main-case", main, "#1b1714", 0.45, 6, width(6.0, 1.6, 12.0, 3.2, 16.0, 7.0, 19.0, 13.0))
        line("tr-small-case", small, "#1b1714", 0.40, 12, width(12.0, 1.4, 16.0, 4.4, 19.0, 9.0))
        line("tr-track-case", listOf("track"), "#1b1714", 0.55, 11, width(11.0, 2.0, 15.0, 4.0, 19.0, 6.5))
        line("tr-path-case", listOf("path"), "#1b1714", 0.55, 11, width(11.0, 1.8, 15.0, 3.6, 19.0, 5.6))
        line("tr-main", main, "#fff1a8", 0.80, 6, width(6.0, 0.7, 12.0, 1.8, 16.0, 4.6, 19.0, 9.5))
        line("tr-small", small, "#ffffff", 0.70, 12, width(12.0, 0.6, 16.0, 2.4, 19.0, 6.0))
        // sterrate e carrarecce: arancione pieno
        line("tr-track", listOf("track"), "#ff7a00", 1.0, 11, width(11.0, 1.0, 15.0, 2.4, 19.0, 4.2))
        // sentieri, mulattiere, percorsi pedonali e ciclabili: giallo acceso tratteggiato
        line("tr-path", listOf("path"), "#ffea00", 1.0, 11, width(11.0, 0.9, 15.0, 2.0, 19.0, 3.4), dash = listOf(2.2, 1.4), round = false)
        // in città marciapiedi, attraversamenti e scale riempirebbero la foto di giallo: più sottili e tenui, e solo da vicino;
        // le banchine delle stazioni non si disegnano (se il dato non distingue i tipi, tutto resta come sentiero)
        val urban = listOf("footway", "pedestrian", "steps", "sidewalk", "crossing")
        val hidden = listOf("platform", "corridor")
        fun sub(op: String, l: List<String>) = JSONArray().put(op).put("subclass").also { f -> l.forEach { f.put(it) } }
        for (i in 0 until layers.length()) {
            val l = layers.getJSONObject(i)
            if (l.optString("id") == "tr-path" || l.optString("id") == "tr-path-case") l.getJSONArray("filter").put(sub("!in", urban + hidden))
        }
        line("tr-foot", listOf("path"), "#fff27a", 0.85, 15, width(15.0, 0.8, 19.0, 2.2), dash = listOf(1.4, 1.4), round = false)
        layers.getJSONObject(layers.length() - 1).getJSONArray("filter").put(sub("in", urban))
        vectorLabels(o, "roads")
        return o.put("name", "polaris-trails").toString()
    }

    private const val CARTO_GLYPHS = "https://tiles.basemaps.cartocdn.com/fonts/{fontstack}/{range}.pbf"
    private val FONT_REGULAR = listOf("Montserrat Regular", "Open Sans Regular", "Noto Sans Regular", "HanWangHeiLight Regular", "NanumBarunGothic Regular")
    private val FONT_MEDIUM = listOf("Montserrat Medium", "Open Sans Bold", "Noto Sans Regular", "HanWangHeiLight Regular", "NanumBarunGothic Regular")

    /** Nomi (località, strade, cime) presi dai dati vettoriali e scritti in bianco con bordo scuro, leggibili sulla foto. */
    private fun vectorLabels(o: JSONObject, source: String) {
        o.put("glyphs", CARTO_GLYPHS)
        val layers = o.getJSONArray("layers")
        fun arr(l: List<Any>) = JSONArray().also { a -> l.forEach { a.put(it) } }
        fun label(id: String, sourceLayer: String, filter: JSONArray?, minZoom: Int, maxZoom: Int?, font: List<String>, size: JSONArray, alongLine: Boolean = false) {
            val layout = JSONObject().put("text-field", "{name}").put("text-font", arr(font)).put("text-size", size).put("text-max-width", 8)
            if (alongLine) layout.put("symbol-placement", "line").put("symbol-spacing", 320) else layout.put("text-padding", 4)
            val l = JSONObject().put("id", id).put("type", "symbol").put("source", source).put("source-layer", sourceLayer).put("minzoom", minZoom)
                .put("layout", layout)
                .put("paint", JSONObject().put("text-color", "#ffffff").put("text-halo-color", "rgba(20,16,12,0.88)").put("text-halo-width", 1.6))
            if (maxZoom != null) l.put("maxzoom", maxZoom)
            if (filter != null) l.put("filter", filter)
            layers.put(l)
        }
        fun size(vararg stops: Double) = JSONArray().put("interpolate").put(JSONArray().put("linear")).put(JSONArray().put("zoom")).also { a -> stops.forEach { a.put(it) } }
        fun classes(vararg c: String) = JSONArray().put("in").put("class").also { f -> c.forEach { f.put(it) } }
        label("lb-road", "transportation_name", null, 14, null, FONT_REGULAR, size(14.0, 10.5, 18.0, 13.0), alongLine = true)
        label("lb-peak", "mountain_peak", null, 11, null, FONT_REGULAR, size(11.0, 10.5, 16.0, 13.0))
        layers.getJSONObject(layers.length() - 2).let { l ->   // A: come CARTO (stops, rgba)
            l.getJSONObject("layout").put("text-size", JSONObject().put("stops", JSONArray().put(JSONArray().put(14).put(10)).put(JSONArray().put(18).put(13))))
            l.put("paint", JSONObject().put("text-color", "rgba(255, 255, 255, 1)").put("text-halo-color", "#111").put("text-halo-width", 1))
        }
        layers.getJSONObject(layers.length() - 1).let { l ->   // B: dimensione fissa
            l.getJSONObject("layout").put("text-size", 12)
            l.put("paint", JSONObject().put("text-color", "#ffffff").put("text-halo-color", "#111111").put("text-halo-width", 1.5))
        }
        label("lb-small", "place", classes("hamlet", "neighbourhood", "suburb", "isolated_dwelling"), 12, null, FONT_REGULAR, size(12.0, 11.0, 16.0, 14.0))
        label("lb-village", "place", classes("village"), 10, null, FONT_MEDIUM, size(10.0, 11.0, 16.0, 16.0))
        label("lb-town", "place", classes("town"), 7, 16, FONT_MEDIUM, size(7.0, 11.0, 14.0, 17.0))
        label("lb-city", "place", classes("city"), 4, 15, FONT_MEDIUM, size(4.0, 11.0, 12.0, 20.0))
    }

    private fun addRaster(styleJson: String, id: String, url: String, maxZoom: Int): String {
        val o = JSONObject(styleJson)
        o.getJSONObject("sources").put(id, JSONObject().put("type", "raster").put("tiles", JSONArray().put(url)).put("tileSize", 256).put("maxzoom", maxZoom))
        o.getJSONArray("layers").put(JSONObject().put("id", id).put("type", "raster").put("source", id))
        return o.toString()
    }

    private suspend fun tintedVector(dark: Boolean): String {
        val name = if (dark) "rock_v3.json" else "sand_v3.json"
        val out = cacheDir?.let { File(it, name) }
        val raw = cacheDir?.let { File(it, if (dark) "dark_raw.json" else "light_raw.json") }
        val url = if (dark) DARK_URL else LIGHT_URL
        val fresh = out != null && out.exists() && System.currentTimeMillis() - out.lastModified() < 7 * 24 * 3600_000L
        if (fresh) return out!!.readText()
        val text = runCatching { Http.get(url) }.getOrNull()
            ?: raw?.takeIf { it.exists() }?.readText()
            ?: out?.takeIf { it.exists() }?.readText()
            ?: return fallback(dark)
        raw?.writeText(text)
        val tinted = runCatching { tint(JSONObject(text), if (dark) ROCK else SAND, dark).toString() }.getOrDefault(text)
        out?.writeText(tinted)
        return tinted
    }

    private fun fallback(dark: Boolean) = JSONObject().put("version", 8).put("sources", JSONObject())
        .put("layers", JSONArray().put(JSONObject().put("id", "bg").put("type", "background")
            .put("paint", JSONObject().put("background-color", if (dark) "#1e1814" else "#e6dcc8")))).toString()

    private fun tint(style: JSONObject, t: Tint, dark: Boolean): JSONObject {
        val layers = style.optJSONArray("layers") ?: return style
        for (i in 0 until layers.length()) {
            val l = layers.getJSONObject(i)
            val lid = l.optString("id")
            // Mappa minimalista: niente numeri civici e meno rumore visivo
            if (lid.contains("housenumber", true) || lid.contains("housenum", true)) {
                l.put("layout", (l.optJSONObject("layout") ?: JSONObject()).put("visibility", "none"))
                continue
            }
            val paint = l.optJSONObject("paint") ?: continue
            val id = l.optString("id")
            val isWater = id.contains("water", true)
            val keys = paint.keys().asSequence().toList()
            for (k in keys) {
                if (!k.contains("color")) continue
                paint.put(k, walk(paint.get(k), t, dark, isWater, k == "text-color"))
            }
        }
        style.put("name", if (dark) "Polaris Roccia" else "Polaris Sabbia")
        return style
    }

    private fun walk(v: Any, t: Tint, dark: Boolean, water: Boolean, text: Boolean): Any = when (v) {
        is String -> parseColor(v)?.let { recolor(it, t, dark, water, text) } ?: v
        is JSONArray -> JSONArray().also { a -> for (i in 0 until v.length()) a.put(walk(v.get(i), t, dark, water, text)) }
        is JSONObject -> {
            val o = JSONObject()
            v.keys().forEach { k -> o.put(k, walk(v.get(k), t, dark, water, text)) }
            o
        }
        else -> v
    }

    private data class Rgba(val r: Float, val g: Float, val b: Float, val a: Float)

    private fun parseColor(s0: String): Rgba? {
        val s = s0.trim().lowercase()
        if (s.startsWith("#")) {
            val h = s.substring(1)
            return when (h.length) {
                3 -> Rgba(h[0].digitToInt(16) * 17 / 255f, h[1].digitToInt(16) * 17 / 255f, h[2].digitToInt(16) * 17 / 255f, 1f)
                6 -> Rgba(h.substring(0, 2).toInt(16) / 255f, h.substring(2, 4).toInt(16) / 255f, h.substring(4, 6).toInt(16) / 255f, 1f)
                8 -> Rgba(h.substring(0, 2).toInt(16) / 255f, h.substring(2, 4).toInt(16) / 255f, h.substring(4, 6).toInt(16) / 255f, h.substring(6, 8).toInt(16) / 255f)
                else -> null
            }
        }
        val m = Regex("""^(rgba?|hsla?)\(([^)]*)\)$""").find(s) ?: return null
        val parts = m.groupValues[2].split(',').map { it.trim().removeSuffix("%") }
        val nums = parts.map { it.toFloatOrNull() ?: return null }
        if (nums.size < 3) return null
        val a = nums.getOrElse(3) { 1f }
        return if (m.groupValues[1].startsWith("rgb")) Rgba(nums[0] / 255f, nums[1] / 255f, nums[2] / 255f, a)
        else hslToRgb(nums[0], nums[1] / 100f, nums[2] / 100f, a)
    }

    private fun rgbToHsl(c: Rgba): FloatArray {
        val mx = max(c.r, max(c.g, c.b))
        val mn = min(c.r, min(c.g, c.b))
        val l = (mx + mn) / 2
        if (mx == mn) return floatArrayOf(0f, 0f, l)
        val d = mx - mn
        val s = if (l > 0.5f) d / (2 - mx - mn) else d / (mx + mn)
        val h = when (mx) {
            c.r -> ((c.g - c.b) / d + (if (c.g < c.b) 6 else 0))
            c.g -> ((c.b - c.r) / d + 2)
            else -> ((c.r - c.g) / d + 4)
        } * 60f
        return floatArrayOf(h, s, l)
    }

    private fun hslToRgb(h: Float, s: Float, l: Float, a: Float): Rgba {
        val c = (1 - abs(2 * l - 1)) * s
        val hp = ((h % 360) + 360) % 360 / 60f
        val x = c * (1 - abs(hp % 2 - 1))
        val (r1, g1, b1) = when {
            hp < 1 -> Triple(c, x, 0f)
            hp < 2 -> Triple(x, c, 0f)
            hp < 3 -> Triple(0f, c, x)
            hp < 4 -> Triple(0f, x, c)
            hp < 5 -> Triple(x, 0f, c)
            else -> Triple(c, 0f, x)
        }
        val m = l - c / 2
        return Rgba(r1 + m, g1 + m, b1 + m, a)
    }

    private fun recolor(c: Rgba, t: Tint, dark: Boolean, water: Boolean, text: Boolean): String {
        val (h, s, l) = rgbToHsl(c).let { Triple(it[0], it[1], it[2]) }
        var nh: Float
        var ns: Float
        var nl = l
        when {
            water || (h in 175f..260f && s > 0.12f) -> { nh = t.waterHue; ns = min(max(s, 0.10f), t.waterSat) }
            s < 0.12f -> {
                nh = t.neutralHue
                // Più saturazione nei toni medi, meno sui bianchi e neri estremi (effetto opaco)
                ns = t.neutralSat * (1f - abs(l - 0.5f) * 1.1f).coerceIn(0.25f, 1f)
            }
            h in 60f..175f -> { nh = t.greenHue; ns = s * t.greenSatMul }
            h in 260f..345f -> { nh = 20f; ns = s * 0.55f }
            else -> { nh = h; ns = s * t.accentSatMul }
        }
        if (!dark) nl = min(nl, t.lightCap) else nl = max(nl, t.darkFloor)
        // Etichette ben leggibili alla guida: scure sul chiaro, chiare sullo scuro
        if (text) nl = if (!dark) min(nl, 0.30f) else max(nl, 0.74f)
        val o = hslToRgb(nh, ns.coerceIn(0f, 1f), nl.coerceIn(0f, 1f), c.a)
        fun b(v: Float) = (v * 255).roundToInt().coerceIn(0, 255)
        return if (c.a >= 0.999f) String.format("#%02x%02x%02x", b(o.r), b(o.g), b(o.b))
        else "rgba(${b(o.r)},${b(o.g)},${b(o.b)},${"%.3f".format(java.util.Locale.US, c.a)})"
    }
}
