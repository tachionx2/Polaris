package com.tachionx.polaris.ui

import android.net.Uri
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.nav.Stop
import com.tachionx.polaris.util.LL
import java.util.Locale

/**
 * Condivisione di un tragitto (partenza facoltativa + tappe in ordine).
 * - Collegamento Polaris: una pagina web (funziona in ogni app di messaggi) che apre il tragitto in Polaris o in Google Maps.
 * - Collegamenti Google Maps diretti (al massimo 9 tappe intermedie ciascuno: i tragitti più lunghi vengono spezzati).
 * - File GPX: linea esatta del percorso calcolato + tappe; contiene anche il collegamento, così Polaris può riaprirlo
 *   come tragitto da navigare e non solo come traccia.
 */
object RouteShare {
    const val PAGE = "https://tachionx2.github.io/Polaris-Live/r/"
    private const val GMAPS_MAX_WAYPOINTS = 9

    class Shared(val origin: Stop?, val stops: List<Stop>, val vehicle: String?)

    private fun c(v: Double) = String.format(Locale.US, "%.5f", v)
    private fun stop(s: Stop) = Uri.encode("${c(s.ll.lat)},${c(s.ll.lon)},${s.name.replace('\n', ' ').take(60)}")

    /** Parametri comuni al collegamento web e a polaris://route */
    fun query(origin: Stop?, stops: List<Stop>, vehicle: Vehicle?): String = buildString {
        append("v=1")
        vehicle?.let { append("&m=").append(it.name) }
        origin?.let { append("&o=").append(stop(it)) }
        stops.forEach { append("&s=").append(stop(it)) }
    }

    fun link(origin: Stop?, stops: List<Stop>, vehicle: Vehicle?) = PAGE + "?" + query(origin, stops, vehicle)

    private fun parseStop(t: String?, fallback: String): Stop? {
        val p = (t ?: return null).split(",", limit = 3)
        val la = p.getOrNull(0)?.trim()?.toDoubleOrNull() ?: return null
        val lo = p.getOrNull(1)?.trim()?.toDoubleOrNull() ?: return null
        if (la !in -90.0..90.0 || lo !in -180.0..180.0) return null
        return Stop(LL(la, lo), p.getOrNull(2)?.trim()?.take(80)?.ifBlank { null } ?: fallback)
    }

    /** Legge un collegamento di tragitto (pagina web o polaris://route). Null se non lo è o non contiene tappe valide. */
    fun parse(u: Uri): Shared? = runCatching {
        val isWeb = u.scheme == "https" && u.host == "tachionx2.github.io" && u.path.orEmpty().lowercase().trimEnd('/').endsWith("/polaris-live/r")
        val isApp = u.scheme == "polaris" && u.host == "route"
        if (!isWeb && !isApp) return null
        val stops = u.getQueryParameters("s").take(25).mapIndexedNotNull { i, t -> parseStop(t, tr("Tappa ", "Stop ") + (i + 1)) }
        if (stops.isEmpty()) return null
        Shared(parseStop(u.getQueryParameter("o"), tr("Partenza", "Start")), stops, u.getQueryParameter("m"))
    }.getOrNull()

    /** Cerca un collegamento di tragitto dentro un testo (messaggio condiviso, file GPX). */
    fun find(text: String): Shared? =
        Regex("""(https://tachionx2\.github\.io/Polaris-Live/r/\?[^\s"<>]+|polaris://route\?[^\s"<>]+)""", RegexOption.IGNORE_CASE).find(text)
            ?.let { parse(Uri.parse(it.value.replace("&amp;", "&"))) }

    private fun gmode(v: Vehicle?) = when (v) {
        Vehicle.FOOT -> "walking"
        Vehicle.BIKE, Vehicle.MTB, Vehicle.SCOOTER -> "bicycling"
        else -> "driving"
    }

    /** Uno o più collegamenti Google Maps con le stesse tappe, nello stesso ordine. */
    fun googleLinks(origin: Stop?, stops: List<Stop>, vehicle: Vehicle?): List<String> {
        val out = ArrayList<String>()
        var from: Stop? = origin
        var rest = stops
        while (rest.isNotEmpty()) {
            val part = rest.take(GMAPS_MAX_WAYPOINTS + 1)
            rest = rest.drop(part.size)
            out.add(buildString {
                append("https://www.google.com/maps/dir/?api=1")
                from?.let { append("&origin=${c(it.ll.lat)},${c(it.ll.lon)}") }
                append("&destination=${c(part.last().ll.lat)},${c(part.last().ll.lon)}")
                if (part.size > 1) append("&waypoints=" + part.dropLast(1).joinToString("%7C") { "${c(it.ll.lat)},${c(it.ll.lon)}" })
                append("&travelmode=" + gmode(vehicle))
            })
            from = part.last()
        }
        return out
    }

    /** Messaggio da inviare: tappe a parole, collegamento Polaris, collegamento/i Google Maps. */
    fun message(origin: Stop?, stops: List<Stop>, vehicle: Vehicle?, who: String?): String = buildString {
        append("🧭 " + (who?.let { tr("$it ti manda un tragitto", "$it sent you a route") } ?: tr("Tragitto", "Route")) + " (${stops.size} " +
            (if (stops.size == 1) tr("destinazione", "destination") else tr("tappe", "stops")) + ")\n")
        origin?.let { append(tr("Da: ", "From: ") + it.name + "\n") }
        stops.forEachIndexed { i, s -> append(if (i == stops.lastIndex) "🏁 " else "${i + 1}. ").append(s.name).append("\n") }
        append("\n" + tr("Apri in Polaris: ", "Open in Polaris: ") + link(origin, stops, vehicle) + "\n")
        val g = googleLinks(origin, stops, vehicle)
        g.forEachIndexed { i, l -> append("\nGoogle Maps" + (if (g.size > 1) " (${i + 1}/${g.size})" else "") + ": " + l + "\n") }
    }.trim()

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** File GPX del tragitto: tappe (wpt + rte) e linea esatta del percorso calcolato (trk). */
    fun gpx(name: String, origin: Stop?, stops: List<Stop>, vehicle: Vehicle?, line: List<LL>): String = buildString {
        val all = listOfNotNull(origin) + stops
        append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n")
        append("<gpx version=\"1.1\" creator=\"Polaris\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n")
        append("  <metadata><name>${esc(name)}</name><desc>${esc(tr("Tragitto Polaris: ", "Polaris route: ") + link(origin, stops, vehicle))}</desc>")
        append("<link href=\"${esc(link(origin, stops, vehicle))}\"><text>Polaris</text></link></metadata>\n")
        all.forEach { s -> append("  <wpt lat=\"${c(s.ll.lat)}\" lon=\"${c(s.ll.lon)}\"><name>${esc(s.name)}</name></wpt>\n") }
        append("  <rte><name>${esc(name)}</name>\n")
        all.forEach { s -> append("    <rtept lat=\"${c(s.ll.lat)}\" lon=\"${c(s.ll.lon)}\"><name>${esc(s.name)}</name></rtept>\n") }
        append("  </rte>\n")
        if (line.size > 1) {
            append("  <trk><name>${esc(name)}</name><trkseg>\n")
            line.forEach { p -> append("    <trkpt lat=\"${c(p.lat)}\" lon=\"${c(p.lon)}\"/>\n") }
            append("  </trkseg></trk>\n")
        }
        append("</gpx>\n")
    }
}
