package com.tachionx.polaris.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.tachionx.polaris.data.Lang
import java.util.Locale

/**
 * Sintesi vocale (TTS di sistema, funziona offline) + toni e vibrazione per gli avvisi.
 * Scelta di motore (pacchetti voce installati), voce e velocità; la musica si abbassa mentre parla;
 * le istruzioni di svolta hanno la precedenza (non finiscono mai in coda dietro altri messaggi).
 */
class Voice(private val ctx: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = TextToSpeech(ctx, this)
    private var ready = false
    private var currentLocale: Locale? = null
    var enabled = true
    private val tone = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull()
    private val am = ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager

    // preferenze
    private var engine = ""
    private var voiceName = ""
    private var rate = 1.0f
    var duck = true

    @Volatile private var speakingPriority = -1
    private val active = HashSet<String>()
    private var focus: AudioFocusRequest? = null

    private val attrs = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        val t = tts ?: return
        t.setAudioAttributes(attrs)
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) = finished(utteranceId)
            @Deprecated("Deprecated in Java") override fun onError(utteranceId: String?) = finished(utteranceId)
            override fun onError(utteranceId: String?, errorCode: Int) = finished(utteranceId)
            override fun onStop(utteranceId: String?, interrupted: Boolean) = finished(utteranceId)
        })
        if (ready) { currentLocale = null; applyLocale() }
    }

    private fun finished(id: String?) {
        synchronized(this) {
            if (id == null || !active.remove(id)) return
            if (active.isEmpty()) { speakingPriority = -1; releaseFocus() }
        }
    }

    /** Applica motore, voce e velocità scelti (ricrea il motore solo se cambia). */
    fun configure(engine: String, voiceName: String, ratePct: Int, duck: Boolean) {
        this.duck = duck
        rate = (ratePct.coerceIn(60, 160)) / 100f
        tts?.setSpeechRate(rate)
        if (engine != this.engine) {
            this.engine = engine
            this.voiceName = voiceName
            ready = false
            runCatching { tts?.shutdown() }
            tts = if (engine.isBlank()) TextToSpeech(ctx, this) else TextToSpeech(ctx, this, engine)
            return
        }
        if (voiceName != this.voiceName) { this.voiceName = voiceName; currentLocale = null; applyLocale() }
    }

    private fun applyLocale() {
        val t = tts ?: return
        val loc = Lang.locale
        if (loc != currentLocale) {
            t.language = loc
            currentLocale = loc
            t.setSpeechRate(rate)
            // voce scelta (solo se della lingua attuale), altrimenti la migliore offline disponibile
            val all = runCatching { t.voices?.toList() }.getOrNull().orEmpty()
            val mine = all.filter { it.locale.language == loc.language }
            val pick = mine.firstOrNull { it.name == voiceName }
                ?: mine.filter { !it.isNetworkConnectionRequired && "notInstalled" !in it.features.orEmpty() }.maxByOrNull { it.quality }
            pick?.let { runCatching { t.voice = it } }
        }
    }

    /** Voci installate per la lingua attuale: (nome tecnico, descrizione). */
    fun voices(): List<Pair<String, String>> {
        val t = tts ?: return emptyList()
        val lang = Lang.locale.language
        val list = runCatching { t.voices?.toList() }.getOrNull().orEmpty()
            .filter { it.locale.language == lang && "notInstalled" !in it.features.orEmpty() }
            .sortedWith(compareBy({ it.isNetworkConnectionRequired }, { it.locale.country != Lang.locale.country }, { -it.quality }, { it.name }))
        return list.mapIndexed { i, v ->
            val region = v.locale.getDisplayCountry(Lang.locale).ifBlank { v.locale.country }
            val net = if (v.isNetworkConnectionRequired) com.tachionx.polaris.data.tr(" · online", " · online") else com.tachionx.polaris.data.tr(" · offline", " · offline")
            val q = if (v.quality >= 400) com.tachionx.polaris.data.tr(" · alta qualità", " · high quality") else ""
            v.name to com.tachionx.polaris.data.tr("Voce ", "Voice ") + (i + 1) + (if (region.isNotBlank()) " ($region)" else "") + net + q
        }
    }

    /** Motori di sintesi installati (pacchetti voce): (pacchetto, nome). */
    fun engines(): List<Pair<String, String>> = runCatching { tts?.engines?.map { it.name to it.label } }.getOrNull().orEmpty()

    /** Durata stimata della frase (s) alla velocità scelta: serve per dire la svolta al momento giusto. */
    fun estimateSeconds(text: String): Double = 0.35 + text.length / (14.5 * rate)

    /**
     * [priority]: 2 = istruzione di svolta imminente (interrompe tutto e non viene interrotta da messaggi minori),
     * 1 = avvisi urgenti, 0 = normali (in coda).
     */
    @Volatile var testLog = false

    val isSpeaking: Boolean get() = runCatching { tts?.isSpeaking == true }.getOrDefault(false)

    /** Zittisce subito la voce (frase in corso e quelle in coda). */
    fun stop() {
        runCatching { tts?.stop() }
        synchronized(this) { active.clear(); speakingPriority = 0 }
        releaseFocus()
    }

    fun say(text: String, urgent: Boolean = false, force: Boolean = false, priority: Int = if (urgent) 1 else 0) {
        if (testLog) android.util.Log.i("POLAPP", "say p=$priority d=${com.tachionx.polaris.Core.nav.state.value.distToNext.toInt()} " +
            "kmh=${com.tachionx.polaris.Core.location.fix.value?.kmh?.toInt()} '$text'")
        if ((!enabled && !force) || !ready || text.isBlank()) return
        val t = tts ?: return
        applyLocale()
        val id = "p${System.nanoTime()}"
        val flush: Boolean
        synchronized(this) {
            flush = priority >= 1 && priority >= speakingPriority
            if (flush) { active.clear(); speakingPriority = priority } else speakingPriority = maxOf(speakingPriority, priority)
            active.add(id)
        }
        requestFocus()
        t.speak(text, if (flush) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, id)
    }

    /** Musica e podcast si abbassano mentre parla, poi tornano al volume normale. */
    private fun requestFocus() {
        if (!duck || focus != null) return
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) {
                val r = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK).setAudioAttributes(attrs).build()
                am.requestAudioFocus(r); focus = r
            }
        }
    }

    private fun releaseFocus() {
        val f = focus ?: return
        focus = null
        runCatching { if (Build.VERSION.SDK_INT >= 26) am.abandonAudioFocusRequest(f) }
    }

    fun beep(times: Int = 1) {
        val t = tone ?: return
        runCatching { t.startTone(if (times > 1) ToneGenerator.TONE_PROP_BEEP2 else ToneGenerator.TONE_PROP_BEEP, 180) }
    }

    fun alarm() {
        runCatching { tone?.startTone(ToneGenerator.TONE_CDMA_EMERGENCY_RINGBACK, 1500) }
        vibrate(longArrayOf(0, 400, 200, 400, 200, 800))
    }

    fun vibrate(pattern: LongArray = longArrayOf(0, 120, 80, 120)) {
        val v: Vibrator? = if (Build.VERSION.SDK_INT >= 31)
            (ctx.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager)?.defaultVibrator
        else @Suppress("DEPRECATION") (ctx.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator)
        runCatching { v?.vibrate(VibrationEffect.createWaveform(pattern, -1)) }
    }

    fun shutdown() {
        tts?.shutdown()
        tts = null
        tone?.release()
    }
}
