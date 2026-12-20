package com.tachionx.polaris.nav

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.speech.tts.TextToSpeech
import com.tachionx.polaris.data.Lang
import java.util.Locale

/** Sintesi vocale (TTS di sistema, funziona offline) + toni e vibrazione per gli avvisi. */
class Voice(private val ctx: Context) : TextToSpeech.OnInitListener {
    private var tts: TextToSpeech? = TextToSpeech(ctx, this)
    private var ready = false
    private var currentLocale: Locale? = null
    var enabled = true
    private val tone = runCatching { ToneGenerator(AudioManager.STREAM_NOTIFICATION, 90) }.getOrNull()

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (ready) applyLocale()
        tts?.setAudioAttributes(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
        )
    }

    private fun applyLocale() {
        val loc = Lang.locale
        if (loc != currentLocale) {
            tts?.language = loc
            currentLocale = loc
        }
    }

    fun say(text: String, urgent: Boolean = false, force: Boolean = false) {
        if ((!enabled && !force) || !ready || text.isBlank()) return
        applyLocale()
        tts?.speak(text, if (urgent) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, null, "p${System.nanoTime()}")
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
