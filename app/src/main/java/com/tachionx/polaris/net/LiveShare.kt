package com.tachionx.polaris.net

import android.util.Base64
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.util.LL
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.eclipse.paho.client.mqttv3.IMqttDeliveryToken
import org.eclipse.paho.client.mqttv3.MqttCallbackExtended
import org.eclipse.paho.client.mqttv3.MqttClient
import org.eclipse.paho.client.mqttv3.MqttConnectOptions
import org.eclipse.paho.client.mqttv3.MqttMessage
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence
import org.json.JSONObject
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** Dati di una posizione condivisa in tempo reale. */
data class LivePosition(
    val name: String,
    val ll: LL,
    val speedKmh: Double,
    val bearing: Double?,
    val accuracy: Double,
    val time: Long,
    val dest: LL?,
    val destName: String?,
    val etaMillis: Long?,
    val remainingM: Double?,
    val active: Boolean,
    val alt: Double? = null,
    /** Posizioni intermedie dall'invio precedente (per registrare l'amico senza buchi). */
    val trail: List<com.tachionx.polaris.track.LivePoint> = emptyList(),
)

/**
 * Condivisione della posizione in tempo reale.
 * Trasporto: broker MQTT pubblico (HiveMQ), messaggio "retained" = ultima posizione sempre disponibile.
 * Privacy: ogni messaggio è cifrato AES-256-GCM; la chiave sta solo nel link (dopo il #) e non passa dai server.
 */
object LiveShare {
    const val VIEWER = "https://tachionx2.github.io/Polaris-Live/"
    private const val BROKER = "ssl://broker.hivemq.com:8883"
    private const val PREFIX = "polaris/live/"

    data class Session(val topic: String, val key: ByteArray, val startedAt: Long, val until: Long?, val untilArrival: Boolean, val fast: Boolean = false) {
        val link: String get() = "$VIEWER#${topic}.${b64(key)}"
        val appLink: String get() = "polaris://live?s=${topic}.${b64(key)}"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val rnd = SecureRandom()

    // ---------------- invio ----------------
    private val _session = MutableStateFlow<Session?>(null)
    val session: StateFlow<Session?> = _session
    private val _lastSent = MutableStateFlow<Long?>(null)
    val lastSent: StateFlow<Long?> = _lastSent
    private var sender: MqttClient? = null
    private var sendJob: Job? = null

    fun b64(b: ByteArray): String = Base64.encodeToString(b, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)
    private fun unb64(s: String): ByteArray = Base64.decode(s, Base64.URL_SAFE or Base64.NO_PADDING or Base64.NO_WRAP)

    private fun randomTopic(): String {
        val chars = "abcdefghijkmnpqrstuvwxyz23456789"
        return (1..20).map { chars[rnd.nextInt(chars.length)] }.joinToString("")
    }

    /**
     * Avvia la condivisione. [minutes] = durata (null = finché non la fermi), [untilArrival] = si ferma all'arrivo.
     * [snapshot] fornisce di continuo la posizione attuale e i dati del viaggio.
     */
    fun start(minutes: Int?, untilArrival: Boolean, fast: Boolean = false, snapshot: () -> LivePosition?): Session {
        stop(sendEnd = false)
        val key = ByteArray(32).also { rnd.nextBytes(it) }
        val now = System.currentTimeMillis()
        val s = Session(randomTopic(), key, now, minutes?.let { now + it * 60_000L }, untilArrival, fast)
        synchronized(trailBuf) { trailBuf.clear() }
        _session.value = s
        sendJob = scope.launch {
            var lastLL: LL? = null
            var lastAt = 0L
            while (isActive) {
                val cur = _session.value ?: break
                if (cur.until != null && System.currentTimeMillis() > cur.until) { stop(); break }
                val p = snapshot()
                if (p != null) {
                    if (cur.untilArrival && !p.active) { publish(cur, p); stop(sendEnd = false); break }
                    val moved = lastLL?.let { com.tachionx.polaris.util.Geo.dist(it, p.ll) } ?: Double.MAX_VALUE
                    val age = System.currentTimeMillis() - lastAt
                    // gara: ogni secondo; normale: ogni ~8 s in movimento, ogni 30 s da fermi
                    if ((cur.fast && (moved > 0.5 || age > 5_000)) || moved > 15 || age > 30_000) {
                        val trail = synchronized(trailBuf) { ArrayList(trailBuf).also { trailBuf.clear() } }
                        if (publish(cur, p.copy(trail = trail))) { lastLL = p.ll; lastAt = System.currentTimeMillis(); _lastSent.value = lastAt }
                        else synchronized(trailBuf) { trailBuf.addAll(0, trail.takeLast(40)) }
                    }
                }
                delay(if (cur.fast) 1_000 else 8_000)
            }
        }
        return s
    }

    /** Modalità gara/allenamento: un aggiornamento al secondo (più fluido, consuma un po' più batteria e dati). */
    fun setFast(on: Boolean) {
        _session.value = _session.value?.copy(fast = on)
    }

    // posizioni accumulate tra un invio e l'altro: chi ci registra riceve la traccia completa
    private val trailBuf = ArrayList<com.tachionx.polaris.track.LivePoint>()

    /** Chiamato a ogni posizione GPS mentre si condivide. */
    fun onFix(p: com.tachionx.polaris.track.LivePoint) {
        if (_session.value == null) return
        synchronized(trailBuf) {
            val last = trailBuf.lastOrNull()
            if (last != null && p.time - last.time < 900) return
            trailBuf.add(p)
            if (trailBuf.size > 40) trailBuf.removeAt(0)
        }
    }

    fun stop(sendEnd: Boolean = true) {
        val s = _session.value
        sendJob?.cancel()
        sendJob = null
        _session.value = null
        if (s != null && sendEnd) scope.launch {
            runCatching {
                val end = JSONObject().put("v", 1).put("act", false).put("t", System.currentTimeMillis())
                publishRaw(s.topic, encrypt(s.key, end.toString()))
            }
            runCatching { sender?.disconnect(2000) }
            sender = null
        }
    }

    private fun json(p: LivePosition): String = JSONObject()
        .put("v", 1).put("n", p.name)
        .put("lat", p.ll.lat).put("lon", p.ll.lon)
        .put("spd", p.speedKmh).put("brg", p.bearing ?: JSONObject.NULL).put("acc", p.accuracy)
        .put("t", p.time)
        .put("dlat", p.dest?.lat ?: JSONObject.NULL).put("dlon", p.dest?.lon ?: JSONObject.NULL)
        .put("dn", p.destName ?: JSONObject.NULL)
        .put("eta", p.etaMillis ?: JSONObject.NULL).put("rem", p.remainingM ?: JSONObject.NULL)
        .put("act", p.active)
        .put("alt", p.alt?.let { Math.round(it * 10) / 10.0 } ?: JSONObject.NULL)
        .also { o ->
            if (p.trail.isNotEmpty()) o.put("tr", org.json.JSONArray().also { a ->
                // [lat, lon, ms prima di t, km/h, quota]
                p.trail.forEach { q ->
                    a.put(org.json.JSONArray().put(Math.round(q.ll.lat * 1e6) / 1e6).put(Math.round(q.ll.lon * 1e6) / 1e6)
                        .put(p.time - q.time).put(q.speedMs?.let { Math.round(it * 36.0) / 10.0 } ?: JSONObject.NULL)
                        .put(q.ele?.let { Math.round(it) } ?: JSONObject.NULL))
                }
            })
        }
        .toString()

    private suspend fun publish(s: Session, p: LivePosition): Boolean =
        runCatching { publishRaw(s.topic, encrypt(s.key, json(p))); true }.getOrDefault(false)

    private suspend fun publishRaw(topic: String, payload: String) = withContext(Dispatchers.IO) {
        val c = sender?.takeIf { it.isConnected } ?: connect("pls" + randomTopic().take(10)).also { sender = it }
        c.publish(PREFIX + topic, MqttMessage(payload.toByteArray()).apply { qos = 1; isRetained = true })
    }

    private fun connect(clientId: String): MqttClient {
        val c = MqttClient(BROKER, clientId, MemoryPersistence())
        c.connect(MqttConnectOptions().apply {
            isCleanSession = true
            isAutomaticReconnect = true
            connectionTimeout = 15
            keepAliveInterval = 45
        })
        return c
    }

    // ---------------- cifratura ----------------
    private fun encrypt(key: ByteArray, text: String): String {
        val iv = ByteArray(12).also { rnd.nextBytes(it) }
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        return b64(iv + c.doFinal(text.toByteArray()))
    }

    private fun decrypt(key: ByteArray, payload: String): String {
        val all = unb64(payload.trim())
        val c = Cipher.getInstance("AES/GCM/NoPadding")
        c.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, all.copyOfRange(0, 12)))
        return String(c.doFinal(all.copyOfRange(12, all.size)))
    }

    // ---------------- ricezione (un amico ti condivide la sua posizione) ----------------
    private val _friend = MutableStateFlow<LivePosition?>(null)
    val friend: StateFlow<LivePosition?> = _friend
    private val _following = MutableStateFlow(false)
    val following: StateFlow<Boolean> = _following
    private var receiver: MqttClient? = null
    /** Riceve ogni posizione nuova dell'amico (traccia completa, in ordine): usato per registrarlo. */
    @Volatile var onFriendPoints: ((List<com.tachionx.polaris.track.LivePoint>) -> Unit)? = null
    private var lastFriendT = 0L

    private fun deliver(p: LivePosition) {
        if (!p.active || p.ll.lat == 0.0) return
        val all = (p.trail + com.tachionx.polaris.track.LivePoint(p.ll, p.time, (p.speedKmh / 3.6).toFloat(), p.alt, p.accuracy.toFloat()))
            .filter { it.time > lastFriendT }.sortedBy { it.time }
        if (all.isEmpty()) return
        lastFriendT = all.last().time
        runCatching { onFriendPoints?.invoke(all) }
    }

    /** Accetta il link completo (https://…/#topic.key) o solo "topic.key". */
    fun follow(linkOrCode: String): Boolean {
        val code = linkOrCode.substringAfter('#').substringAfter("s=").trim()
        val topic = code.substringBefore('.')
        val key = runCatching { unb64(code.substringAfter('.')) }.getOrNull() ?: return false
        if (topic.length < 8 || key.size != 32) return false
        unfollow()
        lastFriendT = 0L
        _following.value = true
        scope.launch {
            runCatching {
                val c = MqttClient(BROKER, "plr" + randomTopic().take(10), MemoryPersistence())
                c.setCallback(object : MqttCallbackExtended {
                    override fun connectComplete(reconnect: Boolean, serverURI: String?) {
                        runCatching { c.subscribe(PREFIX + topic, 1) }
                    }
                    override fun connectionLost(cause: Throwable?) {}
                    override fun messageArrived(t: String?, message: MqttMessage?) {
                        val m = message ?: return
                        runCatching { parse(JSONObject(decrypt(key, String(m.payload)))).also { _friend.value = it; deliver(it) } }
                    }
                    override fun deliveryComplete(token: IMqttDeliveryToken?) {}
                })
                c.connect(MqttConnectOptions().apply { isCleanSession = true; isAutomaticReconnect = true; connectionTimeout = 15; keepAliveInterval = 45 })
                c.subscribe(PREFIX + topic, 1)
                receiver = c
            }.onFailure { _following.value = false }
        }
        return true
    }

    fun unfollow() {
        _following.value = false
        _friend.value = null
        val r = receiver
        receiver = null
        if (r != null) scope.launch { runCatching { r.disconnect(1500) } }
    }

    private fun parse(o: JSONObject): LivePosition {
        fun d(k: String) = if (o.isNull(k)) null else o.optDouble(k)
        val prev = _friend.value
        val active = o.optBoolean("act", true)
        if (!active && !o.has("lat")) return (prev ?: LivePosition(tr("Amico", "Friend"), LL(0.0, 0.0), 0.0, null, 0.0, o.optLong("t"), null, null, null, null, false)).copy(active = false)
        val dl = d("dlat"); val dn = d("dlon")
        return LivePosition(
            name = o.optString("n").ifBlank { tr("Amico", "Friend") },
            ll = LL(o.getDouble("lat"), o.getDouble("lon")),
            speedKmh = o.optDouble("spd", 0.0),
            bearing = d("brg"),
            accuracy = o.optDouble("acc", 0.0),
            time = o.optLong("t"),
            dest = if (dl != null && dn != null) LL(dl, dn) else null,
            destName = if (o.isNull("dn")) null else o.optString("dn"),
            etaMillis = if (o.isNull("eta")) null else o.optLong("eta"),
            remainingM = d("rem"),
            active = active,
            alt = d("alt"),
            trail = o.optJSONArray("tr")?.let { a ->
                val t0 = o.optLong("t")
                (0 until a.length()).mapNotNull { i ->
                    runCatching {
                        val q = a.getJSONArray(i)
                        com.tachionx.polaris.track.LivePoint(LL(q.getDouble(0), q.getDouble(1)), t0 - q.getLong(2),
                            if (q.isNull(3)) null else (q.getDouble(3) / 3.6).toFloat(), if (q.isNull(4)) null else q.getDouble(4), null)
                    }.getOrNull()
                }
            } ?: emptyList(),
        )
    }
}
