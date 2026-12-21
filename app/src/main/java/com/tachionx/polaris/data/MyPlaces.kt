package com.tachionx.polaris.data

import android.content.Context
import com.tachionx.polaris.net.Place
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.Normalizer

/** Un luogo personale con etichetta: Casa, Lavoro, Casa Lucca, Scuola… */
data class MyPlace(val id: String, val label: String, val emoji: String, val ll: LL, val address: String) {
    fun toPlace() = Place(label, address, ll, "myplace")
}

/** I miei luoghi: salvati sul telefono, usabili come partenza, destinazione e tappa, anche a voce. */
object MyPlaces {
    private lateinit var file: File
    private val _all = MutableStateFlow<List<MyPlace>>(emptyList())
    val all: StateFlow<List<MyPlace>> = _all

    /** Etichette rapide (icona, nome IT, nome EN). */
    val presets = listOf(Triple("🏠", "Casa", "Home"), Triple("💼", "Lavoro", "Work"), Triple("🎓", "Scuola", "School"),
        Triple("🏛️", "Università", "University"), Triple("🏋️", "Palestra", "Gym"), Triple("👪", "Famiglia", "Family"))
    val emojis = listOf("⭐", "🏠", "💼", "🎓", "🏛️", "🏋️", "👪", "❤️", "🏖️", "⛰️", "🍽️", "🛒", "🏥", "⛪", "🅿️", "🚉")

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "myplaces.json")
        _all.value = runCatching {
            val a = JSONArray(file.readText())
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                MyPlace(o.getString("id"), o.getString("label"), o.optString("emoji", "⭐"), LL(o.getDouble("lat"), o.getDouble("lon")), o.optString("addr"))
            }
        }.getOrDefault(emptyList())
    }

    private fun save(l: List<MyPlace>) {
        _all.value = l
        runCatching {
            val a = JSONArray()
            l.forEach { a.put(JSONObject().put("id", it.id).put("label", it.label).put("emoji", it.emoji).put("lat", it.ll.lat).put("lon", it.ll.lon).put("addr", it.address)) }
            val tmp = File(file.parentFile, "myplaces.tmp"); tmp.writeText(a.toString()); tmp.renameTo(file)
        }
    }

    /** Salva (o aggiorna, se c'è già un luogo con la stessa etichetta). */
    fun put(label: String, emoji: String, ll: LL, address: String, id: String? = null): MyPlace {
        val l = label.trim().ifBlank { tr("Luogo", "Place") }
        val old = _all.value.firstOrNull { it.id == id } ?: _all.value.firstOrNull { norm(it.label) == norm(l) }
        val p = MyPlace(old?.id ?: "m${System.currentTimeMillis()}", l, emoji, ll, address)
        save(if (old != null) _all.value.map { if (it.id == old.id) p else it } else _all.value + p)
        return p
    }

    fun remove(id: String) = save(_all.value.filterNot { it.id == id })

    /** Luogo salvato in quel punto (entro 30 m). */
    fun at(ll: LL): MyPlace? = _all.value.firstOrNull { Geo.dist(it.ll, ll) < 30 }

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(), Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
        .replace(Regex("[^a-z0-9 ]"), " ").replace(Regex(" +"), " ").trim()

    /** Corrispondenze per la ricerca o la voce: etichetta uguale per prima, poi che inizia o contiene le parole. */
    fun match(query: String): List<MyPlace> {
        val q = norm(query)
        if (q.isEmpty()) return emptyList()
        // "a casa", "verso casa", "home": articoli e preposizioni iniziali non contano
        val q2 = q.replace(Regex("^(a|al|alla|in|verso|da|to|the|my|mia|mio)\\s+"), "")
        return _all.value.mapNotNull { p ->
            val l = norm(p.label)
            val score = when {
                l == q || l == q2 -> 0
                l.startsWith(q2) -> 1
                q2.split(' ').all { t -> l.split(' ').any { it.startsWith(t) } } -> 2
                else -> -1
            }
            if (score < 0) null else score to p
        }.sortedBy { it.first }.map { it.second }
    }

    /** Corrispondenza esatta dell'etichetta (per la voce: "casa" → Casa, non "Casa Lucca"). */
    fun exact(query: String): MyPlace? {
        val q = norm(query).replace(Regex("^(a|al|alla|in|verso|da|to|the|my|mia|mio)\\s+"), "")
        return _all.value.firstOrNull { norm(it.label) == q }
    }
}
