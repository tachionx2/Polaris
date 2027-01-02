package com.tachionx.polaris.map

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.tachionx.polaris.net.Place
import com.tachionx.polaris.net.Route
import com.tachionx.polaris.net.SpeedCamera
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.Layer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory as P
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point

data class MapPalette(
    val route: Int, val routeCasing: Int, val routeAlt: Int, val track: Int, val follow: Int,
    val planned: Int, val puck: Int, val puckHalo: Int, val stop: Int, val poi: Int, val camera: Int,
)

/** Gestisce stile, sovrapposizioni (percorso, tracce, autovelox, POI) e camera della mappa. */
/** Solo per le prove su emulatore: il suo driver grafico va in crash con la mappa ruotata o inclinata. */
@Volatile var testNoRotate = false

class MapController(val map: MapLibreMap, val density: Float, private val view: android.view.View) {
    var style: Style? = null
        private set
    private var currentStyleKey: String? = null
    private val data = HashMap<String, FeatureCollection>()
    var palette: MapPalette? = null

    // Ultimo stato noto, per ridisegnare dopo un cambio di stile
    private val lastPuck = arrayOfNulls<Any>(3)

    fun setStyleJson(key: String, json: String, palette: MapPalette, onReady: () -> Unit = {}) {
        if (key == currentStyleKey && style != null && this.palette == palette) return
        currentStyleKey = key
        this.palette = palette
        map.setStyle(Style.Builder().fromJson(json)) { st ->
            style = st
            install(st, palette)
            onReady()
        }
    }

    /** Pixel fisici: solo per disegnare le bitmap delle icone. */
    private fun dp(v: Float) = v * density
    // Nota: le proprietà di stile MapLibre (spessori, raggi) sono già in pixel logici: NON moltiplicare per la densità.

    /** Spessore che segue lo zoom: sottile da lontano, pieno da vicino (base = valore a zoom 16). */
    private fun zw(base: Float): Expression = Expression.interpolate(
        Expression.exponential(1.5f), Expression.zoom(),
        Expression.stop(4, (base * 0.22f)),
        Expression.stop(9, (base * 0.38f)),
        Expression.stop(13, (base * 0.65f)),
        Expression.stop(16, (base)),
        Expression.stop(19, (base * 1.5f)),
    )

    /** Raggio per ruolo (inizio/fine/selezionato/intermedio) scalato con lo zoom. */
    private fun roleRadius(mid: Float, startEnd: Float, sel: Float): Expression {
        fun m(k: Float) = Expression.match(
            Expression.get("role"), Expression.literal((mid * k)),
            Expression.stop("start", (startEnd * k)), Expression.stop("end", (startEnd * k)), Expression.stop("sel", (sel * k)),
        )
        return Expression.interpolate(
            Expression.linear(), Expression.zoom(),
            Expression.stop(5, m(0.30f)), Expression.stop(10, m(0.45f)), Expression.stop(14, m(0.8f)),
            Expression.stop(16, m(1f)), Expression.stop(19, m(1.25f)),
        )
    }

    private fun zIcon(): Expression = Expression.interpolate(
        Expression.linear(), Expression.zoom(),
        Expression.stop(5, 0.55f), Expression.stop(11, 0.75f), Expression.stop(15, 1.0f),
    )

    private fun install(st: Style, pal: MapPalette) {
        st.addImage("puck-arrow", arrowBitmap(pal.puck, pal.puckHalo))
        st.addImage("camera", cameraBitmap(pal.camera))
        st.addImage("parking", parkingBitmap())
        st.addImage("pin", pinBitmap(pal.route))
        poiColor = pal.poi
        poiLabelImages.forEach { (id, t) -> runCatching { st.addImage(id, labelBitmap(t, pal.poi)) } }
        st.addImage("poi-badge", AutoPois.badge(density, poiEmoji, pal.poi, 30f))
        AutoPois.kinds.forEach { k -> st.addImage(AutoPois.image(k.cls), AutoPois.badge(density, k.emoji, k.color, 22f)) }
        st.addImage(AutoPois.OTHER, AutoPois.badge(density, null, 0xFF78909C.toInt(), 13f))
        listOf("myplaces", "offline-preview", "alt", "route", "maneuver", "rec", "friendrec", "speed", "speed-pts", "follow", "planned", "planned-pts", "stops", "pois", "cameras", "parking", "friend", "puck", "marker", "anchor", "parcel", "stake", "stake-pts", "range")
            .forEach { id -> st.addSource(GeoJsonSource(id, data[id] ?: FeatureCollection.fromFeatures(emptyList<Feature>()))) }

        fun add(l: Layer) = st.addLayer(l)
        addAutoPois(st)
        // anteprima della mappa offline da scaricare
        add(org.maplibre.android.style.layers.FillLayer("offline-fill", "offline-preview").withProperties(
            P.fillColor(pal.route), P.fillOpacity(0.13f)))
        add(LineLayer("offline-line", "offline-preview").withProperties(
            P.lineColor(pal.route), P.lineWidth(2f), P.lineOpacity(0.8f), P.lineDasharray(arrayOf(2f, 1.5f))))
        // particella catastale scelta
        add(org.maplibre.android.style.layers.FillLayer("parcel-fill", "parcel").withProperties(
            P.fillColor(0xFFFFC233.toInt()), P.fillOpacity(0.22f)))
        add(LineLayer("parcel-casing", "parcel").withProperties(
            P.lineColor(0xFF1B1714.toInt()), P.lineWidth(5f), P.lineOpacity(0.55f), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(LineLayer("parcel-line", "parcel").withProperties(
            P.lineColor(0xFFFFC233.toInt()), P.lineWidth(2.6f), P.lineJoin(Property.LINE_JOIN_ROUND)))
        // autonomia dell'auto elettrica: verde pieno fin dove arrivi con la riserva, ambra tratteggiato a batteria vuota
        add(LineLayer("range-max", "range").withFilter(Expression.eq(Expression.get("k"), Expression.literal("max"))).withProperties(
            P.lineColor(0xFFFFA000.toInt()), P.lineWidth(2.2f), P.lineOpacity(0.9f), P.lineDasharray(arrayOf(2f, 2f))))
        add(LineLayer("range-safe", "range").withFilter(Expression.eq(Expression.get("k"), Expression.literal("safe"))).withProperties(
            P.lineColor(0xFF19B36B.toInt()), P.lineWidth(3f), P.lineOpacity(0.95f)))
        add(LineLayer("alt-l", "alt").withProperties(
            P.lineColor(pal.routeAlt), P.lineWidth(zw(4f)), P.lineOpacity(0.85f),
            P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(LineLayer("follow-l", "follow").withProperties(
            P.lineColor(pal.follow), P.lineWidth(zw(5f)), P.lineOpacity(0.85f),
            P.lineDasharray(arrayOf(1.5f, 1.2f)), P.lineCap(Property.LINE_CAP_ROUND)))
        // traccia registrata colorata per velocità (blu lento → verde → giallo → rosso veloce)
        add(LineLayer("speed-casing", "speed").withProperties(
            P.lineColor(pal.routeCasing), P.lineWidth(zw(8f)), P.lineOpacity(0.55f),
            P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(LineLayer("speed-l", "speed").withProperties(
            P.lineColor(Expression.interpolate(Expression.linear(), Expression.get("c"),
                Expression.stop(0, Expression.color(0xFF2F6FDB.toInt())),
                Expression.stop(0.33, Expression.color(0xFF2FB36B.toInt())),
                Expression.stop(0.66, Expression.color(0xFFF2C230.toInt())),
                Expression.stop(1, Expression.color(0xFFE0402F.toInt())))),
            P.lineWidth(zw(5.5f)), P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(CircleLayer("speed-p", "speed-pts").withProperties(
            P.circleRadius(roleRadius(7f, 7f, 7f)),
            P.circleColor(Expression.match(Expression.get("role"), Expression.color(0xFFB03AE0.toInt()),
                Expression.stop("start", Expression.color(0xFF2E9E57.toInt())),
                Expression.stop("end", Expression.color(0xFFD8473F.toInt())))),
            P.circleStrokeColor(0xFFFFFFFF.toInt()), P.circleStrokeWidth(zw(2.5f))))
        add(LineLayer("friendrec-l", "friendrec").withProperties(
            P.lineColor(0xFF7B4FD6.toInt()), P.lineWidth(zw(5f)), P.lineOpacity(0.9f),
            P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(LineLayer("route-casing", "route").withProperties(
            P.lineColor(pal.routeCasing), P.lineWidth(zw(10f)),
            P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(LineLayer("route-l", "route").withProperties(
            P.lineColor(pal.route), P.lineWidth(zw(6.5f)),
            P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(LineLayer("maneuver-casing", "maneuver").withProperties(
            P.lineColor(pal.routeCasing), P.lineWidth(zw(12f)), P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(LineLayer("maneuver-l", "maneuver").withProperties(
            P.lineColor(0xFFFFFFFF.toInt()), P.lineWidth(zw(6.5f)), P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(LineLayer("rec-l", "rec").withProperties(
            P.lineColor(pal.track), P.lineWidth(zw(5f)), P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(LineLayer("planned-l", "planned").withProperties(
            P.lineColor(pal.planned), P.lineWidth(zw(5f)), P.lineCap(Property.LINE_CAP_ROUND), P.lineJoin(Property.LINE_JOIN_ROUND)))
        add(CircleLayer("planned-p", "planned-pts").withProperties(
            P.circleRadius(roleRadius(5.5f, 8f, 10f)),
            P.circleColor(Expression.match(Expression.get("role"), Expression.color(0xFFFFFFFF.toInt()),
                Expression.stop("start", Expression.color(0xFF2E9E57.toInt())),
                Expression.stop("end", Expression.color(0xFFD8473F.toInt())),
                Expression.stop("sel", Expression.color(0xFFFFC233.toInt())))),
            P.circleStrokeColor(pal.planned), P.circleStrokeWidth(zw(2.5f))))
        // risultati di una ricerca: pallino di colore acceso che non rimpicciolisce troppo da lontano, sopra un dischetto
        // con il simbolo della categoria (sempre visibile), e la targhetta col nome quando c'è posto
        add(CircleLayer("pois-c", "pois").withProperties(
            P.circleRadius(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(5, 4.5f), Expression.stop(10, 5.5f), Expression.stop(14, 7f), Expression.stop(17, 8.5f))),
            P.circleColor(pal.poi), P.circleStrokeColor(0xFFFFFFFF.toInt()), P.circleStrokeWidth(2f)))
        add(SymbolLayer("pois-b", "pois").withProperties(
            P.iconImage("poi-badge"), P.iconAllowOverlap(true), P.iconIgnorePlacement(true),
            P.symbolSortKey(Expression.product(Expression.get("i"), Expression.literal(-1))),
            P.iconSize(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(6, 0.56f), Expression.stop(11, 0.72f), Expression.stop(15, 1.0f)))))
        add(SymbolLayer("pois-s", "pois").withFilter(Expression.has("icon")).withProperties(
            P.iconImage(Expression.get("icon")), P.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            P.iconOffset(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(9, Expression.literal(arrayOf(0f, -10f))), Expression.stop(15, Expression.literal(arrayOf(0f, -17f))))),
            P.iconAllowOverlap(false), P.iconPadding(1f), P.symbolSortKey(Expression.get("i"))).apply { minZoom = 9f })
        add(SymbolLayer("cameras-s", "cameras").withProperties(
            P.iconImage("camera"), P.iconAllowOverlap(true), P.iconIgnorePlacement(true),
            P.iconSize(Expression.interpolate(Expression.linear(), Expression.zoom(),
                Expression.stop(9, 0.45f), Expression.stop(14, 0.75f), Expression.stop(17, 1.0f)))).withProperties(P.iconOpacity(0.95f)))
        add(CircleLayer("stops-c", "stops").withProperties(
            P.circleRadius(roleRadius(7f, 9f, 9f)),
            P.circleColor(Expression.match(Expression.get("role"), Expression.color(pal.stop),
                Expression.stop("start", Expression.color(0xFF2E9E57.toInt())),
                Expression.stop("end", Expression.color(0xFFD8473F.toInt())))),
            P.circleStrokeColor(0xFFFFFFFF.toInt()), P.circleStrokeWidth(zw(3f))))
        add(SymbolLayer("marker-s", "marker").withProperties(
            P.iconImage("pin"), P.iconSize(zIcon()), P.iconAllowOverlap(true), P.iconIgnorePlacement(true), P.iconAnchor(Property.ICON_ANCHOR_BOTTOM)))
        add(CircleLayer("anchor-c", "anchor").withProperties(
            P.circleRadius(zw(6f)), P.circleColor(0xFFE5484D.toInt()), P.circleStrokeColor(0xFFFFFFFF.toInt()), P.circleStrokeWidth(zw(2f))))
        // i miei luoghi: stelline dorate
        add(CircleLayer("myplaces-c", "myplaces").withProperties(
            P.circleRadius(roleRadius(6.5f, 6.5f, 6.5f)), P.circleColor(0xFFE8B931.toInt()),
            P.circleStrokeColor(0xFFFFFFFF.toInt()), P.circleStrokeWidth(zw(2.5f))))
        add(SymbolLayer("parking-s", "parking").withProperties(
            P.iconImage("parking"), P.iconSize(zIcon()), P.iconAllowOverlap(true), P.iconIgnorePlacement(true), P.iconAnchor(Property.ICON_ANCHOR_BOTTOM)))
        add(CircleLayer("friend-halo", "friend").withProperties(
            P.circleRadius(zw(16f)), P.circleColor(0xFF7B4FD6.toInt()), P.circleOpacity(0.22f)))
        add(CircleLayer("friend-c", "friend").withProperties(
            P.circleRadius(zw(8f)), P.circleColor(0xFF7B4FD6.toInt()), P.circleStrokeColor(0xFFFFFFFF.toInt()), P.circleStrokeWidth(zw(3f))))
        // raggiungi un punto: vertici, linea fino al punto e bersaglio
        add(CircleLayer("stake-p", "stake-pts").withProperties(
            P.circleRadius(4.5f), P.circleColor(0xFFFFFFFF.toInt()), P.circleStrokeColor(0xFF1B1714.toInt()), P.circleStrokeWidth(1.6f)))
        add(LineLayer("stake-casing", "stake").withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString"))).withProperties(
            P.lineColor(0xFF1B1714.toInt()), P.lineWidth(5f), P.lineOpacity(0.5f), P.lineCap(Property.LINE_CAP_ROUND)))
        add(LineLayer("stake-l", "stake").withFilter(Expression.eq(Expression.geometryType(), Expression.literal("LineString"))).withProperties(
            P.lineColor(0xFFFF4FA3.toInt()), P.lineWidth(2.6f), P.lineDasharray(arrayOf(1.6f, 1.2f)), P.lineCap(Property.LINE_CAP_ROUND)))
        add(CircleLayer("stake-t", "stake").withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point"))).withProperties(
            P.circleRadius(9f), P.circleColor(0x33FF4FA3), P.circleStrokeColor(0xFFFF4FA3.toInt()), P.circleStrokeWidth(3f)))
        add(CircleLayer("stake-t2", "stake").withFilter(Expression.eq(Expression.geometryType(), Expression.literal("Point"))).withProperties(
            P.circleRadius(2.2f), P.circleColor(0xFFFF4FA3.toInt())))
        add(CircleLayer("puck-acc", "puck").withProperties(
            P.circleRadius(Expression.get("accPx")), P.circleColor(pal.puck), P.circleOpacity(0.13f),
            P.circleStrokeColor(pal.puck), P.circleStrokeWidth(1.2f), P.circleStrokeOpacity(0.45f)))
        add(SymbolLayer("puck-s", "puck").withProperties(
            P.iconImage("puck-arrow"), P.iconAllowOverlap(true), P.iconIgnorePlacement(true),
            P.iconRotate(Expression.get("bearing")), P.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            P.iconPitchAlignment(Property.ICON_PITCH_ALIGNMENT_MAP)))
        cadShown?.let { (b, q) -> putCadastre(st, b, q) }
    }

    // ------------------------------ CATASTO, PARTICELLA, PICCHETTAMENTO ------------------------------

    private var cadShown: Pair<Bitmap, org.maplibre.android.geometry.LatLngQuad>? = null
    private var cadOpacity = 0.85f

    private fun putCadastre(st: Style, bmp: Bitmap, quad: org.maplibre.android.geometry.LatLngQuad) {
        runCatching {
            val src = st.getSourceAs<org.maplibre.android.style.sources.ImageSource>("cadastre")
            if (src != null) { src.setCoordinates(quad); src.setImage(bmp) }
            else {
                st.addSource(org.maplibre.android.style.sources.ImageSource("cadastre", quad, bmp))
                // sotto a tutto ciò che disegna l'app (percorsi, tracce, luoghi), sopra alla mappa di base
                st.addLayerBelow(org.maplibre.android.style.layers.RasterLayer("cadastre-r", "cadastre").withProperties(
                    P.rasterOpacity(cadOpacity), P.rasterFadeDuration(0f)), "offline-fill")
            }
        }.onFailure { android.util.Log.i("POLAPP", "cadastre layer error $it") }
    }

    /** Immagine del catasto sul riquadro dato (null = toglie il livello). */
    fun setCadastre(bmp: Bitmap?, south: Double = 0.0, west: Double = 0.0, north: Double = 0.0, east: Double = 0.0) {
        val st = style
        if (bmp == null) {
            cadShown = null
            st?.let { runCatching { it.removeLayer("cadastre-r"); it.removeSource("cadastre") } }
            return
        }
        val quad = org.maplibre.android.geometry.LatLngQuad(LatLng(north, west), LatLng(north, east), LatLng(south, east), LatLng(south, west))
        cadShown = bmp to quad
        if (st != null) putCadastre(st, bmp, quad)
    }

    fun setCadastreOpacity(v: Float) {
        cadOpacity = v.coerceIn(0.05f, 1f)
        runCatching { style?.getLayer("cadastre-r")?.setProperties(P.rasterOpacity(cadOpacity)) }
    }

    /** Cerchi dell'autonomia attorno a [center]: raggio sicuro e raggio massimo (m); null = nessun cerchio. */
    fun setRange(center: LL?, safeM: Double = 0.0, maxM: Double = 0.0) {
        val fs = ArrayList<Feature>()
        if (center != null) for ((k, r) in listOf("safe" to safeM, "max" to maxM)) {
            if (r < 500) continue
            val ring = (0..72).map { i -> Geo.destination(center, i * 5.0, r).let { Point.fromLngLat(it.lon, it.lat) } }
            fs.add(Feature.fromGeometry(LineString.fromLngLats(ring)).also { it.addStringProperty("k", k) })
        }
        set("range", FeatureCollection.fromFeatures(fs))
    }

    fun setParcel(rings: List<List<LL>>) {
        if (rings.isEmpty()) { set("parcel", FeatureCollection.fromFeatures(emptyList<Feature>())); return }
        val poly = org.maplibre.geojson.Polygon.fromLngLats(rings.map { r -> (r + r.first()).map { Point.fromLngLat(it.lon, it.lat) } })
        set("parcel", FeatureCollection.fromFeature(Feature.fromGeometry(poly)))
    }

    /** Linea da dove sei al punto da raggiungere, più tutti i vertici del giro. */
    fun setStake(from: LL?, target: LL?, all: List<LL> = emptyList()) {
        val fs = ArrayList<Feature>()
        if (from != null && target != null) fs.add(Feature.fromGeometry(LineString.fromLngLats(listOf(Point.fromLngLat(from.lon, from.lat), Point.fromLngLat(target.lon, target.lat)))))
        if (target != null) fs.add(Feature.fromGeometry(Point.fromLngLat(target.lon, target.lat)))
        set("stake", FeatureCollection.fromFeatures(fs))
        set("stake-pts", points(all))
    }

    fun zoom(): Double = map.cameraPosition.zoom
    fun viewSize(): Pair<Int, Int> = view.width to view.height

    /** Inquadra due punti vicini (tu e il bersaglio) anche a ingrandimenti molto alti. */
    fun fitClose(a: LL, b: LL, bottomPx: Int) {
        val d = Geo.distE(a, b)
        if (d < 1.5) { moveTo(b, 21.0, durationMs = 500); return }
        fit(listOf(a, b), padPx = 110, bottomPx = bottomPx)
    }

    private fun set(id: String, fc: FeatureCollection) {
        data[id] = fc
        style?.getSourceAs<GeoJsonSource>(id)?.setGeoJson(fc)
    }

    private fun line(pts: List<LL>): FeatureCollection =
        if (pts.size < 2) FeatureCollection.fromFeatures(emptyList<Feature>())
        else FeatureCollection.fromFeature(Feature.fromGeometry(LineString.fromLngLats(pts.map { Point.fromLngLat(it.lon, it.lat) })))

    private fun points(pts: List<LL>): FeatureCollection =
        FeatureCollection.fromFeatures(pts.map { Feature.fromGeometry(Point.fromLngLat(it.lon, it.lat)) })

    fun setRoute(r: Route?, fromIndex: Int = 0) {
        val pts = r?.points ?: emptyList()
        set("route", line(if (fromIndex > 0 && fromIndex < pts.size - 1) pts.subList(fromIndex, pts.size) else pts))
    }

    fun setAlternatives(rs: List<Route>) {
        set("alt", FeatureCollection.fromFeatures(rs.map { r ->
            Feature.fromGeometry(LineString.fromLngLats(r.points.map { Point.fromLngLat(it.lon, it.lat) }))
        }))
    }

    /** Evidenzia il tratto della prossima svolta (40 m prima, 30 m dopo). */
    fun setManeuver(r: Route?, beginIndex: Int?) {
        if (r == null || beginIndex == null || beginIndex <= 0 || beginIndex >= r.points.size) { set("maneuver", line(emptyList())); return }
        val c = r.cum[beginIndex]
        val out = ArrayList<LL>()
        for (i in r.points.indices) {
            val d = r.cum[i]
            if (d >= c - 40 && d <= c + 30) out.add(r.points[i])
            if (d > c + 30) break
        }
        if (out.size < 2) out.clear()
        set("maneuver", line(out))
    }

    fun setRecorded(pts: List<LL>) = set("rec", line(pts))
    fun setFriendTrack(pts: List<LL>) = set("friendrec", line(pts))

    /** Anteprima (o contorno) di una mappa offline: uno o più poligoni. */
    fun setOfflinePreview(polys: List<List<LL>>) {
        set("offline-preview", FeatureCollection.fromFeatures(polys.filter { it.size >= 4 }.map { ring ->
            Feature.fromGeometry(org.maplibre.geojson.Polygon.fromLngLats(listOf(ring.map { Point.fromLngLat(it.lon, it.lat) })))
        }))
    }

    /**
     * Traccia colorata per velocità: tratti consecutivi con lo stesso colore uniti in un'unica linea
     * (poche feature anche per tracce lunghe). [buckets] 0..9 per punto; [breaks] = inizi dopo una pausa.
     */
    fun setSpeedTrack(pts: List<LL>, buckets: IntArray, breaks: Set<Int>, maxAt: LL?) {
        if (pts.size < 2 || buckets.size != pts.size) {
            set("speed", FeatureCollection.fromFeatures(emptyList<Feature>()))
            set("speed-pts", FeatureCollection.fromFeatures(emptyList<Feature>()))
            return
        }
        val feats = ArrayList<Feature>()
        var cur = ArrayList<Point>()
        var curB = buckets[1]
        cur.add(Point.fromLngLat(pts[0].lon, pts[0].lat))
        fun flush() {
            if (cur.size >= 2) feats.add(Feature.fromGeometry(LineString.fromLngLats(cur)).also { it.addNumberProperty("c", curB / 9.0) })
        }
        for (i in 1 until pts.size) {
            val p = Point.fromLngLat(pts[i].lon, pts[i].lat)
            if (i in breaks) { flush(); cur = arrayListOf(p); curB = buckets.getOrElse(i + 1) { buckets[i] }; continue }
            val b = (buckets[i - 1] + buckets[i]) / 2
            if (b != curB && cur.size >= 2) {
                flush()
                val last = cur.last()
                cur = arrayListOf(last)
                curB = b
            } else if (cur.size < 2) curB = b
            cur.add(p)
        }
        flush()
        set("speed", FeatureCollection.fromFeatures(feats))
        val marks = ArrayList<Feature>()
        fun mark(ll: LL, role: String) = marks.add(Feature.fromGeometry(Point.fromLngLat(ll.lon, ll.lat)).also { it.addStringProperty("role", role) })
        mark(pts.first(), "start"); mark(pts.last(), "end"); maxAt?.let { mark(it, "max") }
        set("speed-pts", FeatureCollection.fromFeatures(marks))
    }
    fun setFollow(pts: List<LL>) = set("follow", line(pts))
    fun setPlanned(pts: List<LL>, anchors: List<LL>, selected: Int? = null) {
        set("planned", line(pts))
        set("planned-pts", FeatureCollection.fromFeatures(anchors.mapIndexed { i, a ->
            Feature.fromGeometry(Point.fromLngLat(a.lon, a.lat)).also { f ->
                f.addStringProperty("role", when {
                    i == selected -> "sel"
                    i == 0 -> "start"
                    i == anchors.lastIndex -> "end"
                    else -> "mid"
                })
            }
        }))
    }

    /** Tappe: l'ultima è la destinazione (rossa); [startFirst] = la prima è una partenza scelta (verde). */
    fun setStops(pts: List<LL>, startFirst: Boolean = false) {
        set("stops", FeatureCollection.fromFeatures(pts.mapIndexed { i, a ->
            Feature.fromGeometry(Point.fromLngLat(a.lon, a.lat)).also { f ->
                f.addStringProperty("role", when {
                    i == 0 && startFirst -> "start"
                    i == pts.lastIndex -> "end"
                    else -> "mid"
                })
            }
        }))
    }

    /** Altezza (px) dei pannelli in basso: il mirino sta al centro dell'area di mappa visibile sopra di essi. */
    var focusBottomPx: Int = 0
    /** Schermo in orizzontale: larghezza (px) coperta a sinistra dai riquadri; la mappa utile è il resto. */
    var focusLeftPx: Int = 0
    private fun leftPad(): Int = focusLeftPx.coerceIn(0, (view.width * 0.6).toInt().coerceAtLeast(0))

    /** Punto geografico sotto il mirino (centro dell'area di mappa visibile). */
    fun screenCenter(): LL {
        val w = view.width
        val h = view.height
        if (w <= 0 || h <= 0) return center()
        val y = ((h - focusBottomPx).coerceAtLeast(h / 3)) / 2f
        val ll = map.projection.fromScreenLocation(android.graphics.PointF(leftPad() + (w - leftPad()) / 2f, y))
        return LL(ll.latitude, ll.longitude)
    }

    /** Indice del vertice entro [radiusDp] dal punto toccato, oppure null. */
    fun vertexNear(anchors: List<LL>, tap: android.graphics.PointF, radiusDp: Float = 26f): Int? {
        var best: Int? = null
        var bestD = dp(radiusDp)
        anchors.forEachIndexed { i, a ->
            val p = map.projection.toScreenLocation(LatLng(a.lat, a.lon))
            val d = Math.hypot((p.x - tap.x).toDouble(), (p.y - tap.y).toDouble()).toFloat()
            if (d <= bestD) { bestD = d; best = i }
        }
        return best
    }
    /** Etichette dei luoghi cercati: piccole targhette disegnate dall'app (funzionano su ogni tipo di mappa, anche satellite). */
    private val poiLabelImages = LinkedHashMap<String, String>()   // id immagine -> testo

    private fun labelBitmap(text: String, color: Int): Bitmap {
        val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = dp(11.5f); typeface = android.graphics.Typeface.create(android.graphics.Typeface.DEFAULT, android.graphics.Typeface.BOLD) }
        val padX = dp(6f); val padY = dp(3.5f)
        val w = (p.measureText(text) + padX * 2).toInt().coerceAtLeast(1)
        val fm = p.fontMetrics
        val h = (fm.descent - fm.ascent + padY * 2).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val r = android.graphics.RectF(dp(0.75f), dp(0.75f), w - dp(0.75f), h - dp(0.75f))
        p.style = Paint.Style.FILL; p.color = 0xF2FFFFFF.toInt()
        c.drawRoundRect(r, h / 2f, h / 2f, p)
        p.style = Paint.Style.STROKE; p.strokeWidth = dp(1.2f); p.color = color
        c.drawRoundRect(r, h / 2f, h / 2f, p)
        p.style = Paint.Style.FILL; p.color = 0xFF2A2420.toInt()
        c.drawText(text, padX, padY - fm.ascent, p)
        return bmp
    }

    private var poiColor = 0xFF8A5A2B.toInt()
    private var poiEmoji: String? = null

    // ------------------------------ LUOGHI MOSTRATI DA SOLI ------------------------------

    private var autoPoisOn = true
    private val autoLayers = listOf("auto-poi-main", "auto-poi", "auto-poi-other")
    private var autoKey = "class"

    private fun addAutoPois(st: Style) {
        runCatching {
            // "Satellite con nomi/sentieri" portano i dati nel formato OpenMapTiles (sorgente "roads", livello "poi", campo "class");
            // la mappa stradale usa il formato del suo stile (livello "pois", campo "kind" con le voci di OpenStreetMap)
            val omt = st.getSource("roads") != null
            val src = if (omt) "roads" else st.sources.firstOrNull { it is org.maplibre.android.style.sources.VectorSource }?.id ?: return
            autoKey = if (omt) "class" else "kind"
            // su foto satellitare o mappa scura: scritte chiare con bordo scuro; su mappa chiara il contrario
            val onDark = st.getSource("sat") != null || currentStyleKey?.contains("-true") == true
            fun values(k: AutoPois.Kind) = if (omt) listOf(k.cls) else k.osm
            val main = AutoPois.kinds.filter { it.main }.flatMap { values(it) }
            val rest = AutoPois.kinds.filter { !it.main }.flatMap { values(it) }
            val icon = Expression.match(Expression.get(autoKey), Expression.literal(AutoPois.OTHER),
                *AutoPois.kinds.flatMap { k -> values(k).map { Expression.stop(it, AutoPois.image(k.cls)) } }.distinctBy { it.toString() }.toTypedArray())
            fun layer(id: String, minZ: Float, filter: Expression) = SymbolLayer(id, src).apply {
                sourceLayer = if (omt) "poi" else "pois"; minZoom = minZ
                setFilter(filter)
                setProperties(
                    P.iconImage(icon), P.iconAllowOverlap(false), P.iconPadding(3f),
                    P.iconSize(Expression.interpolate(Expression.linear(), Expression.zoom(), Expression.stop(14, 0.82f), Expression.stop(17, 1.0f))),
                    P.symbolSortKey(Expression.coalesce(Expression.toNumber(Expression.get(if (omt) "rank" else "min_zoom")), Expression.literal(50))),
                    P.textField(Expression.coalesce(Expression.get("name"), Expression.literal(""))),
                    P.textFont(arrayOf("Montserrat Regular", "Open Sans Regular", "Noto Sans Regular", "HanWangHeiLight Regular", "NanumBarunGothic Regular")),
                    P.textSize(11f), P.textMaxWidth(7.5f), P.textAnchor(Property.TEXT_ANCHOR_TOP), P.textOffset(arrayOf(0f, 0.95f)),
                    P.textOptional(true), P.textPadding(2f),
                    P.textColor(if (onDark) 0xFFFFFFFF.toInt() else 0xFF3A322B.toInt()),
                    P.textHaloColor(if (onDark) 0xFF15110D.toInt() else 0xFFFFFFFF.toInt()), P.textHaloWidth(1.4f),
                    P.visibility(if (autoPoisOn) Property.VISIBLE else Property.NONE),
                )
            }
            val key = Expression.get(autoKey)
            fun among(l: List<String>) = Expression.`in`(key, Expression.literal(l.distinct().toTypedArray()))
            // tipi non previsti: solo da molto vicino, solo se hanno un nome, mai gli arredi (cestini, paletti, cancelli…)
            st.addLayer(layer("auto-poi-other", 17f, Expression.all(Expression.has("name"),
                Expression.not(among(main + rest + AutoPois.hidden)))))
            st.addLayer(layer("auto-poi", 15f, among(rest)))
            st.addLayer(layer("auto-poi-main", 13.5f, among(main)))
            android.util.Log.i("POLAPP", "auto pois on source $src (${if (omt) "omt" else "street"}, dark=$onDark)")
        }.onFailure { android.util.Log.i("POLAPP", "auto pois error $it") }
    }

    /** Accende o spegne i luoghi mostrati da soli (spenti in navigazione per non affollare). */
    fun setAutoPois(on: Boolean) {
        autoPoisOn = on
        val st = style ?: return
        autoLayers.forEach { id -> runCatching { st.getLayer(id)?.setProperties(P.visibility(if (on) Property.VISIBLE else Property.NONE)) } }
    }

    /** Solo per le prove: stato dei livelli dei luoghi automatici. */
    fun autoPoiDebug(): String = runCatching {
        val st = style ?: return "no style"
        val src = st.sources.firstOrNull { it is org.maplibre.android.style.sources.VectorSource } as? org.maplibre.android.style.sources.VectorSource
        val sl = if (autoKey == "class") "poi" else "pois"
        val all = src?.querySourceFeatures(arrayOf(sl), null)
        val n = all?.size
        val classes = all?.groupingBy { runCatching { it.getStringProperty(autoKey) }.getOrNull() ?: "?" }?.eachCount()?.entries?.sortedByDescending { it.value }?.take(60).toString() +
            " sample=" + all?.firstOrNull()?.properties()
        "zoom=${"%.2f".format(map.cameraPosition.zoom)} src=${src?.id} poiFeatures=$n $classes layers=" + autoLayers.map { id -> id + ":" + (st.getLayer(id)?.let { it.visibility.value + "@" + it.minZoom } ?: "missing") } +
            " top=" + st.layers.takeLast(3).map { it.id } + " idx=" + st.layers.indexOfFirst { it.id == "auto-poi" } + "/" + st.layers.size
    }.getOrElse { "err $it" }

    /** Il luogo "automatico" sotto il tocco, se c'è. */
    fun autoPoiAt(pt: android.graphics.PointF): Place? = runCatching {
        if (!autoPoisOn) return null
        val box = android.graphics.RectF(pt.x - dp(14f), pt.y - dp(14f), pt.x + dp(14f), pt.y + dp(14f))
        val f = map.queryRenderedFeatures(box, *autoLayers.toTypedArray()).firstOrNull() ?: return null
        val g = f.geometry() as? Point ?: return null
        val cls = runCatching { f.getStringProperty(autoKey) }.getOrNull() ?: ""
        val name = runCatching { f.getStringProperty("name") }.getOrNull() ?: ""
        val kind = AutoPois.label(cls)
        if (name.isBlank() && kind.isBlank()) return null
        Place(name.ifBlank { kind }, if (name.isBlank()) "" else kind, LL(g.latitude(), g.longitude()), "poi")
    }.getOrNull()

    /** Luoghi di una ricerca per categoria: pallino + nome breve (o prezzo). I più vicini hanno la precedenza se le etichette si sovrappongono. */
    fun setPois(ps: List<Place>, emoji: String? = null, label: (Place) -> String = { it.name }) {
        val st = style
        if (ps.isNotEmpty() && emoji != poiEmoji) {
            poiEmoji = emoji
            runCatching { st?.addImage("poi-badge", AutoPois.badge(density, emoji, poiColor, 30f)) }
        }
        poiLabelImages.keys.forEach { id -> runCatching { st?.removeImage(id) } }
        poiLabelImages.clear()
        val feats = ps.mapIndexed { i, pl ->
            Feature.fromGeometry(Point.fromLngLat(pl.ll.lon, pl.ll.lat)).apply {
                addNumberProperty("i", i)
                val t = label(pl).trim().let { if (it.length > 20) it.take(19).trimEnd() + "…" else it }
                if (t.isNotBlank() && i < 80) {
                    val id = "poi-lbl-" + t.hashCode()
                    if (poiLabelImages.put(id, t) == null) runCatching { st?.addImage(id, labelBitmap(t, poiColor)) }
                    addStringProperty("icon", id)
                }
            }
        }
        set("pois", FeatureCollection.fromFeatures(feats))
    }

    /** Raggio (m) della zona visibile, per "Cerca in questa zona". */
    fun viewRadiusM(): Double = runCatching {
        val b = map.projection.visibleRegion.latLngBounds
        Geo.dist(LL(b.center.latitude, b.center.longitude), LL(b.latitudeNorth, b.longitudeEast)) * 0.8
    }.getOrDefault(5000.0).coerceIn(1200.0, 30000.0)
    fun setCameras(cs: List<SpeedCamera>) = set("cameras", points(cs.map { it.ll }))
    fun setMarker(ll: LL?) = set("marker", points(listOfNotNull(ll)))
    fun setAnchor(ll: LL?) = set("anchor", points(listOfNotNull(ll)))
    fun setParking(ll: LL?) = set("parking", points(listOfNotNull(ll)))
    fun setMyPlaces(lls: List<LL>) = set("myplaces", points(lls))
    fun setFriend(ll: LL?) = set("friend", points(listOfNotNull(ll)))

    fun setPuck(ll: LL?, bearing: Float?, accuracyM: Float) {
        lastPuck[0] = ll; lastPuck[1] = bearing; lastPuck[2] = accuracyM
        if (ll == null) { set("puck", FeatureCollection.fromFeatures(emptyList<Feature>())); return }
        val f = Feature.fromGeometry(Point.fromLngLat(ll.lon, ll.lat))
        f.addNumberProperty("bearing", bearing ?: 0f)
        // raggio di accuratezza in pixel alla latitudine/zoom correnti
        val mpp = map.projection.getMetersPerPixelAtLatitude(ll.lat)
        f.addNumberProperty("accPx", (accuracyM / mpp).coerceIn(0.0, 300.0))
        set("puck", FeatureCollection.fromFeature(f))
    }

    // ------------------------------ CAMERA ------------------------------

    fun moveTo(ll: LL, zoom: Double? = null, bearing: Double? = null, tilt: Double? = null, durationMs: Int = 700, topPad: Double = 0.0, bottomPad: Double = 0.0) {
        val cur = map.cameraPosition
        val pos = CameraPosition.Builder()
            .target(LatLng(ll.lat, ll.lon))
            .zoom(zoom ?: cur.zoom)
            .bearing(if (testNoRotate) 0.0 else bearing ?: cur.bearing)
            .tilt(if (testNoRotate) 0.0 else tilt ?: cur.tilt)
            .padding(leftPad().toDouble(), topPad, 0.0, bottomPad)
            .build()
        if (durationMs <= 0) map.moveCamera(CameraUpdateFactory.newCameraPosition(pos))
        else map.easeCamera(CameraUpdateFactory.newCameraPosition(pos), durationMs)
    }

    /** Sposta la mappa in modo che [ll] finisca esattamente sotto il mirino. */
    /** Centra un punto nella parte alta libera dello schermo (sotto c'è un pannello), con orientamento dato. */
    fun moveToUpper(ll: LL, zoom: Double, bearing: Double, durationMs: Int = 600) {
        val h = view.height
        // in orizzontale il pannello sta a sinistra (già compensato): niente margine in basso
        moveTo(ll, zoom, bearing, 0.0, durationMs, bottomPad = if (h > 0 && focusLeftPx == 0) h * 0.45 else 0.0)
    }

    fun moveToFocus(ll: LL, zoom: Double? = null, durationMs: Int = 400) {
        val h = view.height
        val bottom = if (h > 0) focusBottomPx.coerceAtMost(h * 2 / 3) else 0
        moveTo(ll, zoom, bearing = 0.0, tilt = 0.0, durationMs = durationMs, bottomPad = bottom.toDouble())
    }

    fun fit(pts: List<LL>, padPx: Int = 120, bottomPx: Int = 0) {
        if (pts.isEmpty()) return
        if (pts.size == 1) { moveTo(pts[0], 15.0); return }
        val b = LatLngBounds.Builder()
        pts.forEach { b.include(LatLng(it.lat, it.lon)) }
        val bounds = runCatching { b.build() }.getOrNull() ?: return
        // margini sempre compatibili con lo schermo (in orizzontale i riquadri stanno a sinistra, non sotto)
        val w = view.width; val h = view.height
        val land = focusLeftPx > 0
        var side = padPx; var top = padPx + 80; var bottom = if (land) padPx else padPx + bottomPx
        if (h > 0 && top + bottom > h * 0.75) { val k = h * 0.75 / (top + bottom); top = (top * k).toInt(); bottom = (bottom * k).toInt() }
        if (w > 0 && leftPad() + 2 * side > w * 0.85) side = ((w * 0.85 - leftPad()) / 2).toInt().coerceAtLeast(0)
        map.easeCamera(CameraUpdateFactory.newLatLngBounds(bounds, side + leftPad(), top, side, bottom), 800)
    }

    fun center(): LL = map.cameraPosition.target?.let { LL(it.latitude, it.longitude) } ?: LL(0.0, 0.0)

    fun visibleBounds(): LatLngBounds = map.projection.visibleRegion.latLngBounds

    // ------------------------------ ICONE ------------------------------

    private fun arrowBitmap(color: Int, halo: Int): Bitmap {
        // freccia della posizione: punta = direzione di marcia. Colore pieno, bordo bianco spesso, filo scuro esterno
        // e alone chiaro: si legge su ogni mappa, anche su foto satellitari di vegetazione.
        val s = (dp(52f)).toInt()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = halo
        p.alpha = 95
        c.drawCircle(s / 2f, s / 2f, s * 0.44f, p)
        val path = Path().apply {
            moveTo(s * 0.5f, s * 0.13f)
            lineTo(s * 0.79f, s * 0.80f)
            lineTo(s * 0.5f, s * 0.65f)
            lineTo(s * 0.21f, s * 0.80f)
            close()
        }
        p.alpha = 255
        p.style = Paint.Style.STROKE
        p.strokeJoin = Paint.Join.ROUND
        p.color = 0x66000000
        p.strokeWidth = dp(7.5f)
        c.save(); c.translate(0f, dp(1.2f)); c.drawPath(path, p); c.restore()
        p.color = 0xCC10131A.toInt()
        p.strokeWidth = dp(6.2f)
        c.drawPath(path, p)
        p.color = 0xFFFFFFFF.toInt()
        p.strokeWidth = dp(4.6f)
        c.drawPath(path, p)
        p.color = color
        p.style = Paint.Style.FILL
        c.drawPath(path, p)
        return bmp
    }

    /** Segnaposto a goccia: la punta indica il punto esatto. */
    private fun pinBitmap(color: Int): Bitmap {
        val w = dp(30f).toInt()
        val h = dp(42f).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val r = w / 2f
        val path = Path().apply {
            moveTo(w / 2f, h.toFloat())
            cubicTo(w * 0.42f, h * 0.80f, 0f, h * 0.62f, 0f, r)
            arcTo(RectF(0f, 0f, w.toFloat(), w.toFloat()), 180f, 180f, false)
            cubicTo(w.toFloat(), h * 0.62f, w * 0.58f, h * 0.80f, w / 2f, h.toFloat())
            close()
        }
        p.color = color
        c.drawPath(path, p)
        p.style = Paint.Style.STROKE
        p.strokeWidth = dp(2f)
        p.color = 0xFFFFFFFF.toInt()
        c.drawPath(path, p)
        p.style = Paint.Style.FILL
        c.drawCircle(w / 2f, r, r * 0.38f, p)
        return bmp
    }

    /** Segnaposto blu con la "P" del parcheggio. */
    private fun parkingBitmap(): Bitmap {
        val w = dp(38f).toInt()
        val h = dp(48f).toInt()
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        val pin = Path().apply {
            moveTo(w / 2f, h.toFloat())
            lineTo(w * 0.30f, h * 0.70f)
            lineTo(w * 0.70f, h * 0.70f)
            close()
        }
        p.color = 0xFFFFFFFF.toInt()
        c.drawPath(pin, p)
        c.drawRoundRect(RectF(0f, 0f, w.toFloat(), h * 0.78f), dp(9f), dp(9f), p)
        p.color = 0xFF1E5AA8.toInt()
        c.drawRoundRect(RectF(dp(3f), dp(3f), w - dp(3f), h * 0.78f - dp(3f)), dp(7f), dp(7f), p)
        p.color = 0xFFFFFFFF.toInt()
        p.textAlign = Paint.Align.CENTER
        p.textSize = dp(25f)
        p.isFakeBoldText = true
        c.drawText("P", w / 2f, h * 0.39f + dp(9f), p)
        return bmp
    }

    private fun cameraBitmap(color: Int): Bitmap {
        val s = (dp(34f)).toInt()
        val bmp = Bitmap.createBitmap(s, s, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val p = Paint(Paint.ANTI_ALIAS_FLAG)
        p.color = 0xFFFFFFFF.toInt()
        c.drawCircle(s / 2f, s / 2f, s / 2f, p)
        p.color = color
        c.drawCircle(s / 2f, s / 2f, s / 2f - dp(3f), p)
        p.color = 0xFFFFFFFF.toInt()
        val body = RectF(s * 0.24f, s * 0.36f, s * 0.70f, s * 0.66f)
        c.drawRoundRect(body, dp(2f), dp(2f), p)
        val lens = Path().apply {
            moveTo(s * 0.70f, s * 0.45f); lineTo(s * 0.80f, s * 0.38f); lineTo(s * 0.80f, s * 0.64f); lineTo(s * 0.70f, s * 0.57f); close()
        }
        c.drawPath(lens, p)
        p.color = color
        c.drawCircle(s * 0.40f, s * 0.51f, s * 0.07f, p)
        return bmp
    }

    @Suppress("unused")
    fun distanceOnScreen(a: LL, b: LL): Double = Geo.dist(a, b)
}
