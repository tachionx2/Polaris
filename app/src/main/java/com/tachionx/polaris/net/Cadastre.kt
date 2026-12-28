package com.tachionx.polaris.net

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.tachionx.polaris.util.Geo
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import java.io.IOException
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.atan
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.tan

/**
 * Cartografia catastale italiana: servizi pubblici dell'Agenzia delle Entrate (licenza CC-BY 4.0, fonte da citare).
 * - WMS: immagine delle mappe (particelle, fabbricati, strade, acque, numeri). Non conosce la proiezione della mappa
 *   dell'app (Web Mercator): si chiede in gradi (EPSG:6706, ordine lat,lon) e le righe vengono ridistribuite qui,
 *   così l'immagine combacia con la mappa su tutta l'inquadratura.
 * - WFS: contorno vettoriale della particella sotto un punto (riquadro minuscolo attorno al tocco).
 * Trento e Bolzano non sono coperte (catasto provinciale).
 */
object Cadastre {
    const val ATTRIBUTION = "© Agenzia delle Entrate · CC-BY 4.0"
    private const val WMS = "https://wms.cartografia.agenziaentrate.gov.it/inspire/wms/ows01.php"
    private const val WFS = "https://wfs.cartografia.agenziaentrate.gov.it/inspire/wfs/owfs01.php"
    private const val LAYERS_FULL = "CP.CadastralZoning,acque,strade,fabbricati,CP.CadastralParcel,vestizioni"
    private const val LAYERS_MIN = "CP.CadastralParcel"
    const val MAX_PX = 2048
    /** Le particelle vengono disegnate dal servizio solo sotto questa scala (metri per pixel dell'immagine richiesta). */
    const val PARCEL_M_PER_PX = 1.1
    const val LABEL_M_PER_PX = 0.50

    private val client by lazy {
        val b = Http.client.newBuilder().cache(null).connectTimeout(8, TimeUnit.SECONDS).readTimeout(25, TimeUnit.SECONDS)
        runCatching {
            val tm = ChainCompletingTrustManager()
            val ctx = javax.net.ssl.SSLContext.getInstance("TLS").apply { init(null, arrayOf<javax.net.ssl.TrustManager>(tm), null) }
            b.sslSocketFactory(ctx.socketFactory, tm)
        }.onFailure { Log.i("POLAPP", "cadastre tls setup $it") }
        b.build()
    }
    @Volatile private var fullLayersOk = true
    @Volatile private var wfsForm = 0

    fun inItaly(ll: LL) = ll.lat in 35.2..47.2 && ll.lon in 6.5..18.8

    class Image(val bitmap: Bitmap, val south: Double, val west: Double, val north: Double, val east: Double, val mPerPx: Double) {
        fun covers(s: Double, w: Double, n: Double, e: Double) = s >= south && n <= north && w >= west && e <= east
    }

    private fun f(v: Double) = String.format(Locale.US, "%.7f", v)
    private fun mercY(lat: Double) = ln(tan(PI / 4 + lat * PI / 360))
    private fun latOf(y: Double) = (2 * atan(exp(y)) - PI / 2) * 180 / PI

    private fun bytes(url: String): Pair<String, ByteArray> =
        client.newCall(Request.Builder().url(url).build()).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            (r.header("Content-Type") ?: "") to (r.body?.bytes() ?: ByteArray(0))
        }

    /**
     * Immagine del catasto per il riquadro dato. [lightLines]: su satellite o mappa scura le linee nere del catasto
     * non si vedrebbero, quindi i tratti scuri diventano chiari.
     */
    suspend fun image(south: Double, west: Double, north: Double, east: Double, wPx: Int, hPx: Int, lightLines: Boolean): Image = withContext(Dispatchers.IO) {
        val w = wPx.coerceIn(64, MAX_PX); val h = hPx.coerceIn(64, MAX_PX)
        fun url(layers: String) = "$WMS?language=ita&SERVICE=WMS&VERSION=1.3.0&REQUEST=GetMap&FORMAT=image/png&TRANSPARENT=TRUE&STYLES=" +
            "&CRS=EPSG:6706&BBOX=${f(south)},${f(west)},${f(north)},${f(east)}&WIDTH=$w&HEIGHT=$h&LAYERS=$layers"
        val t0 = System.currentTimeMillis()
        var res = bytes(url(if (fullLayersOk) LAYERS_FULL else LAYERS_MIN))
        if (!res.first.startsWith("image") && fullLayersOk) {
            Log.i("POLAPP", "cadastre full layers refused: ${String(res.second).take(160).replace('\n', ' ')}")
            fullLayersOk = false
            res = bytes(url(LAYERS_MIN))
        }
        if (!res.first.startsWith("image")) throw IOException("catasto: " + String(res.second).take(160).replace('\n', ' '))
        val src = BitmapFactory.decodeByteArray(res.second, 0, res.second.size) ?: throw IOException("catasto: immagine non valida")
        val sw = src.width; val sh = src.height
        val px = IntArray(sw * sh)
        src.getPixels(px, 0, sw, 0, 0, sw, sh)
        src.recycle()
        // Il servizio riempie le particelle con un colore pieno (giallo chiaro) che coprirebbe la mappa sotto:
        // il colore di fondo più diffuso viene reso trasparente ("colore → trasparenza"), così restano linee, numeri e simboli.
        val hist = HashMap<Int, Int>()
        var k = 0
        while (k < px.size) { val c = px[k]; if (c ushr 24 > 200) { val key = c and 0xFFFFFF; hist[key] = (hist[key] ?: 0) + 1 }; k += 7 }
        val bg = hist.maxByOrNull { it.value }?.takeIf { e ->
            val c = e.key; e.value > px.size / 7 / 6 && ((c shr 16) and 255) + ((c shr 8) and 255) + (c and 255) > 450
        }?.key
        val fr = bg?.let { (it shr 16) and 255 } ?: 255; val fg = bg?.let { (it shr 8) and 255 } ?: 255; val fb = bg?.let { it and 255 } ?: 255
        fun part(v: Int, f: Int): Float = if (v < f) (f - v) / f.toFloat() else if (v > f) (v - f) / (255f - f) else 0f
        var drawn = 0
        for (i in px.indices) {
            val c = px[i]; val a0 = c ushr 24
            if (a0 == 0) continue
            var r = (c shr 16) and 255; var g = (c shr 8) and 255; var b = c and 255
            if (r >= 246 && g >= 246 && b >= 246) { px[i] = 0; continue }
            val al = maxOf(part(r, fr), part(g, fg), part(b, fb))
            if (al < 0.05f) { px[i] = 0; continue }
            r = ((r - (1 - al) * fr) / al).toInt().coerceIn(0, 255)
            g = ((g - (1 - al) * fg) / al).toInt().coerceIn(0, 255)
            b = ((b - (1 - al) * fb) / al).toInt().coerceIn(0, 255)
            // un po' più coprente: le linee sottili restano ben visibili anche su foto satellitare
            val a = (al * a0 * 1.6f).toInt().coerceIn(0, 255)
            drawn++
            px[i] = if (!lightLines) (a shl 24) or (r shl 16) or (g shl 8) or b
            // su satellite o mappa scura: tratti scuri o grigi → giallo chiaro; i colori (acque, strade, fogli) restano ma più luminosi
            else if (maxOf(r, g, b) - minOf(r, g, b) < 40 && r < 150) (a shl 24) or 0xFFEE58
            else (a shl 24) or (minOf(255, r + 70) shl 16) or (minOf(255, g + 70) shl 8) or minOf(255, b + 70)
        }
        // righe: da "gradi uniformi" a Mercatore (a questi ingrandimenti lo spostamento è di pochi pixel, ma così è esatto)
        val out = IntArray(sw * sh)
        val yN = mercY(north); val yS = mercY(south)
        for (row in 0 until sh) {
            val lat = latOf(yN + (yS - yN) * (row + 0.5) / sh)
            val sr = ((north - lat) / (north - south) * sh).toInt().coerceIn(0, sh - 1)
            System.arraycopy(px, sr * sw, out, row * sw, sw)
        }
        val bmp = Bitmap.createBitmap(out, sw, sh, Bitmap.Config.ARGB_8888)
        val mPerPx = Geo.distE(LL(south, west), LL(north, west)) / sh
        Log.i("POLAPP", "cadastre image ${sw}x$sh ${res.second.size / 1024} kB in ${System.currentTimeMillis() - t0} ms, drawn=$drawn px, bg=${bg?.let { Integer.toHexString(it) }}, ${"%.2f".format(Locale.US, mPerPx)} m/px")
        Image(bmp, south, west, north, east, mPerPx)
    }

    /** Un poligono della particella: contorno esterno ed eventuali buchi. */
    class Poly(val outer: List<LL>, val holes: List<List<LL>>) {
        val area get() = (Geo.area(outer) - holes.sumOf { Geo.area(it) }).coerceAtLeast(0.0)
    }

    class Parcel(val ref: String, val label: String, val polys: List<Poly>) {
        /** Codice catastale del comune (es. L219), foglio e numero di particella ricavati dal riferimento nazionale. */
        val comune: String
        val foglio: String
        val allegato: String
        val numero: String
        init {
            val m = Regex("""^([A-Z]\d{3})([A-Z]?)_(\d{4})(.)(.)\.(.+)$""").find(ref)
            comune = m?.let { it.groupValues[1] + it.groupValues[2] } ?: ref.substringBefore('_')
            foglio = m?.groupValues?.get(3)?.trimStart('0')?.ifEmpty { "0" } ?: ""
            allegato = m?.groupValues?.get(4)?.takeIf { it != "0" } ?: ""
            numero = m?.groupValues?.get(6) ?: label
        }
        val area get() = polys.sumOf { it.area }
        val perimeter get() = polys.sumOf { p -> Geo.pathLengthE(p.outer + p.outer.first()) }
        /** Contorno principale (il poligono più grande), senza il punto di chiusura ripetuto. */
        val outline: List<LL> get() = polys.maxByOrNull { it.area }?.outer ?: emptyList()
        fun contains(ll: LL) = polys.any { Geo.inside(ll, it.outer) && it.holes.none { h -> Geo.inside(ll, h) } }
    }

    private fun ring(text: String): List<LL> {
        val v = text.trim().split(Regex("\\s+")).mapNotNull { it.toDoubleOrNull() }
        val out = ArrayList<LL>(v.size / 2)
        var i = 0
        while (i + 1 < v.size) {
            // in Italia la latitudine è sempre maggiore della longitudine: così l'ordine degli assi non può ingannare
            val a = v[i]; val b = v[i + 1]
            out.add(if (a > b) LL(a, b) else LL(b, a))
            i += 2
        }
        if (out.size > 1 && Geo.distE(out.first(), out.last()) < 0.01) out.removeAt(out.lastIndex)
        return out
    }

    fun parseParcels(xml: String): List<Parcel> {
        val out = ArrayList<Parcel>()
        for (m in Regex("""<CP:CadastralParcel[\s>].*?</CP:CadastralParcel>""", RegexOption.DOT_MATCHES_ALL).findAll(xml)) {
            val t = m.value
            fun tag(n: String) = Regex("<CP:$n>([^<]*)</CP:$n>").find(t)?.groupValues?.get(1)?.trim() ?: ""
            val polys = Regex("""<gml:Polygon[\s>].*?</gml:Polygon>""", RegexOption.DOT_MATCHES_ALL).findAll(t).mapNotNull { pm ->
                val rings = Regex("""<gml:posList[^>]*>([^<]*)</gml:posList>""").findAll(pm.value).map { ring(it.groupValues[1]) }.filter { it.size >= 3 }.toList()
                if (rings.isEmpty()) null else Poly(rings.first(), rings.drop(1))
            }.toList()
            if (polys.isNotEmpty()) out.add(Parcel(tag("NATIONALCADASTRALREFERENCE"), tag("LABEL"), polys))
        }
        return out
    }

    /** La particella che contiene il punto (null se lì non ce n'è nessuna). */
    suspend fun parcelAt(ll: LL): Parcel? = withContext(Dispatchers.IO) {
        // Il servizio accetta solo richieste "per riquadro" e a volte ne rifiuta la forma o è al limite di richieste:
        // si provano le forme note, ripartendo da quella che ha funzionato l'ultima volta.
        fun box(d: Double, latFirst: Boolean) = if (latFirst) "${f(ll.lat - d)},${f(ll.lon - d)},${f(ll.lat + d)},${f(ll.lon + d)}"
            else "${f(ll.lon - d)},${f(ll.lat - d)},${f(ll.lon + d)},${f(ll.lat + d)}"
        val forms = listOf(
            "$WFS?language=ita&SERVICE=WFS&VERSION=2.0.0&REQUEST=GetFeature&TYPENAMES=CP:CadastralParcel&SRSNAME=urn:ogc:def:crs:EPSG::6706&BBOX=${box(0.000004, true)}&COUNT=30",
            "$WFS?language=ita&SERVICE=WFS&VERSION=2.0.0&TYPENAMES=CP:CadastralParcel&SRSNAME=urn:ogc:def:crs:EPSG::6706&BBOX=${box(0.00003, true)}&REQUEST=GetFeature&COUNT=100",
            "$WFS?SERVICE=WFS&VERSION=1.1.0&REQUEST=GetFeature&TYPENAME=CP:CadastralParcel&SRSNAME=EPSG:6706&BBOX=${box(0.00003, true)}&MAXFEATURES=50",
            "$WFS?SERVICE=WFS&VERSION=1.1.0&REQUEST=GetFeature&TYPENAME=CP:CadastralParcel&SRSNAME=EPSG:6706&BBOX=${box(0.00003, false)}&MAXFEATURES=50",
        )
        var xml = ""
        var ps: List<Parcel> = emptyList()
        var ok = false
        var last: Exception? = null
        loop@ for (round in 0 until 2) {
            for (k in forms.indices) {
                val idx = (wfsForm + k) % forms.size
                try {
                    val res = bytes(forms[idx])
                    xml = String(res.second)
                    ps = parseParcels(xml)
                    Log.i("POLAPP", "cadastre parcels at $ll (form $idx): ${ps.size} (${res.second.size / 1024} kB)" + if (ps.isEmpty()) " " + xml.take(260).replace('\n', ' ') else "")
                    if (ps.isNotEmpty() || xml.contains("FeatureCollection")) { ok = true; wfsForm = idx; break@loop }
                } catch (e: IOException) { last = e; Log.i("POLAPP", "cadastre parcels form $idx: ${e.toString().take(120)}") }
                kotlinx.coroutines.delay(500)
            }
            kotlinx.coroutines.delay(1500)
        }
        if (!ok) throw last ?: IOException("catasto: risposta non valida")
        ps.firstOrNull { it.contains(ll) } ?: ps.minByOrNull { it.area }
    }
}

/**
 * Il servizio delle mappe catastali usa certificati dell'autorità pubblica Sectigo (radici "R46"/"E46" del 2021),
 * presenti nei browser e negli Android recenti ma non in quelli più vecchi, dove la connessione fallirebbe.
 * La verifica resta quella di sistema; solo se fallisce si riprova con queste due radici pubbliche
 * (copiate dall'archivio di Mozilla). Vale soltanto per le richieste al catasto.
 */
private class ChainCompletingTrustManager : javax.net.ssl.X509TrustManager {
    private fun tmOf(ks: java.security.KeyStore?): javax.net.ssl.X509TrustManager =
        javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(ks) }.trustManagers.first { it is javax.net.ssl.X509TrustManager } as javax.net.ssl.X509TrustManager

    private val base = tmOf(null)
    private val extra: javax.net.ssl.X509TrustManager? = runCatching {
        val ks = java.security.KeyStore.getInstance(java.security.KeyStore.getDefaultType()).apply { load(null, null) }
        val cf = java.security.cert.CertificateFactory.getInstance("X.509")
        var n = 0
        // ogni blocco viene decodificato da sé (il lettore di sistema non accetta righe vuote tra un certificato e l'altro)
        Regex("-----BEGIN CERTIFICATE-----(.*?)-----END CERTIFICATE-----", RegexOption.DOT_MATCHES_ALL).findAll(SECTIGO_ROOTS).forEach { m ->
            val der = android.util.Base64.decode(m.groupValues[1], android.util.Base64.DEFAULT)
            ks.setCertificateEntry("sectigo${n++}", cf.generateCertificate(der.inputStream()))
        }
        if (n == 0) throw IllegalStateException("no bundled roots")
        tmOf(ks)
    }.onFailure { Log.i("POLAPP", "cadastre extra roots $it") }.getOrNull()
    @Volatile private var logged = false

    override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) = base.checkClientTrusted(chain, authType)
    override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = base.acceptedIssuers + (extra?.acceptedIssuers ?: emptyArray())

    private val fetched = java.util.concurrent.ConcurrentHashMap<String, java.security.cert.X509Certificate>()

    private fun cn(p: javax.security.auth.x500.X500Principal) = Regex("CN=([^,]+)").find(p.name)?.groupValues?.get(1) ?: p.name.take(40)

    private fun tryBoth(chain: Array<java.security.cert.X509Certificate>, authType: String): Boolean {
        if (runCatching { base.checkServerTrusted(chain, authType) }.isSuccess) return true
        val x = extra ?: return false
        return runCatching { x.checkServerTrusted(chain, authType) }.isSuccess
    }

    override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {
        try { base.checkServerTrusted(chain, authType); return } catch (e: java.security.cert.CertificateException) {
            val x = extra
            if (x != null && runCatching { x.checkServerTrusted(chain, authType) }.onFailure { if (!logged) Log.i("POLAPP", "cadastre tls bundled roots: ${it.toString().take(140)}") }.isSuccess) {
                if (!logged) { logged = true; Log.i("POLAPP", "cadastre tls: verified with bundled Sectigo root") }
                return
            }
            if (!logged) Log.i("POLAPP", "cadastre tls chain: " + chain.joinToString(" | ") { cn(it.subjectX500Principal) + " <- " + cn(it.issuerX500Principal) })
            // catena in disordine o con un anello mancante: la si ricostruisce dal certificato del server,
            // scaricando l'anello mancante dall'indirizzo scritto nel certificato; poi si ripete la verifica
            val path = ArrayList<java.security.cert.X509Certificate>()
            var cur = chain.first()
            path.add(cur)
            for (step in 0 until 4) {
                if (cur.subjectX500Principal == cur.issuerX500Principal) break
                val key = cur.issuerX500Principal.name
                val next = chain.firstOrNull { it.subjectX500Principal == cur.issuerX500Principal && it !in path }
                    ?: fetched[key] ?: fetchIssuer(cur)?.also { fetched[key] = it } ?: break
                path.add(next); cur = next
                if (tryBoth(path.toTypedArray(), authType)) {
                    if (!logged) { logged = true; Log.i("POLAPP", "cadastre tls: verified after rebuilding the chain (${path.size} certificates, ${fetched.size} downloaded)") }
                    return
                }
            }
            logged = true
            throw e
        }
    }

    /** Certificato dell'autorità che ha firmato [cert], dall'indirizzo "CA Issuers" scritto nel certificato. */
    private fun fetchIssuer(cert: java.security.cert.X509Certificate): java.security.cert.X509Certificate? {
        val ext = cert.getExtensionValue("1.3.6.1.5.5.7.1.1") ?: return null
        // gli indirizzi sono campi "URI" (etichetta 0x86, lunghezza, testo) dentro l'estensione
        val urls = ArrayList<String>()
        var i = 0
        while (i < ext.size - 2) {
            if (ext[i] == 0x86.toByte()) {
                var len = ext[i + 1].toInt() and 255; var at = i + 2
                if (len == 0x81 && at < ext.size) { len = ext[at].toInt() and 255; at++ }
                if (len in 8..250 && at + len <= ext.size) {
                    val t = String(ext, at, len, Charsets.ISO_8859_1)
                    if (t.startsWith("http") && !t.contains("ocsp", true)) { urls.add(t); i = at + len; continue }
                }
            }
            i++
        }
        if (!logged) Log.i("POLAPP", "cadastre tls issuer of ${cn(cert.subjectX500Principal)}: $urls")
        val cf = java.security.cert.CertificateFactory.getInstance("X.509")
        for (u in urls.map { it.replaceFirst("http://", "https://") }.distinct()) {
            val c = runCatching {
                val conn = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 6000; conn.readTimeout = 8000
                val bytes = conn.inputStream.use { it.readBytes() }
                cf.generateCertificates(bytes.inputStream()).filterIsInstance<java.security.cert.X509Certificate>()
                    .firstOrNull { it.subjectX500Principal == cert.issuerX500Principal }
            }.onFailure { if (!logged) Log.i("POLAPP", "cadastre tls issuer fetch $u: ${it.toString().take(100)}") }.getOrNull()
            if (c != null) return c
        }
        return null
    }
}

private const val SECTIGO_ROOTS = """
-----BEGIN CERTIFICATE-----
MIICOjCCAcGgAwIBAgIQQvLM2htpN0RfFf51KBC49DAKBggqhkjOPQQDAzBfMQsw
CQYDVQQGEwJHQjEYMBYGA1UEChMPU2VjdGlnbyBMaW1pdGVkMTYwNAYDVQQDEy1T
ZWN0aWdvIFB1YmxpYyBTZXJ2ZXIgQXV0aGVudGljYXRpb24gUm9vdCBFNDYwHhcN
MjEwMzIyMDAwMDAwWhcNNDYwMzIxMjM1OTU5WjBfMQswCQYDVQQGEwJHQjEYMBYG
A1UEChMPU2VjdGlnbyBMaW1pdGVkMTYwNAYDVQQDEy1TZWN0aWdvIFB1YmxpYyBT
ZXJ2ZXIgQXV0aGVudGljYXRpb24gUm9vdCBFNDYwdjAQBgcqhkjOPQIBBgUrgQQA
IgNiAAR2+pmpbiDt+dd34wc7qNs9Xzjoq1WmVk/WSOrsfy2qw7LFeeyZYX8QeccC
WvkEN/U0NSt3zn8gj1KjAIns1aeibVvjS5KToID1AZTc8GgHHs3u/iVStSBDHBv+
6xnOQ6OjQjBAMB0GA1UdDgQWBBTRItpMWfFLXyY4qp3W7usNw/upYTAOBgNVHQ8B
Af8EBAMCAYYwDwYDVR0TAQH/BAUwAwEB/zAKBggqhkjOPQQDAwNnADBkAjAn7qRa
qCG76UeXlImldCBteU/IvZNeWBj7LRoAasm4PdCkT0RHlAFWovgzJQxC36oCMB3q
4S6ILuH5px0CMk7yn2xVdOOurvulGu7t0vzCAxHrRVxgED1cf5kDW21USAGKcw==
-----END CERTIFICATE-----
-----BEGIN CERTIFICATE-----
MIIFijCCA3KgAwIBAgIQdY39i658BwD6qSWn4cetFDANBgkqhkiG9w0BAQwFADBf
MQswCQYDVQQGEwJHQjEYMBYGA1UEChMPU2VjdGlnbyBMaW1pdGVkMTYwNAYDVQQD
Ey1TZWN0aWdvIFB1YmxpYyBTZXJ2ZXIgQXV0aGVudGljYXRpb24gUm9vdCBSNDYw
HhcNMjEwMzIyMDAwMDAwWhcNNDYwMzIxMjM1OTU5WjBfMQswCQYDVQQGEwJHQjEY
MBYGA1UEChMPU2VjdGlnbyBMaW1pdGVkMTYwNAYDVQQDEy1TZWN0aWdvIFB1Ymxp
YyBTZXJ2ZXIgQXV0aGVudGljYXRpb24gUm9vdCBSNDYwggIiMA0GCSqGSIb3DQEB
AQUAA4ICDwAwggIKAoICAQCTvtU2UnXYASOgHEdCSe5jtrch/cSV1UgrJnwUUxDa
ef0rty2k1Cz66jLdScK5vQ9IPXtamFSvnl0xdE8H/FAh3aTPaE8bEmNtJZlMKpnz
SDBh+oF8HqcIStw+KxwfGExxqjWMrfhu6DtK2eWUAtaJhBOqbchPM8xQljeSM9xf
iOefVNlI8JhD1mb9nxc4Q8UBUQvX4yMPFF1bFOdLvt30yNoDN9HWOaEhUTCDsG3X
ME6WW5HwcCSrv0WBZEMNvSE6Lzzpng3LILVCJ8zab5vuZDCQOc2TZYEhMbUjUDM3
IuM47fgxMMxF/mL50V0yeUKH32rMVhlATc6qu/m1dkmU8Sf4kaWD5QazYw6A3OAS
VYCmO2a0OYctyPDQ0RTp5A1NDvZdV3LFOxxHVp3i1fuBYYzMTYCQNFu31xR13NgE
SJ/AwSiItOkcyqex8Va3e0lMWeUgFaiEAin6OJRpmkkGj80feRQXEgyDet4fsZfu
+Zd4KKTIRJLpfSYFplhym3kT2BFfrsU4YjRosoYwjviQYZ4ybPUHNs2iTG7sijbt
8uaZFURww3y8nDnAtOFr94MlI1fZEoDlSfB1D++N6xybVCi0ITz8fAr/73trdf+L
HaAZBav6+CuBQug4urv7qv094PPK306Xlynt8xhW6aWWrL3DkJiy4Pmi1KZHQ3xt
zwIDAQABo0IwQDAdBgNVHQ4EFgQUVnNYZJX5khqwEioEYnmhQBWIIUkwDgYDVR0P
AQH/BAQDAgGGMA8GA1UdEwEB/wQFMAMBAf8wDQYJKoZIhvcNAQEMBQADggIBAC9c
mTz8Bl6MlC5w6tIyMY208FHVvArzZJ8HXtXBc2hkeqK5Duj5XYUtqDdFqij0lgVQ
YKlJfp/imTYpE0RHap1VIDzYm/EDMrraQKFz6oOht0SmDpkBm+S8f74TlH7Kph52
gDY9hAaLMyZlbcp+nv4fjFg4exqDsQ+8FxG75gbMY/qB8oFM2gsQa6H61SilzwZA
Fv97fRheORKkU55+MkIQpiGRqRxOF3yEvJ+M0ejf5lG5Nkc/kLnHvALcWxxPDkjB
JYOcCj+esQMzEhonrPcibCTRAUH4WAP+JWgiH5paPHxsnnVI84HxZmduTILA7rpX
DhjvLpr3Etiga+kFpaHpaPi8TD8SHkXoUsCjvxInebnMMTzD9joiFgOgyY9mpFui
TdaBJQbpdqQACj7LzTWb4OE4y2BThihCQRxEV+ioratF4yUQvNs+ZUH7G6aXD+u5
dHn5HrwdVw1Hr8Mvn4dGp+smWg9WY7ViYG4A++MnESLn/pmPNPW56MORcr3Ywx65
LvKRRFHQV80MNNVIIb/bE/FmJUNS0nAiNs2fxBx1IK1jcmMGDw4nztJqDby1ORrp
0XZ60Vzk50lJLVU3aPAaOpg+VBeHVOmmJ1CJeyAvP/+/oYtKR5j/K3tJPsMpRmAY
QqszKbrAKbkTidOIijlBO8n9pu0f9GBj39ItVQGL
-----END CERTIFICATE-----
"""
