package com.tachionx.polaris.ui

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.Fuel
import com.tachionx.polaris.data.HudFlip
import com.tachionx.polaris.data.Prefs
import com.tachionx.polaris.data.RouteMode
import com.tachionx.polaris.data.ThemeMode
import com.tachionx.polaris.data.Vehicle
import com.tachionx.polaris.data.tr
import java.util.Locale

@Composable
internal fun Toggle(title: String, sub: String? = null, value: Boolean, onChange: (Boolean) -> Unit) {
    val pal = LocalPal.current
    // tutta la riga si tocca (non solo l'interruttore)
    Row(Modifier.fillMaxWidth().clickable { onChange(!value) }.padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, color = pal.text, fontSize = 15.sp)
            if (sub != null) Text(sub, color = pal.textDim, fontSize = 12.sp)
        }
        Switch(value, onChange)
    }
}

@Composable
private fun <T> Choice(items: List<T>, selected: T, label: (T) -> String, emoji: (T) -> String? = { null }, onPick: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        items.forEach { Pill(label(it), selected = it == selected, emoji = emoji(it)) { onPick(it) } }
    }
}

@Composable
private fun SliderRow(title: String, value: Float, range: ClosedFloatingPointRange<Float>, steps: Int = 0, fmt: (Float) -> String, onChange: (Float) -> Unit) {
    val pal = LocalPal.current
    Column(Modifier.padding(vertical = 4.dp)) {
        Row { Text(title, color = pal.text, fontSize = 15.sp, modifier = Modifier.weight(1f)); Text(fmt(value), color = pal.accent, fontSize = 15.sp, fontWeight = FontWeight.SemiBold) }
        Slider(value, onChange, valueRange = range, steps = steps)
    }
}

@Composable
private fun Field(title: String, value: String, number: Boolean = false, onChange: (String) -> Unit) {
    var v by remember { mutableStateOf(value) }
    OutlinedTextField(
        v, { v = it; onChange(it) }, label = { Text(title) }, singleLine = true,
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), shape = RoundedCornerShape(14.dp),
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Decimal) else KeyboardOptions.Default,
    )
}

@Composable
fun SettingsSheet(vm: MainVm) {
    val pal = LocalPal.current
    val p by vm.settings.state.collectAsState()
    val ctx = LocalContext.current
    fun up(f: (Prefs) -> Prefs) = vm.settings.update(f)
    val smsPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (!ok) Core.toast(tr("Senza permesso SMS si aprirà l'app Messaggi già compilata", "Without SMS permission the Messages app will open pre-filled"))
    }

    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 30.dp).verticalScroll(rememberScrollState())) {
        Text(tr("Impostazioni", "Settings"), color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)

        SectionTitle("Fitness")
        Row(Modifier.fillMaxWidth().clickable { vm.open(Sheet.FITNESS) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("Passi, km, calorie, obiettivi", "Steps, km, calories, goals"), color = pal.text, fontSize = 15.sp)
                Text(if (!p.fitnessOn) tr("Spento (facoltativo)", "Off (optional)") else if (p.fitnessLive) tr("Attivo · monitoraggio continuo in tempo reale", "On · continuous live monitoring")
                    else tr("Attivo · tempo reale con l'app aperta", "On · live while the app is open"),
                    color = pal.textDim, fontSize = 12.sp)
            }
            Text(tr("Apri", "Open"), color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        }

        SectionTitle(tr("Lingua", "Language"))
        Choice(listOf(false, true), p.english, { if (it) "English" else "Italiano" }, { if (it) "🇬🇧" else "🇮🇹" }) { e -> up { it.copy(english = e) } }

        SectionTitle(tr("Aspetto", "Appearance"))
        Choice(ThemeMode.entries, p.theme, { it.label }, { when (it) { ThemeMode.AUTO -> "🌗"; ThemeMode.LIGHT -> "🏜️"; ThemeMode.DARK -> "🪨" } }) { t -> up { it.copy(theme = t) } }
        Toggle(tr("Schermo sempre acceso in guida", "Keep screen on while driving"), value = p.keepScreenOn) { v -> up { it.copy(keepScreenOn = v) } }
        Toggle(tr("Sopra il blocco schermo", "Over the lock screen"),
            tr("Navigazione e registrazione restano visibili e usabili anche a telefono bloccato; per uscire dall'app serve sbloccare.",
                "Navigation and recording stay visible and usable while locked; unlock to leave the app."),
            p.overLockScreen) { v -> up { it.copy(overLockScreen = v) } }
        if (p.overLockScreen) Toggle(tr("…sempre, anche a mappa ferma", "…always, even with no navigation"),
            tr("Polaris resta sopra il blocco schermo ogni volta che è aperto. Chi prende il telefono bloccato può vedere mappa, ricerche e luoghi salvati.",
                "Polaris stays over the lock screen whenever it is open. Anyone holding the locked phone can see the map, searches and saved places."),
            p.overLockAlways) { v -> up { it.copy(overLockAlways = v) } }
        Text(tr("Finestra ridotta quando esci dall'app", "Small window when leaving the app"), color = pal.text, fontSize = 15.sp, modifier = Modifier.padding(top = 12.dp))
        Text(tr("Polaris continua in un riquadro sopra le altre app: si sposta col dito, un tocco lo riporta a schermo intero.",
            "Polaris keeps running in a small window over other apps: drag to move it, tap to return to full screen."), color = pal.textDim, fontSize = 12.sp)
        Choice(listOf(1, 2, 0), p.pip, { when (it) { 1 -> tr("In viaggio", "While travelling"); 2 -> tr("Sempre", "Always"); else -> tr("Mai", "Never") } }) { v -> up { it.copy(pip = v) } }

        SectionTitle(tr("Veicolo", "Vehicle"))
        Choice(Vehicle.entries, p.vehicle, { it.label }, { it.emoji }) { v -> up { it.copy(vehicle = v) } }
        if (p.vehicle == Vehicle.ECAR) EvSettings(p) { f -> up(f) }

        SectionTitle(tr("Percorso", "Route"))
        Choice(RouteMode.entries, p.routeMode, { it.label }, { when (it) { RouteMode.FAST -> "⚡"; RouteMode.SHORT -> "🍃"; RouteMode.SCENIC -> "🏞️" } }) { m -> up { it.copy(routeMode = m) } }
        Toggle(tr("Evita autostrade", "Avoid motorways"), value = p.avoidHighways) { v -> up { it.copy(avoidHighways = v) } }
        Toggle(tr("Evita pedaggi", "Avoid tolls"), value = p.avoidTolls) { v -> up { it.copy(avoidTolls = v) } }
        Toggle(tr("Evita traghetti e treni navetta", "Avoid ferries and car trains"), value = p.avoidFerries) { v -> up { it.copy(avoidFerries = v) } }
        Toggle(tr("Evita strade sterrate", "Avoid unpaved roads"), value = p.avoidUnpaved) { v -> up { it.copy(avoidUnpaved = v) } }

        SectionTitle(tr("Guida", "Guidance"))
        Toggle(tr("Istruzioni vocali", "Voice guidance"), value = p.voice) { v -> up { it.copy(voice = v) } }
        if (p.voice) VoiceSettings(p) { f -> up(f) }
        Toggle(tr("Super zoom sulle svolte", "Super zoom at turns"), tr("Zoom ravvicinato sulla freccia quando la svolta è vicina e vai piano", "Close zoom on the arrow when a turn is near and you're slow"), p.autoZoomTurns) { v -> up { it.copy(autoZoomTurns = v) } }
        if (p.autoZoomTurns) SliderRow(tr("Attivo sotto", "Active below"), p.autoZoomBelowKmh.toFloat(), 20f..110f, 8, { "${it.toInt()} km/h" }) { v -> up { it.copy(autoZoomBelowKmh = v.toInt()) } }
        Toggle(tr("Vista 3D inclinata in navigazione", "Tilted 3D view while navigating"), value = p.tilt3d) { v -> up { it.copy(tilt3d = v) } }

        SectionTitle(tr("Autovelox e limiti", "Speed cameras & limits"))
        Toggle(tr("Avvisi autovelox, tutor, T-red", "Speed, average-speed & red-light cameras"),
            tr("Dati OpenStreetMap aggiornati di continuo, in tutta Europa e nel mondo.",
                "Continuously updated OpenStreetMap data, across Europe and worldwide."),
            p.cameraAlerts) { v -> up { it.copy(cameraAlerts = v) } }
        if (p.cameraAlerts) Toggle(
            tr("Avvisi completi in tutti i Paesi", "Full alerts in every country"),
            tr("Mostra e annuncia autovelox anche in Svizzera e Germania (dove l'uso alla guida è vietato e sanzionato) e con distanza esatta in Francia. La responsabilità è tua.",
                "Show and announce cameras also in Switzerland and Germany (where use while driving is banned and fined) and with exact distance in France. Your responsibility."),
            p.camerasEverywhere,
        ) { v -> up { it.copy(camerasEverywhere = v) } }
        com.tachionx.polaris.net.EuropeData.summary()?.let { Text(it + tr(" · aggiornato ogni settimana, più le novità in tempo reale.", " · refreshed weekly, plus live additions."), color = pal.textDim, fontSize = 12.sp) }
        if (p.cameraAlerts) SliderRow(tr("Distanza di preavviso", "Warning distance"), p.cameraAlertMeters.toFloat(), 200f..1500f, 12, { "${it.toInt()} m" }) { v -> up { it.copy(cameraAlertMeters = v.toInt()) } }
        val myCams by com.tachionx.polaris.data.MyCameras.all.collectAsState()
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(tr("I miei autovelox: ${myCams.size}", "My cameras: ${myCams.size}"), color = pal.text, fontSize = 15.sp)
                Text(tr("Si aggiungono con 📍+ mentre guidi, a voce (\"segnala autovelox\") o dalla scheda di un punto sulla mappa. Per toglierne uno toccalo sulla mappa.",
                    "Add with 📍+ while driving, by voice (\"report speed camera\") or from a map point's sheet. Tap one on the map to remove it."), color = pal.textDim, fontSize = 12.sp)
            }
            var sure by remember { mutableStateOf(false) }
            if (myCams.isNotEmpty()) androidx.compose.material3.TextButton({ if (sure) { com.tachionx.polaris.data.MyCameras.clear(); sure = false } else sure = true }) {
                Text(if (sure) tr("Confermi?", "Sure?") else tr("Rimuovi tutti", "Remove all"), color = pal.danger)
            }
        }
        Toggle(tr("Segnale acustico oltre il limite", "Beep above the limit"), value = p.speedLimitBeep) { v -> up { it.copy(speedLimitBeep = v) } }
        SliderRow(tr("Tolleranza", "Tolerance"), p.speedTolerance.toFloat(), 0f..15f, 14, { "+${it.toInt()} km/h" }) { v -> up { it.copy(speedTolerance = v.toInt()) } }

        SectionTitle(tr("Sicurezza", "Safety"))
        Field(tr("Numero di emergenza", "Emergency number"), p.emergencyNumber) { v -> up { it.copy(emergencyNumber = v.trim().ifBlank { "112" }) } }
        Field(tr("Contatti SOS (numeri separati da virgola)", "SOS contacts (comma-separated numbers)"), p.emergencyContacts) { v ->
            up { it.copy(emergencyContacts = v) }
        }
        if (p.emergencyContacts.isNotBlank() && !Actions.canSms(ctx)) {
            SecondaryBtn(tr("Consenti invio SMS automatico", "Allow automatic SMS"), Modifier.fillMaxWidth()) { smsPerm.launch(Manifest.permission.SEND_SMS) }
        }
        Toggle(tr("Rilevamento incidente / caduta", "Crash / fall detection"),
            tr("Dopo un urto forte: conto alla rovescia di 30 s, poi SOS ai contatti", "After a strong impact: 30 s countdown, then SOS to contacts"), p.crashDetection) { v -> up { it.copy(crashDetection = v) } }
        SliderRow(tr("Promemoria pausa dopo", "Break reminder after"), p.fatigueMinutes.toFloat(), 0f..240f, 15, { if (it < 1) tr("mai", "never") else "${it.toInt()} min" }) { v -> up { it.copy(fatigueMinutes = v.toInt()) } }

        SectionTitle(tr("Consumi e costi", "Fuel & costs"))
        Choice(Fuel.entries, p.fuel, { it.label }) { f -> up { it.copy(fuel = f) } }
        Field(tr("Consumo medio (per 100 km)", "Average consumption (per 100 km)"), String.format(Locale.US, "%.1f", p.consumption), true) { v ->
            v.replace(',', '.').toFloatOrNull()?.let { c -> up { it.copy(consumption = c) } }
        }
        Field(tr("Prezzo di riserva (", "Fallback price (") + p.fuel.unit + ")", String.format(Locale.US, "%.3f", p.fuelPrice), true) { v ->
            v.replace(',', '.').toFloatOrNull()?.let { c -> up { it.copy(fuelPrice = c) } }
        }
        Field(tr("Pedaggio medio €/km (Italia ≈ 0,08)", "Average toll €/km (Italy ≈ 0.08)"), String.format(Locale.US, "%.3f", p.tollPerKm), true) { v ->
            v.replace(',', '.').toFloatOrNull()?.let { c -> up { it.copy(tollPerKm = c) } }
        }

        SectionTitle(tr("Traffico in tempo reale", "Live traffic"))
        Text(tr("Facoltativo: chiave gratuita TomTom (developer.tomtom.com, 2.500 richieste al giorno). Aggiunge ritardi, code e deviazioni.",
            "Optional: free TomTom key (developer.tomtom.com, 2,500 requests/day). Adds delays, jams and detours."), color = pal.textDim, fontSize = 12.sp)
        Field(tr("Chiave API TomTom", "TomTom API key"), p.tomtomKey) { v -> up { it.copy(tomtomKey = v.trim()) } }
        Field(tr("Chiave Tankerkönig (prezzi carburante in Germania)", "Tankerkönig key (fuel prices in Germany)"), p.tankerKey) { v -> up { it.copy(tankerKey = v.trim()) } }
        Text(tr("Gratuita e personale: si richiede su creativecommons.tankerkoenig.de. Italia, Francia, Spagna e Austria funzionano senza chiave.",
            "Free and personal: request it at creativecommons.tankerkoenig.de. Italy, France, Spain and Austria work without a key."), color = pal.textDim, fontSize = 11.sp)

        SectionTitle(tr("GPS e ricevitori esterni", "GPS and external receivers"))
        GpsStatusText()
        Text(tr("Polaris usa la posizione di sistema di Android: un ricevitore GPS esterno più preciso (Bluetooth o USB, anche RTK al centimetro) " +
            "funziona già, tramite l'app del ricevitore o un'app come \"Bluetooth GNSS\" o \"Lefebure NTRIP Client\" impostata in " +
            "Impostazioni Android → Opzioni sviluppatore → \"Seleziona app di posizione fittizia\". Qui sopra comparirà \"GPS esterno\".",
            "Polaris uses Android's system location: a more precise external GPS receiver (Bluetooth or USB, even centimetre RTK) already works " +
            "through the receiver's app or an app such as \"Bluetooth GNSS\" or \"Lefebure NTRIP Client\" set in Android Settings → Developer options → " +
            "\"Select mock location app\". \"External GPS\" will then appear above."), color = pal.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 4.dp))

        SectionTitle("HUD")
        Choice(HudFlip.entries, p.hudFlip, { it.label }) { f -> up { it.copy(hudFlip = f) } }

        SectionTitle(tr("Off-road e mare", "Off-road & sea"))
        SliderRow(tr("Allarme fuori traccia oltre", "Off-track alarm beyond"), p.offTrackMeters.toFloat(), 20f..300f, 27, { "${it.toInt()} m" }) { v -> up { it.copy(offTrackMeters = v.toInt()) } }
        Toggle(tr("Velocità in nodi", "Speed in knots"), value = p.knots) { v -> up { it.copy(knots = v) } }
        Toggle(tr("Segnali nautici OpenSeaMap", "OpenSeaMap sea marks"), value = p.seamarks) { v -> up { it.copy(seamarks = v) } }

        SectionTitle(tr("Fonti dati", "Data sources"))
        Text(
            "Mappe © OpenStreetMap contributors, © CARTO, © Esri, © OpenTopoMap, © OpenSeaMap · " +
                "Percorsi Valhalla (FOSSGIS) · Ricerca Photon/Nominatim · Autovelox e limiti OSM/Overpass · " +
                "Meteo Open-Meteo · Prezzi carburante MIMIT · Traffico TomTom (opzionale)",
            color = pal.textDim, fontSize = 11.sp,
        )
        Text(tr("Avvisi e limiti sono indicativi: rispetta sempre la segnaletica.", "Alerts and limits are indicative: always follow road signs."),
            color = pal.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))
    }
}

/** Voce: scelta della voce (della lingua dell'app), velocità, musica abbassata, motori e pacchetti voce, prova. */
@Composable
private fun VoiceSettings(p: com.tachionx.polaris.data.Prefs, up: ((com.tachionx.polaris.data.Prefs) -> com.tachionx.polaris.data.Prefs) -> Unit) {
    val pal = LocalPal.current
    val ctx = androidx.compose.ui.platform.LocalContext.current
    var pick by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    val voices = remember(p.voiceEngine, p.english, tick) { com.tachionx.polaris.Core.voice.voices() }
    val engines = remember(p.voiceEngine, tick) { com.tachionx.polaris.Core.voice.engines() }
    // il motore può impiegare un attimo a caricare le voci
    androidx.compose.runtime.LaunchedEffect(p.voiceEngine) { kotlinx.coroutines.delay(1200); tick++ }
    val current = voices.firstOrNull { it.first == p.voiceName }?.second ?: tr("Automatica (migliore offline)", "Automatic (best offline)")
    val sample = tr("Tra 300 metri, svolta a destra in Via Roma.", "In 300 meters, turn right onto Main Street.")

    Row(Modifier.fillMaxWidth().clickable { pick = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(tr("Voce", "Voice"), color = pal.text, fontSize = 15.sp)
            Text(current + " · " + (if (p.english) "English" else "Italiano"), color = pal.textDim, fontSize = 12.sp)
        }
        Text(tr("Cambia", "Change"), color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
    }
    Text(tr("La voce parla nella lingua dell'app (vedi Lingua).", "The voice speaks the app language (see Language)."), color = pal.textDim, fontSize = 11.sp)
    Text(tr("Velocità della voce", "Voice speed"), color = pal.text, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
    Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        listOf(85 to tr("Lenta", "Slow"), 100 to tr("Normale", "Normal"), 115 to tr("Veloce", "Fast"), 130 to tr("Molto veloce", "Very fast")).forEach { (r, l) ->
            Pill(l, selected = p.voiceRate == r) { up { it.copy(voiceRate = r) } }
        }
    }
    Toggle(tr("Abbassa la musica mentre parla", "Lower music while speaking"), null, p.voiceDuck) { v -> up { it.copy(voiceDuck = v) } }
    if (engines.size > 1) {
        Text(tr("Motore voce", "Voice engine"), color = pal.text, fontSize = 15.sp, modifier = Modifier.padding(top = 10.dp))
        Row(Modifier.padding(top = 6.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Pill(tr("Predefinito", "Default"), selected = p.voiceEngine.isBlank()) { up { it.copy(voiceEngine = "", voiceName = "") } }
            engines.forEach { (pkg, label) -> Pill(label, selected = p.voiceEngine == pkg) { up { it.copy(voiceEngine = pkg, voiceName = "") } } }
        }
    }
    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        SecondaryBtn(tr("▶ Prova la voce", "▶ Test voice"), Modifier.weight(1f)) { com.tachionx.polaris.Core.voice.say(sample, force = true, priority = 1) }
        SecondaryBtn(tr("Scarica voci", "Get voices"), Modifier.weight(1f)) {
            runCatching { ctx.startActivity(android.content.Intent(android.speech.tts.TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) }
                .onFailure { runCatching { ctx.startActivity(android.content.Intent("com.android.settings.TTS_SETTINGS").addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } }
        }
    }
    Text(tr("Altre voci e pacchetti (anche di altri motori, es. Google, Samsung, RHVoice) si installano dal telefono: poi li trovi qui.",
        "More voices and packs (also other engines, e.g. Google, Samsung, RHVoice) are installed on the phone: then they show up here."),
        color = pal.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 6.dp))

    if (pick) androidx.compose.material3.AlertDialog(
        onDismissRequest = { pick = false },
        title = { Text(tr("Scegli la voce", "Choose voice")) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                val opts = listOf("" to tr("Automatica (migliore offline)", "Automatic (best offline)")) + voices
                opts.forEach { (name, label) ->
                    Row(Modifier.fillMaxWidth().clickable {
                        up { it.copy(voiceName = name) }
                        com.tachionx.polaris.Core.voice.configure(p.voiceEngine, name, p.voiceRate, p.voiceDuck)
                        com.tachionx.polaris.Core.voice.say(sample, force = true, priority = 1)
                    }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        androidx.compose.material3.RadioButton(selected = p.voiceName == name, onClick = null)
                        Text(label, modifier = Modifier.padding(start = 8.dp))
                    }
                }
                if (voices.isEmpty()) Text(tr("Nessuna voce installata per questa lingua: tocca \"Scarica voci\".", "No voice installed for this language: tap \"Get voices\"."), fontSize = 12.sp)
            }
        },
        confirmButton = { androidx.compose.material3.TextButton({ pick = false }) { Text("OK") } },
    )
}

/** Dati dell'auto elettrica: modello pronto oppure valori a mano, prese, margini di carica, fonti delle colonnine. */
@Composable
private fun EvSettings(p: Prefs, up: ((Prefs) -> Prefs) -> Unit) {
    val pal = LocalPal.current
    var pick by remember { mutableStateOf(false) }
    SectionTitle(tr("Auto elettrica", "Electric car"))
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable { pick = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(p.evModel.ifBlank { tr("Scegli il modello", "Choose the model") }, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(tr("Riempie da solo i dati qui sotto (valori indicativi: correggili con quelli della tua auto).",
                "Fills in the data below (indicative values: adjust them to your car)."), color = pal.textDim, fontSize = 12.sp)
        }
        Text("›", color = pal.accent, fontSize = 24.sp)
    }
    // i campi si riscrivono quando cambia il modello scelto
    androidx.compose.runtime.key(p.evModel) {
        Field(tr("Batteria utilizzabile (kWh)", "Usable battery (kWh)"), String.format(Locale.US, "%.1f", p.evKwh), true) { v ->
            v.replace(',', '.').toFloatOrNull()?.takeIf { it in 5f..250f }?.let { c -> up { it.copy(evKwh = c) } }
        }
        Field(tr("Consumo medio reale (kWh per 100 km)", "Real average consumption (kWh per 100 km)"), String.format(Locale.US, "%.1f", p.evWhKm / 10f), true) { v ->
            v.replace(',', '.').toFloatOrNull()?.takeIf { it in 6f..50f }?.let { c -> up { it.copy(evWhKm = (c * 10).toInt()) } }
        }
        Field(tr("Ricarica rapida massima (kW, 0 = non prevista)", "Max fast charging (kW, 0 = none)"), "${p.evDcKw}", true) { v ->
            v.replace(',', '.').toFloatOrNull()?.takeIf { it in 0f..400f }?.let { c -> up { it.copy(evDcKw = c.toInt()) } }
        }
        Field(tr("Ricarica lenta massima (kW)", "Max slow charging (kW)"), String.format(Locale.US, "%.1f", p.evAcKw), true) { v ->
            v.replace(',', '.').toFloatOrNull()?.takeIf { it in 1f..43f }?.let { c -> up { it.copy(evAcKw = c) } }
        }
    }
    Text(tr("Prese dell'auto", "Car plugs"), color = pal.text, fontSize = 15.sp, modifier = Modifier.padding(top = 8.dp))
    val plugs = com.tachionx.polaris.ev.Plug.parse(p.evPlugs)
    Row(Modifier.horizontalScroll(rememberScrollState()).padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        com.tachionx.polaris.ev.Plug.entries.forEach { pl ->
            Pill(pl.label + if (pl.dc) tr(" (rapida)", " (fast)") else tr(" (lenta)", " (slow)"), selected = pl in plugs) {
                val n = if (pl in plugs) plugs - pl else plugs + pl
                if (n.isNotEmpty()) up { it.copy(evPlugs = com.tachionx.polaris.ev.Plug.format(n)) }
            }
        }
    }
    Toggle(tr("Usa anche i Supercharger Tesla", "Also use Tesla Superchargers"),
        tr("Per le Tesla, e per le altre auto solo dove Tesla li ha aperti a tutti (da verificare nell'app Tesla).",
            "For Teslas, and for other cars only where Tesla opened them to everyone (check in the Tesla app)."), p.evTesla) { v -> up { it.copy(evTesla = v) } }
    SliderRow(tr("Non scendere sotto", "Never go below"), p.evMinPct.toFloat(), 5f..40f, 6, { "${it.toInt()}%" }) { v -> up { it.copy(evMinPct = v.toInt()) } }
    SliderRow(tr("Ricarica fino a", "Charge up to"), p.evMaxPct.toFloat(), 60f..100f, 7, { "${it.toInt()}%" }) { v -> up { it.copy(evMaxPct = v.toInt()) } }
    Field(tr("Prezzo medio della ricarica (€/kWh)", "Average charging price (€/kWh)"), String.format(Locale.US, "%.2f", p.evPrice), true) { v ->
        v.replace(',', '.').toFloatOrNull()?.takeIf { it in 0f..3f }?.let { c -> up { it.copy(evPrice = c) } }
    }
    Field(tr("Chiave Open Charge Map (facoltativa)", "Open Charge Map key (optional)"), p.ocmKey) { v -> up { it.copy(ocmKey = v.trim()) } }
    Text(tr("Senza chiave le colonnine vengono da OpenStreetMap. Con la chiave gratuita di openchargemap.org si aggiungono potenze e prese più complete. " +
        "I posti liberi in tempo reale compaiono solo con la chiave TomTom (sezione \"Traffico in tempo reale\") e dove TomTom li conosce.",
        "Without a key, chargers come from OpenStreetMap. The free openchargemap.org key adds more complete power and plug data. " +
        "Live free connectors appear only with the TomTom key (\"Live traffic\" section) and where TomTom knows them."), color = pal.textDim, fontSize = 11.sp)
    if (pick) androidx.compose.material3.AlertDialog(
        onDismissRequest = { pick = false },
        title = { Text(tr("Modello", "Model")) },
        text = {
            androidx.compose.foundation.lazy.LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(com.tachionx.polaris.ev.EvModels.all.size) { i ->
                    val m = com.tachionx.polaris.ev.EvModels.all[i]
                    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { up { m.apply(it) }; pick = false }.padding(vertical = 8.dp, horizontal = 4.dp)) {
                        Text(m.name, color = if (m.name == p.evModel) pal.accent else pal.text, fontSize = 15.sp)
                        Text(String.format(Locale.ITALY, "%.0f kWh · %.1f kWh/100 km · ", m.kwh, m.whKm / 10f) + (if (m.dcKw > 0) "${m.dcKw} kW" else tr("solo lenta", "slow only")) +
                            " · " + com.tachionx.polaris.ev.Plug.parse(m.plugs).joinToString("+") { it.label }, color = pal.textDim, fontSize = 12.sp)
                    }
                }
            }
        },
        confirmButton = { androidx.compose.material3.TextButton({ pick = false }) { Text(tr("Chiudi", "Close")) } },
    )
}
