package com.tachionx.polaris.ui

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.speech.RecognizerIntent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.Lang
import com.tachionx.polaris.data.tr

/**
 * Dettatura degli indirizzi con il riconoscimento vocale del telefono (Google o equivalente):
 * lingua dell'app (italiano / inglese), fino a 5 interpretazioni alternative, così se la prima
 * non trova nulla si prova la seconda. Funziona anche sottovoce e, se il pacchetto lingua è
 * installato, anche senza rete.
 */
@Composable
fun rememberVoiceInput(prompt: String, onResult: (List<String>) -> Unit): () -> Unit {
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        if (r.resultCode == Activity.RESULT_OK) {
            val alts = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS).orEmpty().filter { it.isNotBlank() }
            if (alts.isNotEmpty()) onResult(alts)
        }
    }
    return {
        val tag = Lang.locale.toLanguageTag()
        val i = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, tag)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, tag)
            .putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 5)
            .putExtra(RecognizerIntent.EXTRA_PROMPT, prompt)
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, !com.tachionx.polaris.net.Http.online())
        try { launcher.launch(i) } catch (e: ActivityNotFoundException) {
            Core.toast(tr("Riconoscimento vocale non disponibile: installa o attiva l'app Google", "Speech recognition unavailable: install or enable the Google app"))
        }
    }
}

/** Icona microfono pronta da mettere in un campo o in una barra. */
@Composable
fun MicIcon(tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Icon(Icons.Filled.Mic, tr("Detta", "Dictate"), tint = tint,
        modifier = modifier.testTag("mic").clickable(onClick = onClick).padding(4.dp).size(size))
}
