package com.tachionx.polaris.net

import com.tachionx.polaris.data.Prefs
import com.tachionx.polaris.data.RouteMode
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class Maneuver(
    val type: Int,
    val instruction: String,
    val alert: String,
    val pre: String,
    val streets: String,
    val lengthM: Double,
    val timeS: Double,
    val begin: Int,
    val end: Int,
    val toll: Boolean,
    val roundaboutExit: Int,
    val leg: Int,
)

data class Route(
    val points: List<LL>,
    val cum: DoubleArray,
    val maneuvers: List<Maneuver>,
    val lengthM: Double,
    val timeS: Double,
    /** Indice nel vettore punti dove termina ciascuna tappa. */
    val legEnds: List<Int>,
    val hasToll: Boolean,
    val hasHighway: Boolean,
    val hasFerry: Boolean,
    val tollMeters: Double,
    val label: String = "",
) {
    val tollKm get() = tollMeters / 1000.0
}

/**
 * Calcolo percorsi con Valhalla (server pubblico FOSSGIS, gratuito, dati OSM).
 * Profili: auto, moto, bici, MTB, piedi, fuoristrada; evita autostrade/pedaggi/traghetti/sterrato.
 */
object Router {
    /** Solo per le prove: salta Valhalla e usa subito il server di riserva. */
    @Volatile var testSkipPrimary = false

    private val SERVERS = listOf(
        "https://valhalla1.openstreetmap.de/route",
        "https://valhalla2.openstreetmap.de/route",
    )

    fun costingFor(v: Vehicle): String = when (v) {
        Vehicle.CAR, Vehicle.ECAR -> "auto"
        Vehicle.MOTO, Vehicle.OFFROAD -> "motorcycle"
        Vehicle.SCOOTER, Vehicle.BIKE, Vehicle.MTB -> "bicycle"
        Vehicle.FOOT -> "pedestrian"
        Vehicle.BOAT -> "pedestrian"
    }

    private fun options(p: Prefs, v: Vehicle): JSONObject {
        val o = JSONObject()
        val scenic = p.routeMode == RouteMode.SCENIC
        when (v) {
            Vehicle.CAR, Vehicle.ECAR -> {
                o.put("use_highways", if (p.avoidHighways) 0.0 else if (scenic) 0.1 else 1.0)
                o.put("use_tolls", if (p.avoidTolls) 0.0 else if (scenic) 0.2 else 0.6)
                o.put("use_ferry", if (p.avoidFerries) 0.0 else 0.5)
                o.put("exclude_unpaved", p.avoidUnpaved)
                if (p.routeMode == RouteMode.SHORT) o.put("shortest", true)
            }
            Vehicle.MOTO, Vehicle.OFFROAD -> {
                o.put("use_highways", if (p.avoidHighways) 0.0 else if (scenic) 0.0 else 1.0)
                o.put("use_tolls", if (p.avoidTolls) 0.0 else if (scenic) 0.1 else 0.6)
                o.put("use_ferry", if (p.avoidFerries) 0.0 else 0.5)
                o.put("use_trails", if (v == Vehicle.OFFROAD) 1.0 else if (p.avoidUnpaved) 0.0 else 0.3)
                if (p.routeMode == RouteMode.SHORT) o.put("shortest", true)
            }
            Vehicle.BIKE, Vehicle.SCOOTER -> {
                o.put("bicycle_type", if (v == Vehicle.SCOOTER) "Road" else "Hybrid")
                o.put("cycling_speed", if (v == Vehicle.SCOOTER) 20 else 18)
                o.put("avoid_bad_surfaces", if (p.avoidUnpaved) 0.9 else 0.3)
                o.put("use_ferry", if (p.avoidFerries) 0.0 else 0.5)
            }
            Vehicle.MTB -> {
                o.put("bicycle_type", "Mountain")
                o.put("avoid_bad_surfaces", 0.0)
                o.put("use_roads", 0.2)
                o.put("use_hills", 0.6)
            }
            Vehicle.FOOT, Vehicle.BOAT -> {
                o.put("use_ferry", if (p.avoidFerries) 0.0 else 0.5)
                o.put("max_hiking_difficulty", 6)
            }
        }
        return o
    }

    suspend fun route(stops: List<LL>, p: Prefs, vehicle: Vehicle = p.vehicle, alternates: Boolean = true): List<Route> {
        require(stops.size >= 2)
        if (vehicle == Vehicle.BOAT) return listOf(directCourse(stops))
        // senza rete e con una mappa offline che copre il percorso: calcolo subito sul telefono
        if (!Http.online()) kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { com.tachionx.polaris.offline.OfflineRouter.route(stops, p, vehicle) }.getOrNull()
        }?.let { return listOf(it) }
        val costing = costingFor(vehicle)
        val req = JSONObject()
        val locs = JSONArray()
        stops.forEach { s ->
            locs.put(JSONObject().put("lat", s.lat).put("lon", s.lon).put("type", "break"))
        }
        req.put("locations", locs)
        req.put("costing", costing)
        req.put("costing_options", JSONObject().put(costing, options(p, vehicle)))
        req.put("directions_options", JSONObject().put("units", "kilometers").put("language", com.tachionx.polaris.data.Lang.valhalla))
        if (alternates && stops.size == 2) req.put("alternates", 2)
        var last: Exception? = null
        for (s in if (testSkipPrimary) emptyList() else SERVERS) {
            try {
                val text = Http.postJson(s, req.toString(), fast = true)
                val root = JSONObject(text)
                val routes = ArrayList<Route>()
                routes.add(parseTrip(root.getJSONObject("trip"), com.tachionx.polaris.data.tr("Consigliato", "Recommended")))
                root.optJSONArray("alternates")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        runCatching { routes.add(parseTrip(arr.getJSONObject(i).getJSONObject("trip"), com.tachionx.polaris.data.tr("Alternativa ", "Alternative ") + (i + 1))) }
                    }
                }
                return routes
            } catch (e: Exception) {
                last = e
            }
        }
        // server di riserva (OSRM, FOSSGIS) se Valhalla non risponde
        if (Http.online()) try {
            return Osrm.route(stops, p, vehicle, alternates).also { android.util.Log.i("POLAPP", "route via OSRM n=${it.size}") }
        } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { if (last == null) last = e }
        // senza rete (o server non raggiungibili): calcolo sul telefono con le mappe offline scaricate
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            runCatching { com.tachionx.polaris.offline.OfflineRouter.route(stops, p, vehicle) }.getOrNull()
        }?.let { return listOf(it) }
        if (com.tachionx.polaris.offline.OfflineRouter.available(stops))
            throw IOException(com.tachionx.polaris.data.tr("Senza rete: nessun collegamento stradale trovato nella mappa offline", "Offline: no road connection found in the offline map"))
        if (!Http.online()) throw IOException(com.tachionx.polaris.data.tr(
            "senza rete. Per calcolare percorsi senza internet scarica prima la mappa offline della zona (Tracce → Mappe offline).",
            "no network. To route without internet, first download an offline map of the area (Tracks → Offline maps)."))
        throw IOException("Percorso non disponibile: ${last?.message ?: "errore"}")
    }

    private fun parseTrip(trip: JSONObject, label: String): Route {
        val legs = trip.getJSONArray("legs")
        val pts = ArrayList<LL>()
        val mans = ArrayList<Maneuver>()
        val legEnds = ArrayList<Int>()
        var tollM = 0.0
        for (l in 0 until legs.length()) {
            val leg = legs.getJSONObject(l)
            val shape = Geo.decodePolyline6(leg.getString("shape"))
            val offset = pts.size
            pts.addAll(shape)
            legEnds.add(pts.size - 1)
            val ms = leg.getJSONArray("maneuvers")
            for (i in 0 until ms.length()) {
                val m = ms.getJSONObject(i)
                val streets = m.optJSONArray("street_names")?.let { a -> (0 until a.length()).joinToString(" / ") { a.getString(it) } } ?: ""
                val lenM = m.optDouble("length", 0.0) * 1000.0
                val toll = m.optBoolean("toll", false)
                if (toll) tollM += lenM
                mans.add(
                    Maneuver(
                        type = m.optInt("type", 0),
                        instruction = m.optString("instruction"),
                        alert = m.optString("verbal_transition_alert_instruction", m.optString("instruction")),
                        pre = m.optString("verbal_pre_transition_instruction", m.optString("instruction")),
                        streets = streets,
                        lengthM = lenM,
                        timeS = m.optDouble("time", 0.0),
                        begin = offset + m.optInt("begin_shape_index", 0),
                        end = offset + m.optInt("end_shape_index", 0),
                        toll = toll,
                        roundaboutExit = m.optInt("roundabout_exit_count", 0),
                        leg = l,
                    )
                )
            }
        }
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + Geo.dist(pts[i - 1], pts[i])
        val sum = trip.getJSONObject("summary")
        return Route(
            points = pts, cum = cum, maneuvers = mans,
            lengthM = sum.optDouble("length", -1.0).let { if (it < 0) (cum.lastOrNull() ?: 0.0) else it * 1000.0 },
            timeS = sum.optDouble("time", 0.0),
            legEnds = legEnds,
            hasToll = sum.optBoolean("has_toll", tollM > 0),
            hasHighway = sum.optBoolean("has_highway", false),
            hasFerry = sum.optBoolean("has_ferry", false),
            tollMeters = tollM,
            label = label,
        )
    }

    /** Aggancia una sequenza di punti ai sentieri/strade (per il pianificatore off-road). */
    suspend fun snapSegment(a: LL, b: LL, vehicle: Vehicle, p: Prefs): List<LL> {
        val v = when (vehicle) {
            Vehicle.CAR, Vehicle.ECAR -> Vehicle.CAR
            Vehicle.MOTO, Vehicle.OFFROAD -> Vehicle.OFFROAD
            Vehicle.BIKE, Vehicle.MTB, Vehicle.SCOOTER -> Vehicle.MTB
            else -> Vehicle.FOOT
        }
        return route(listOf(a, b), p.copy(avoidUnpaved = false), v, alternates = false).first().points
    }

    /** Barca: rotta diretta (lossodromica approssimata) tra le tappe, a 15 nodi. */
    fun directCourse(stops: List<LL>, knots: Double = 15.0): Route {
        val pts = ArrayList<LL>()
        val mans = ArrayList<Maneuver>()
        val legEnds = ArrayList<Int>()
        val speed = knots * 1852 / 3600
        for (i in 1 until stops.size) {
            val a = stops[i - 1]
            val b = stops[i]
            val d = Geo.dist(a, b)
            val n = (d / 200).toInt().coerceIn(1, 2000)
            val begin = pts.size
            for (k in 0..n) pts.add(Geo.interpolate(a, b, k.toDouble() / n))
            val brg = Geo.bearing(a, b)
            val txt = com.tachionx.polaris.data.tr("Rotta ${brg.toInt()}° (${Geo.cardinal(brg)}) per ${Geo.formatDist(d)}", "Course ${brg.toInt()}° (${Geo.cardinal(brg)}) for ${Geo.formatDist(d)}")
            mans.add(Maneuver(if (i == 1) 1 else 8, txt, txt, txt, "", d, d / speed, begin, pts.size - 1, false, 0, i - 1))
            legEnds.add(pts.size - 1)
        }
        val arrive = com.tachionx.polaris.data.tr("Arrivo", "Arrival")
        mans.add(Maneuver(4, arrive, arrive, arrive, "", 0.0, 0.0, pts.size - 1, pts.size - 1, false, 0, stops.size - 2))
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + Geo.dist(pts[i - 1], pts[i])
        return Route(pts, cum, mans, cum.last(), cum.last() / speed, legEnds, false, false, false, 0.0, com.tachionx.polaris.data.tr("Rotta diretta", "Direct course"))
    }
}
