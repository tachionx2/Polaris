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
        var drawn = 0
        if (lightLines) for (i in px.indices) {
            val c = px[i]; val a = c ushr 24
            if (a == 0) continue
            drawn++
            val r = (c shr 16) and 255; val g = (c shr 8) and 255; val b = c and 255
            // tratti scuri o grigi → giallo chiaro; i colori (acque, strade, fogli) restano ma più luminosi
            px[i] = if (maxOf(r, g, b) - minOf(r, g, b) < 40 && r < 150) (a shl 24) or 0xFFEE58
            else (a shl 24) or (minOf(255, r + 70) shl 16) or (minOf(255, g + 70) shl 8) or minOf(255, b + 70)
        } else for (c in px) if (c ushr 24 != 0) drawn++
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
        Log.i("POLAPP", "cadastre image ${sw}x$sh ${res.second.size / 1024} kB in ${System.currentTimeMillis() - t0} ms, drawn=$drawn px, ${"%.2f".format(Locale.US, mPerPx)} m/px")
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
        val d = 0.000004   // ~0,4 m: basta toccare la particella per trovarla
        val url = "$WFS?language=ita&SERVICE=WFS&VERSION=2.0.0&REQUEST=GetFeature&TYPENAMES=CP:CadastralParcel" +
            "&SRSNAME=urn:ogc:def:crs:EPSG::6706&BBOX=${f(ll.lat - d)},${f(ll.lon - d)},${f(ll.lat + d)},${f(ll.lon + d)}&COUNT=30"
        val res = bytes(url)
        val xml = String(res.second)
        val ps = parseParcels(xml)
        Log.i("POLAPP", "cadastre parcels at $ll: ${ps.size} (${res.second.size / 1024} kB)" + if (ps.isEmpty()) " " + xml.take(140).replace('\n', ' ') else "")
        if (ps.isEmpty() && !xml.contains("FeatureCollection")) throw IOException("catasto: risposta non valida")
        ps.firstOrNull { it.contains(ll) } ?: ps.minByOrNull { it.area }
    }
}

/**
 * Alcuni server pubblici non inviano il certificato intermedio: i browser lo recuperano da soli, Android no,
 * e la connessione fallisce. Qui la verifica resta quella di sistema (stesse autorità radice del telefono):
 * se manca un anello, lo si scarica dall'indirizzo indicato nel certificato stesso e si ripete la verifica.
 * Nessun certificato viene accettato senza una catena valida fino a un'autorità già fidata dal telefono.
 */
private class ChainCompletingTrustManager : javax.net.ssl.X509TrustManager {
    private val base: javax.net.ssl.X509TrustManager =
        javax.net.ssl.TrustManagerFactory.getInstance(javax.net.ssl.TrustManagerFactory.getDefaultAlgorithm())
            .apply { init(null as java.security.KeyStore?) }.trustManagers.first { it is javax.net.ssl.X509TrustManager } as javax.net.ssl.X509TrustManager
    private val known = java.util.concurrent.ConcurrentHashMap<String, java.security.cert.X509Certificate>()

    override fun checkClientTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) = base.checkClientTrusted(chain, authType)
    override fun getAcceptedIssuers(): Array<java.security.cert.X509Certificate> = base.acceptedIssuers

    override fun checkServerTrusted(chain: Array<java.security.cert.X509Certificate>, authType: String) {
        try { base.checkServerTrusted(chain, authType); return } catch (e: java.security.cert.CertificateException) {
            val full = ArrayList(chain.toList())
            var last = full.last()
            Log.i("POLAPP", "tls chain incomplete: ${chain.size} cert, issuer=${last.issuerX500Principal.name.take(120)}")
            for (step in 0 until 3) {
                if (last.subjectX500Principal == last.issuerX500Principal) break
                val key = last.issuerX500Principal.name
                val issuer = known[key] ?: fetchIssuer(last)?.also { known[key] = it } ?: break
                full.add(issuer); last = issuer
                try {
                    base.checkServerTrusted(full.toTypedArray(), authType)
                    Log.i("POLAPP", "tls chain completed with ${full.size - chain.size} downloaded certificate(s)")
                    return
                } catch (_: java.security.cert.CertificateException) {}
            }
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
        Log.i("POLAPP", "tls issuer urls: $urls")
        val cf = java.security.cert.CertificateFactory.getInstance("X.509")
        for (u in urls.flatMap { listOf(it.replaceFirst("http://", "https://"), it) }.distinct()) {
            val c = runCatching {
                val conn = java.net.URL(u).openConnection() as java.net.HttpURLConnection
                conn.connectTimeout = 6000; conn.readTimeout = 8000
                val bytes = conn.inputStream.use { it.readBytes() }
                cf.generateCertificates(bytes.inputStream()).filterIsInstance<java.security.cert.X509Certificate>()
                    .firstOrNull { it.subjectX500Principal == cert.issuerX500Principal }
            }.onFailure { Log.i("POLAPP", "tls issuer fetch $u: ${it.toString().take(100)}") }.getOrNull()
            if (c != null) return c
        }
        return null
    }
}
