package com.tachionx.polaris.ui

import androidx.lifecycle.viewModelScope
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.Cadastre
import com.tachionx.polaris.net.Geocoder
import com.tachionx.polaris.track.Fix
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Misure sul terreno: mappa catastale sovrapposta, particella toccata, guida fino a un punto preciso
 * (vertice di una particella o di un disegno) con posizione mediata. Tutto separato dal resto dell'app.
 */
class Survey(private val vm: MainVm) {
    private val scope get() = vm.viewModelScope

    // ------------------------------ MAPPA CATASTALE ------------------------------

    /** Messaggio breve sulla mappa quando il catasto è acceso ma non si può mostrare (troppo lontano, fuori Italia, rete). */
    val cadHint = MutableStateFlow<String?>(null)
    val cadBusy = MutableStateFlow(false)
    /** Base scura (satellite, tema Roccia): le linee del catasto vengono schiarite. */
    @Volatile var lightLines = false
    private var cadJob: Job? = null
    private var shown: Cadastre.Image? = null
    private var shownLight = false

    private fun clearCadastre() {
        cadJob?.cancel(); cadBusy.value = false
        shown = null; cadHint.value = null
        vm.map?.setCadastre(null)
    }

    /** Da chiamare quando la mappa si ferma o cambia un'impostazione: aggiorna l'immagine se serve. */
    fun onCamera(force: Boolean = false) {
        if (!vm.settings.value.cadastre) { if (shown != null || cadHint.value != null || cadBusy.value) clearCadastre(); return }
        val m = vm.map ?: return
        cadJob?.cancel()
        cadJob = scope.launch {
            delay(if (force) 60 else 350)
            val (vw, vh) = m.viewSize()
            if (vw <= 0 || vh <= 0) return@launch
            val b = m.visibleBounds()
            val c = m.center()
            if (!Cadastre.inItaly(c)) {
                shown = null; m.setCadastre(null); cadBusy.value = false
                cadHint.value = tr("Mappa catastale: solo in Italia", "Cadastral map: Italy only"); return@launch
            }
            val vs = b.latitudeSouth; val vn = b.latitudeNorth; val vwst = b.longitudeWest; val ve = b.longitudeEast
            val dLat = vn - vs; val dLon = ve - vwst
            if (dLat <= 0 || dLon <= 0) return@launch
            // un po' di margine attorno all'inquadratura: i piccoli spostamenti non richiedono una nuova immagine
            val s = vs - dLat * 0.2; val n = vn + dLat * 0.2; val w = vwst - dLon * 0.2; val e = ve + dLon * 0.2
            val hM = Geo.distE(LL(s, c.lon), LL(n, c.lon)); val wM = Geo.distE(LL(c.lat, w), LL(c.lat, e))
            // dettaglio: circa 1,3 punti immagine per punto schermo (così i numeri restano leggibili), più fitto se
            // serve per restare sotto la scala a cui il servizio disegna le particelle
            val mPerDp = Geo.distE(LL(vs, c.lon), LL(vn, c.lon)) / vh * m.density
            val res = minOf(mPerDp / 1.3, Cadastre.PARCEL_M_PER_PX * 0.92)
            val wPx = (wM / res).toInt(); val hPx = (hM / res).toInt()
            if (max(wPx, hPx) > Cadastre.MAX_PX) {
                shown = null; m.setCadastre(null); cadBusy.value = false
                cadHint.value = tr("Avvicina la mappa per vedere il catasto", "Zoom in to see the cadastral map"); return@launch
            }
            val cur = shown
            if (cur != null && shownLight == lightLines && cur.covers(vs, vwst, vn, ve) && cur.mPerPx in res * 0.6..res * 1.7) { cadHint.value = null; return@launch }
            cadBusy.value = true
            var attempt = 0
            while (true) {
                try {
                    val light = lightLines
                    val img = Cadastre.image(s, w, n, e, wPx, hPx, light)
                    shown = img; shownLight = light
                    m.setCadastre(img.bitmap, img.south, img.west, img.north, img.east)
                    m.setCadastreOpacity(vm.settings.value.cadastreOpacity / 100f)
                    cadHint.value = null
                    break
                } catch (ex: CancellationException) { throw ex
                } catch (ex: Exception) {
                    android.util.Log.i("POLAPP", "cadastre error ${ex.toString().take(160)}")
                    attempt++
                    cadHint.value = tr("Catasto non raggiungibile", "Cadastral map unreachable") + if (attempt < 3) tr(", riprovo…", ", retrying…") else ""
                    if (attempt >= 3) break
                    delay(if (attempt == 1) 3000 else 8000)
                }
            }
            cadBusy.value = false
        }
    }

    // ------------------------------ PARTICELLA ------------------------------

    val parcel = MutableStateFlow<Cadastre.Parcel?>(null)
    val parcelBusy = MutableStateFlow(false)
    /** Nome del comune in cui si trova la particella (quando disponibile). */
    val parcelTown = MutableStateFlow<String?>(null)
    private var parcelJob: Job? = null

    /** Tocco sulla mappa con il catasto acceso: cerca la particella. Restituisce true se il tocco è stato usato. */
    fun tap(ll: LL): Boolean {
        if (!vm.settings.value.cadastre || stake.value != null) return false
        val m = vm.map ?: return false
        if (m.zoom() < 14.5 || !Cadastre.inItaly(ll)) return false
        loadParcel(ll)
        return true
    }

    fun loadParcel(ll: LL, then: ((Cadastre.Parcel) -> Unit)? = null) {
        parcelJob?.cancel()
        parcelBusy.value = true
        parcelJob = scope.launch {
            try {
                val p = Cadastre.parcelAt(ll)
                if (p == null) Core.toast(tr("Qui il catasto non indica nessuna particella", "No cadastral parcel here"))
                else {
                    parcel.value = p; parcelTown.value = null
                    vm.map?.setParcel(p.polys.flatMap { listOf(it.outer) + it.holes })
                    android.util.Log.i("POLAPP", "parcel ${p.ref} foglio ${p.foglio} n ${p.numero} area ${p.area.toInt()} m2 perim ${p.perimeter.toInt()} m vertici ${p.outline.size}")
                    then?.invoke(p)
                    parcelTown.value = runCatching { Geocoder.reverse(ll).municipality }.getOrNull()
                }
            } catch (ex: CancellationException) { throw ex
            } catch (ex: Exception) {
                android.util.Log.i("POLAPP", "parcel error ${ex.toString().take(160)}")
                Core.toast(tr("Catasto non raggiungibile: riprova tra poco", "Cadastral service unreachable: try again shortly"))
            } finally { parcelBusy.value = false }
        }
    }

    fun closeParcel() {
        parcelJob?.cancel(); parcelBusy.value = false
        parcel.value = null
        vm.map?.setParcel(emptyList())
    }

    // ------------------------------ RAGGIUNGI UN PUNTO (PICCHETTAMENTO) ------------------------------

    /** Giro di punti da raggiungere uno alla volta. */
    data class Stake(val pts: List<LL>, val i: Int, val title: String)
    /** Posizione usata per la guida: l'ultima del GPS oppure la media delle ultime, da fermi. */
    data class Est(val ll: LL, val acc: Float, val n: Int, val secs: Int, val external: Boolean, val gps: Boolean)

    val stake = MutableStateFlow<Stake?>(null)
    val precise = MutableStateFlow(false)
    val est = MutableStateFlow<Est?>(null)
    private var stakeJob: Job? = null
    private class Sample(val ll: LL, val acc: Float, val t: Long)
    private val samples = ArrayList<Sample>()
    private var refit = true
    private var lastFitD = 0.0

    fun startStake(pts: List<LL>, index: Int, title: String) {
        if (pts.isEmpty()) return
        stake.value = Stake(pts, index.coerceIn(0, pts.lastIndex), title)
        vm.followUser.value = false
        vm.sheet.value = Sheet.NONE
        samples.clear(); est.value = null; refit = true
        stakeJob?.cancel()
        stakeJob = scope.launch { Core.location.fix.collect { f -> if (f != null) onFix(f) } }
        val t = stake.value!!.let { it.pts[it.i] }
        val here = Core.location.fix.value?.ll
        vm.map?.setStake(here, t, pts)
        if (here == null) vm.map?.moveToFocus(t, 19.0)
        android.util.Log.i("POLAPP", "stake start ${pts.size} points, index $index")
    }

    fun stakeStep(d: Int) {
        val s = stake.value ?: return
        stake.value = s.copy(i = ((s.i + d) % s.pts.size + s.pts.size) % s.pts.size)
        refit = true
        est.value?.let { draw(it) }
    }

    fun stopStake() {
        stakeJob?.cancel(); stakeJob = null
        stake.value = null; est.value = null; samples.clear()
        vm.map?.setStake(null, null)
    }

    fun togglePrecise() { precise.value = !precise.value; samples.clear() }
    /** Ricomincia la media (dopo essersi spostati). */
    fun restartAverage() { samples.clear() }

    private fun onFix(f: Fix) {
        val e: Est
        if (precise.value && f.gps && f.accuracy <= 35f) {
            if (samples.isNotEmpty()) {
                val cur = est.value
                val lim = max(0.3, 2.5 * f.accuracy)
                // ci si è mossi: la media riparte da qui
                if (f.speed > 0.7f || (cur != null && cur.n > 1 && Geo.distE(f.ll, cur.ll) > lim)) samples.clear()
            }
            samples.add(Sample(f.ll, f.accuracy.coerceAtLeast(0.01f), f.time))
            while (samples.size > 1 && f.time - samples.first().t > 300_000) samples.removeAt(0)
            val o = samples.first().ll
            var sw = 0.0; var se = 0.0; var sn = 0.0; var sa = 0.0
            for (s in samples) {
                val wgt = 1.0 / (s.acc * s.acc)
                val (x, y) = Geo.toLocal(s.ll, o)
                sw += wgt; se += x * wgt; sn += y * wgt; sa += s.acc
            }
            val east = se / sw; val north = sn / sw
            val mLat = Geo.distE(o, LL(o.lat + 1e-5, o.lon)) / 1e-5; val mLon = Geo.distE(o, LL(o.lat, o.lon + 1e-5)) / 1e-5
            val mean = LL(o.lat + north / mLat, o.lon + east / mLon)
            val secs = ((f.time - samples.first().t) / 1000).toInt()
            val accMean = (sa / samples.size).toFloat()
            // gli errori del GPS cambiano lentamente: la media migliora con il tempo, non con il numero di letture
            val acc = max(accMean * 0.3f, accMean / sqrt(1f + secs / 12f))
            e = Est(mean, acc, samples.size, secs, f.external, true)
        } else e = Est(f.ll, f.accuracy, 1, 0, f.external, f.gps)
        est.value = e
        draw(e)
    }

    private fun draw(e: Est) {
        val s = stake.value ?: return
        val m = vm.map ?: return
        val target = s.pts[s.i]
        m.setStake(e.ll, target, s.pts)
        val d = Geo.distE(e.ll, target)
        if (refit || (d > 1.0 && d < lastFitD * 0.4) || d > lastFitD * 2.5 + 5) {
            refit = false; lastFitD = d
            m.fitClose(e.ll, target, vm.bottomPx.value)
        }
    }
}
