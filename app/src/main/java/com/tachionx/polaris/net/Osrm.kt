package com.tachionx.polaris.net

import com.tachionx.polaris.data.Prefs
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/**
 * Server di percorso di riserva (OSRM di FOSSGIS / OpenStreetMap Germania): usato in automatico
 * quando Valhalla non risponde. Istruzioni svolta per svolta generate in italiano/inglese.
 */
object Osrm {
    private const val BASE = "https://routing.openstreetmap.de"

    private fun profile(v: Vehicle) = when (v) {
        Vehicle.BIKE, Vehicle.MTB, Vehicle.SCOOTER -> "routed-bike/route/v1/bike"
        Vehicle.FOOT -> "routed-foot/route/v1/foot"
        else -> "routed-car/route/v1/driving"
    }

    suspend fun route(stops: List<LL>, p: Prefs, vehicle: Vehicle, alternates: Boolean): List<Route> {
        val coords = stops.joinToString(";") { String.format(Locale.US, "%.6f,%.6f", it.lon, it.lat) }
        val car = vehicle !in listOf(Vehicle.BIKE, Vehicle.MTB, Vehicle.SCOOTER, Vehicle.FOOT)
        val ex = if (car) listOfNotNull("toll".takeIf { p.avoidTolls }, "motorway".takeIf { p.avoidHighways }, "ferry".takeIf { p.avoidFerries }) else emptyList()
        fun url(withEx: Boolean) = "$BASE/${profile(vehicle)}/$coords?overview=false&steps=true&geometries=polyline6" +
            (if (alternates && stops.size == 2) "&alternatives=true" else "") + (if (withEx && ex.isNotEmpty()) "&exclude=" + ex.joinToString(",") else "")
        val text = try { Http.get(url(true), fast = true) } catch (e: IOException) { if (ex.isNotEmpty()) Http.get(url(false), fast = true) else throw e }
        val root = JSONObject(text)
        if (root.optString("code") != "Ok") throw IOException("OSRM: " + root.optString("message", root.optString("code")))
        val arr = root.getJSONArray("routes")
        return (0 until arr.length()).map { i ->
            parse(arr.getJSONObject(i), if (i == 0) tr("Consigliato", "Recommended") else tr("Alternativa ", "Alternative ") + i, stops.size - 1)
        }
    }

    private fun parse(r: JSONObject, label: String, legCount: Int): Route {
        val pts = ArrayList<LL>()
        val mans = ArrayList<Maneuver>()
        val legEnds = ArrayList<Int>()
        var hw = false
        val legs = r.getJSONArray("legs")
        for (l in 0 until legs.length()) {
            val steps = legs.getJSONObject(l).getJSONArray("steps")
            for (s in 0 until steps.length()) {
                val st = steps.getJSONObject(s)
                val g = Geo.decodePolyline6(st.getString("geometry"))
                val begin = if (pts.isEmpty()) 0 else pts.lastIndex
                // la geometria di ogni passo comincia dal punto della manovra: niente doppioni
                g.forEachIndexed { k, ll -> if (k > 0 || pts.isEmpty()) pts.add(ll) else if (Geo.dist(pts.last(), ll) > 0.5) pts.add(ll) }
                val m = st.getJSONObject("maneuver")
                val type = m.optString("type"); val mod = m.optString("modifier")
                val name = st.optString("name").ifBlank { st.optString("ref") }
                val dest = st.optString("destinations")
                if (Regex("(^|[;, ])A ?\\d{1,3}\\b").containsMatchIn(st.optString("ref")) || st.optJSONArray("intersections")?.let { xs ->
                        (0 until xs.length()).any { xs.getJSONObject(it).optJSONArray("classes")?.toString()?.contains("motorway") == true } } == true) hw = true
                val code = code(type, mod, s == 0, l, legCount, steps.length() - 1 == s)
                if (code < 0) {
                    // passo senza istruzione (es. uscita dalla rotonda): distanza e tempo restano nel conto della manovra precedente
                    mans.lastOrNull()?.let { m -> mans[mans.lastIndex] = m.copy(lengthM = m.lengthM + st.optDouble("distance", 0.0), timeS = m.timeS + st.optDouble("duration", 0.0)) }
                    continue
                }
                val exit = m.optInt("exit", 0)
                val text = text(code, name, dest, exit, l == legCount - 1)
                mans.add(Maneuver(code, text, text, "$text.", name, st.optDouble("distance"), st.optDouble("duration"), begin, begin, false, exit, l))
            }
            legEnds.add(pts.lastIndex)
        }
        // fine di ogni manovra = inizio della successiva
        val fixed = mans.mapIndexed { i, m -> m.copy(end = mans.getOrNull(i + 1)?.begin ?: pts.lastIndex) }
        val cum = DoubleArray(pts.size)
        for (i in 1 until pts.size) cum[i] = cum[i - 1] + Geo.dist(pts[i - 1], pts[i])
        return Route(pts, cum, fixed, r.optDouble("distance", cum.lastOrNull() ?: 0.0), r.optDouble("duration"), legEnds,
            false, hw, false, 0.0, label)
    }

    /** Tipo di manovra nella numerazione usata dall'app (quella di Valhalla) o -1 per saltarla. */
    private fun code(type: String, mod: String, first: Boolean, leg: Int, legs: Int, last: Boolean): Int {
        fun turn() = when (mod) {
            "right" -> 10; "left" -> 15; "slight right" -> 9; "slight left" -> 16
            "sharp right" -> 11; "sharp left" -> 14; "uturn" -> 13; else -> 8
        }
        return when (type) {
            "depart" -> if (first && leg == 0) 1 else -1
            "arrive" -> if (last) 4 else -1
            "turn", "end of road" -> turn()
            "continue", "new name" -> if (mod == "straight" || mod.isBlank()) 8 else turn()
            "merge" -> if (mod.contains("left")) 38 else 37
            "on ramp" -> if (mod.contains("left")) 19 else 18
            "off ramp" -> if (mod.contains("left")) 21 else 20
            "fork" -> if (mod.contains("left")) 24 else if (mod.contains("right")) 23 else 22
            "roundabout", "rotary", "roundabout turn" -> 26
            "exit roundabout", "exit rotary", "notification" -> -1
            else -> turn()
        }
    }

    private fun text(code: Int, name: String, dest: String, exit: Int, lastLeg: Boolean): String {
        val onto = if (name.isNotBlank()) tr(" su ", " onto ") + name else ""
        val towards = dest.ifBlank { name }.let { if (it.isNotBlank()) tr(" verso ", " towards ") + it else "" }
        return when (code) {
            1 -> tr("Parti", "Head out") + onto
            4 -> if (lastLeg) tr("Sei arrivato a destinazione", "You have arrived") else tr("Hai raggiunto la tappa", "You have reached the stop")
            8 -> tr("Continua", "Continue") + onto
            9 -> tr("Tieni la destra", "Keep right") + onto
            16 -> tr("Tieni la sinistra", "Keep left") + onto
            10 -> tr("Svolta a destra", "Turn right") + onto
            15 -> tr("Svolta a sinistra", "Turn left") + onto
            11 -> tr("Svolta decisamente a destra", "Turn sharp right") + onto
            14 -> tr("Svolta decisamente a sinistra", "Turn sharp left") + onto
            12, 13 -> tr("Fai inversione", "Make a U-turn") + onto
            18, 19 -> tr("Prendi la rampa", "Take the ramp") + towards
            20, 21 -> tr("Prendi l'uscita", "Take the exit") + towards
            22 -> tr("Prosegui dritto", "Keep straight") + towards
            23 -> tr("Tieni la destra", "Keep right") + towards
            24 -> tr("Tieni la sinistra", "Keep left") + towards
            26 -> tr("Alla rotonda prendi la ${exit.coerceAtLeast(1)}ª uscita", "At the roundabout take exit ${exit.coerceAtLeast(1)}") + onto
            37, 38 -> tr("Immettiti", "Merge") + onto
            else -> tr("Continua", "Continue") + onto
        }
    }
}
