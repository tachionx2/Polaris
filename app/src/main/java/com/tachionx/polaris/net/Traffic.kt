package com.tachionx.polaris.net

import com.tachionx.polaris.data.Prefs
import com.tachionx.polaris.util.LL
import org.json.JSONObject
import java.util.Locale

data class TrafficInfo(val travelS: Double, val delayS: Double, val lengthM: Double)

/**
 * Traffico in tempo reale (facoltativo): TomTom Routing API con chiave personale gratuita
 * (piano free: 2.500 richieste/giorno). Senza chiave l'app funziona con i tempi Valhalla.
 */
object Traffic {
    suspend fun check(stops: List<LL>, p: Prefs): TrafficInfo? {
        if (p.tomtomKey.isBlank() || stops.size < 2) return null
        val locs = stops.joinToString(":") { String.format(Locale.US, "%.6f,%.6f", it.lat, it.lon) }
        val avoid = buildList {
            if (p.avoidTolls) add("tollRoads")
            if (p.avoidHighways) add("motorways")
            if (p.avoidFerries) add("ferries")
            if (p.avoidUnpaved) add("unpavedRoads")
        }.joinToString("") { "&avoid=$it" }
        val url = "https://api.tomtom.com/routing/1/calculateRoute/$locs/json?key=${Http.enc(p.tomtomKey)}" +
            "&traffic=true&routeType=fastest&travelMode=car$avoid&computeTravelTimeFor=all"
        val s = JSONObject(Http.get(url)).getJSONArray("routes").getJSONObject(0).getJSONObject("summary")
        return TrafficInfo(
            travelS = s.optDouble("travelTimeInSeconds"),
            delayS = s.optDouble("trafficDelayInSeconds", 0.0),
            lengthM = s.optDouble("lengthInMeters"),
        )
    }
}
