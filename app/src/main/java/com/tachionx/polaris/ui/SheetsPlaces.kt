package com.tachionx.polaris.ui

import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.foundation.verticalScroll
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.tachionx.polaris.Core
import com.tachionx.polaris.data.MapLayer
import com.tachionx.polaris.data.tr
import com.tachionx.polaris.net.Overpass
import com.tachionx.polaris.net.Place
import com.tachionx.polaris.util.Geo

@Composable
fun PrimaryBtn(text: String, modifier: Modifier = Modifier, color: Color? = null, onClick: () -> Unit) {
    val pal = LocalPal.current
    Button(
        onClick = onClick, modifier = modifier.testTag("btn:$text"), shape = RoundedCornerShape(16.dp),
        colors = ButtonDefaults.buttonColors(containerColor = color ?: pal.accent, contentColor = if (color != null) Color.White else pal.onAccent),
    ) { Text(text, fontWeight = FontWeight.SemiBold, fontSize = 15.sp, modifier = Modifier.padding(vertical = 4.dp)) }
}

@Composable
fun SecondaryBtn(text: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val pal = LocalPal.current
    // margini interni ridotti e testo mai spezzato: le etichette restano intere anche con 3–4 pulsanti in riga
    OutlinedButton(onClick = onClick, modifier = modifier.testTag("btn:$text"), shape = RoundedCornerShape(16.dp),
        contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 10.dp, vertical = 8.dp)) {
        Text(text, color = pal.text, fontSize = 14.sp, maxLines = 1, softWrap = false, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
    }
}

@Composable
fun PlaceRow(p: Place, from: com.tachionx.polaris.util.LL?, onClick: () -> Unit) {
    val pal = LocalPal.current
    val cat = Overpass.categories.firstOrNull { it.id == p.kind }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).clickable(onClick = onClick).padding(vertical = 10.dp, horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(38.dp).clip(CircleShape).background(pal.surfaceLo), contentAlignment = Alignment.Center) {
            Text(cat?.emoji ?: "📍", fontSize = 17.sp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(p.title, color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (p.detail.isNotBlank()) Text(p.detail, color = pal.textDim, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (from != null) Text(Geo.formatDist(Geo.dist(from, p.ll)), color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(start = 8.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SearchSheet(vm: MainVm) {
    val pal = LocalPal.current
    val q by vm.query.collectAsState()
    val res by vm.results.collectAsState()
    val busy by vm.searching.collectAsState()
    val target by vm.searchFor.collectAsState()
    val fr = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { fr.requestFocus() } }
    val dictate = rememberVoiceInput(tr("Di' l'indirizzo o il luogo", "Say the address or place")) { alts -> vm.voiceSearch(alts, target, auto = false) }
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
        when (target) {
            SearchFor.ORIGIN -> Text(tr("Da dove parti?", "Where do you start from?"), color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
            SearchFor.STOP -> Text(tr("Aggiungi una tappa", "Add a stop"), color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
            SearchFor.DEST -> {}
        }
        if (target == SearchFor.ORIGIN) {
            // La mia posizione: sempre la prima scelta per la partenza
            Row(
                Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(16.dp)).background(pal.accent)
                    .clickable { vm.originMyPosition() }.padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("📍", fontSize = 20.sp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text(tr("La mia posizione", "My location"), color = pal.onAccent, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                    Text(tr("GPS in tempo reale", "Live GPS"), color = pal.onAccent.copy(alpha = 0.8f), fontSize = 12.sp)
                }
            }
            Pill(tr("Scegli sulla mappa", "Pick on map"), emoji = "🎯", modifier = Modifier.padding(bottom = 10.dp)) { vm.startPick(PickTarget.ORIGIN) }
        }
        OutlinedTextField(
            value = q, onValueChange = vm::onQuery, singleLine = true,
            modifier = Modifier.fillMaxWidth().focusRequester(fr),
            placeholder = { Text(when (target) {
                SearchFor.ORIGIN -> tr("…oppure cerca l'indirizzo di partenza", "…or search the start address")
                SearchFor.STOP -> tr("Indirizzo o luogo della tappa", "Stop address or place")
                SearchFor.DEST -> tr("Indirizzo, luogo, attività, coordinate…", "Address, place, business, coordinates…")
            }) },
            leadingIcon = { Icon(Icons.Filled.Search, null) },
            trailingIcon = {
                androidx.compose.foundation.layout.Row(verticalAlignment = Alignment.CenterVertically) {
                    if (busy) CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp)
                    if (q.isNotEmpty()) Icon(Icons.Filled.Close, null, Modifier.clickable { vm.onQuery("") }.padding(horizontal = 6.dp))
                    MicIcon(pal.accent, modifier = Modifier.padding(end = 6.dp)) { dictate() }
                }
            },
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            keyboardActions = KeyboardActions(onSearch = { res.firstOrNull()?.let { vm.onSearchResult(it) } }),
            shape = RoundedCornerShape(18.dp),
        )
        // I miei luoghi: sempre a portata per destinazione, partenza e tappa
        val mine by com.tachionx.polaris.data.MyPlaces.all.collectAsState()
        if (q.length < 2 && mine.isNotEmpty()) {
            SectionTitle(tr("I miei luoghi", "My places"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                mine.forEach { m -> Pill(m.label, emoji = m.emoji) { vm.onSearchResult(m.toPlace()) } }
            }
        }
        if (q.length < 2 && target == SearchFor.STOP) {
            Pill(tr("Scegli sulla mappa", "Pick on map"), emoji = "🎯", modifier = Modifier.padding(top = 10.dp)) { vm.startPick(PickTarget.STOP) }
        } else if (q.length < 2 && target == SearchFor.DEST) {
            SectionTitle(tr("Rapidi", "Quick"))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
                Pill(tr("Scegli sulla mappa", "Pick on map"), emoji = "🎯") { vm.startPick(PickTarget.DEST) }
                vm.parking()?.let { Pill(tr("Torna al veicolo", "Back to vehicle"), emoji = "🅿️") { vm.backToParking() } }
                Pill(tr("Itinerari salvati", "Saved itineraries"), emoji = "🗺️") { vm.open(Sheet.TRACKS) }
                if (mine.isEmpty()) Pill(tr("I miei luoghi", "My places"), emoji = "⭐") { vm.open(Sheet.MYPLACES) }
            }
            SectionTitle(tr("Cerca vicino", "Nearby"))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Overpass.categories.forEach { c -> Pill(c.label, emoji = c.emoji) { vm.searchCategory(c) } }
            }
        }
        if (q.length >= 2) {
            LazyColumn(Modifier.heightIn(max = 520.dp).padding(top = 8.dp)) {
                // Categoria scritta a parole ("officine", "panettiere", "gas station"…): stessa ricerca delle categorie pronte
                val typedCat = if (target == SearchFor.DEST) com.tachionx.polaris.net.PoiDictionary.match(q) else null
                if (typedCat != null) item {
                    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp).clip(RoundedCornerShape(14.dp)).background(pal.accent.copy(alpha = 0.13f))
                        .clickable { vm.searchTyped(typedCat) }.padding(horizontal = 12.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(typedCat.emoji, fontSize = 20.sp)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(typedCat.label + tr(" vicino a te", " near you"), color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                            Text(tr("Elenco con distanze e luoghi sulla mappa", "List with distances and places on the map"), color = pal.textDim, fontSize = 12.sp)
                        }
                        Text("›", color = pal.accent, fontSize = 22.sp)
                    }
                }
                val myHits = com.tachionx.polaris.data.MyPlaces.match(q)
                items(myHits) { m -> PlaceRow(Place("${m.emoji} ${m.label}", m.address, m.ll, "myplace"), vm.myLL) { vm.onSearchResult(m.toPlace()) } }
                items(res) { p -> PlaceRow(p, vm.myLL) { vm.onSearchResult(p) } }
                // Qualsiasi altra parola: cerca tra i nomi dei luoghi vicini (negozi, studi, locali…)
                if (target == SearchFor.DEST && q.trim().length >= 3 && q.none { it.isDigit() } && !busy) item {
                    val free = remember(q) { com.tachionx.polaris.net.PoiDictionary.byName(q) }
                    if (free != null) Text("🔎 " + tr("Cerca «${q.trim()}» tra i luoghi vicini e mostrali sulla mappa", "Search “${q.trim()}” among nearby places and show them on the map"),
                        color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
                        modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).clickable { vm.searchTyped(free) }.padding(horizontal = 8.dp, vertical = 12.dp))
                }
                if (res.isEmpty() && myHits.isEmpty() && typedCat == null && !busy && q.length >= 2) item { Text(tr("Nessun risultato", "No results"), color = pal.textDim, modifier = Modifier.padding(16.dp)) }
            }
        }
    }
}

@Composable
fun PlaceSheet(vm: MainVm) {
    val pal = LocalPal.current
    val ctx = LocalContext.current
    val p by vm.selected.collectAsState()
    val nav by Core.nav.state.collectAsState()
    val place = p ?: return
    val mineAll by com.tachionx.polaris.data.MyPlaces.all.collectAsState()
    val saved = remember(mineAll, place.ll) { com.tachionx.polaris.data.MyPlaces.at(place.ll) }
    var saving by remember { mutableStateOf(false) }
    if (saving) SaveMyPlaceDialog(place, saved) { saving = false }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 20.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text((saved?.let { it.emoji + " " } ?: "") + place.title, color = pal.text, fontSize = 21.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            // salva tra i miei luoghi (stella piena = già salvato: tocca per modificare)
            Text(if (saved != null) "★" else "☆", color = pal.accent, fontSize = 28.sp,
                modifier = Modifier.clip(RoundedCornerShape(12.dp)).clickable { saving = true }.testTag("btn:star").padding(horizontal = 8.dp))
        }
        if (saved != null && saved.label != place.title) Text(tr("Salvato come ", "Saved as ") + saved.label, color = pal.accent, fontSize = 13.sp)
        if (place.detail.isNotBlank()) Text(place.detail, color = pal.textDim, fontSize = 14.sp)
        val fix by Core.location.fix.collectAsState()
        val heading by Core.compass.heading.collectAsState()
        fix?.let { f ->
            val d = Geo.dist(f.ll, place.ll)
            val brg = Geo.bearing(f.ll, place.ll)
            Row(Modifier.padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                // Freccia che indica dove si trova il luogo rispetto a dove punta il telefono
                val rel = (brg - (heading ?: f.bearing ?: 0f).toDouble()).toFloat()
                Text("➤", color = pal.accent, fontSize = 22.sp, modifier = Modifier.rotate(rel - 90f))
                Spacer(Modifier.width(10.dp))
                Text(
                    Geo.formatDist(d) + tr(" in linea d'aria · direzione ", " as the crow flies · heading ") + "${Geo.cardinal(brg)} ${brg.toInt()}°",
                    color = pal.textDim, fontSize = 13.sp,
                )
            }
        }
        if (place.kind == "myparking") {
            vm.parkingTime.value?.let { t -> Text(tr("Salvato alle ", "Saved at ") + Geo.formatClock(t), color = pal.textDim, fontSize = 12.sp) }
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PrimaryBtn(tr("Portami a piedi", "Walk me there"), Modifier.weight(1f)) { vm.backToParking() }
                SecondaryBtn(tr("Naviga", "Navigate"), Modifier.weight(0.7f)) { vm.navigateTo(place) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                SecondaryBtn(tr("Qui (GPS)", "Here (GPS)"), Modifier.weight(1f)) { vm.saveParking(); vm.showParking() }
                SecondaryBtn("🎯 " + tr("Sposta", "Move"), Modifier.weight(1f)) { vm.startPick(PickTarget.PARKING, place.ll) }
                SecondaryBtn(tr("Rimuovi", "Remove"), Modifier.weight(1f)) { vm.clearParking() }
            }
            Text(tr("Il puntatore sulla mappa ruota con la bussola: segui la freccia anche senza avviare un percorso.",
                "The map pointer turns with the compass: follow the arrow even without starting a route."),
                color = pal.textDim, fontSize = 11.sp, modifier = Modifier.padding(top = 10.dp))
            return@Column
        }
        if (place.kind == "charge") EvPlaceExtras(vm, place)
        place.tags["phone"]?.let { ph -> Text("📞 $ph", color = pal.accent, fontSize = 14.sp, modifier = Modifier.padding(top = 6.dp).clickable { Actions.dial(ctx, ph) }) }
        place.tags["website"]?.let { Text("🌐 $it", color = pal.textDim, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
        Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PrimaryBtn(if (nav.active) tr("Vai ora (prossima tappa)", "Go now (next stop)") else tr("Naviga", "Navigate"), Modifier.weight(1f)) { vm.navigateTo(place) }
            SecondaryBtn(tr("+ Tappa", "+ Stop"), Modifier.weight(0.7f)) { vm.addDestination(place) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!nav.active) SecondaryBtn(tr("Parti da…", "Start from…"), Modifier.weight(1f)) { vm.chooseOriginFor(place) }
            SecondaryBtn(tr("Condividi", "Share"), Modifier.weight(1f)) { vm.openShare(place) }
            SecondaryBtn(tr("Coordinate", "Coords"), Modifier.weight(1f)) { Actions.copy(ctx, place.ll.toString()) }
        }
        if (!nav.active) Text(
            tr("Usa questo punto come partenza", "Use this point as start"),
            color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 10.dp).clip(RoundedCornerShape(8.dp)).clickable { vm.close(); vm.setOrigin(place) }.padding(6.dp),
        )
        // stelle e recensioni sono dati di Google: un tocco le apre in Google Maps su questo luogo
        if (place.kind != "pin" && place.name.isNotBlank()) Text("★ " + tr("Recensioni e foto su Google Maps", "Reviews and photos on Google Maps"),
            color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Medium,
            modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).clickable { Actions.openReviews(ctx, place.name, place.ll) }.padding(6.dp))
        Text("📷 " + tr("Segnala un autovelox in questo punto", "Report a speed camera at this point"),
            color = pal.textDim, fontSize = 13.sp,
            modifier = Modifier.padding(top = 4.dp).clip(RoundedCornerShape(8.dp)).clickable { vm.reportCamera(place.ll); vm.close() }.padding(6.dp))
        if (place.kind == "pin") Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn("🎯 " + tr("Regola punto", "Adjust point"), Modifier.weight(1f)) { vm.startPick(PickTarget.PIN, place.ll) }
            SecondaryBtn("🅿️ " + tr("Parcheggio qui", "Park here"), Modifier.weight(1f)) { vm.saveParking(place.ll); vm.close() }
        }
    }
}

@Composable
fun PoisSheet(vm: MainVm) {
    val pal = LocalPal.current
    val cat by vm.poiCategory.collectAsState()
    val list by vm.pois.collectAsState()
    val loading by vm.poiLoading.collectAsState()
    val failed by vm.poiError.collectAsState()
    val nav by Core.nav.state.collectAsState()
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${cat?.emoji ?: ""} ${cat?.label ?: ""}", color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (loading) CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
        }
        Text(if (nav.active) tr("Lungo il percorso (prossimi 60 km), distanze da te", "Along the route (next 60 km), distances from you") else tr("Dal più vicino a te · con \"Cerca qui\" sulla mappa cerchi in un'altra zona", "Nearest first · use \"Search here\" on the map for another area"), color = pal.textDim, fontSize = 12.sp)
        if (cat?.id == "charge") EvFilterRow(vm)
        if (cat?.id == "parking") {
            val pf by vm.parkFilter.collectAsState()
            Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Pill(tr("Tutti", "All"), selected = pf == "all") { vm.setParkFilter("all") }
                Pill(tr("Gratuiti", "Free"), emoji = "🟢", selected = pf == "free") { vm.setParkFilter("free") }
                Pill(tr("A pagamento", "Paid"), emoji = "💶", selected = pf == "paid") { vm.setParkFilter("paid") }
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn(tr("Chiudi ricerca", "Close search"), Modifier.weight(1f)) { vm.clearPois(); vm.close() }
            PrimaryBtn(tr("Vedi sulla mappa", "Show on map"), Modifier.weight(1f)) { vm.close() }
        }
        LazyColumn(Modifier.heightIn(max = 480.dp).padding(top = 6.dp)) {
            items(list) { p ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.weight(1f)) { PlaceRow(p, vm.myLL) { if (nav.active) vm.addDestination(p) else vm.showPlace(p) } }
                    // in viaggio il tocco sulla riga aggiunge la tappa; 🗺 la mostra prima sulla mappa
                    if (nav.active) Text("🗺", fontSize = 18.sp, modifier = Modifier.clip(RoundedCornerShape(10.dp)).clickable { vm.showPlace(p) }.padding(10.dp))
                }
            }
            if (failed && !loading) item {
                Column {
                    Text(tr("Il servizio di ricerca non risponde in questo momento.", "The search service isn't responding right now."), color = pal.textDim, modifier = Modifier.padding(12.dp))
                    PrimaryBtn(tr("Riprova", "Retry"), Modifier.padding(horizontal = 12.dp)) { vm.retryPois() }
                }
            }
            else if (list.isEmpty() && !loading) item { Text(tr("Niente trovato in questa zona. Sposta la mappa e usa \"Cerca qui\".", "Nothing found in this area. Move the map and use \"Search here\"."), color = pal.textDim, modifier = Modifier.padding(16.dp)) }
        }
        if (nav.active && list.isNotEmpty()) Text(tr("Tocca un luogo per aggiungerlo come tappa, 🗺 per vederlo prima sulla mappa.", "Tap a place to add it as a stop, 🗺 to see it on the map first."),
            color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 4.dp))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun AddStopSheet(vm: MainVm) {
    val pal = LocalPal.current
    val q by vm.query.collectAsState()
    val res by vm.results.collectAsState()
    val nav by com.tachionx.polaris.Core.nav.state.collectAsState()
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 18.dp)) {
        Text(tr("Aggiungi una tappa", "Add a stop"), color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        // tappe del viaggio in corso: si tolgono con ✕ (la destinazione finale resta)
        val left = if (nav.active) nav.stops.drop(nav.legIndex) else emptyList()
        if (left.size > 1) {
            Spacer(Modifier.size(8.dp))
            left.forEachIndexed { i, st ->
                Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (i == left.lastIndex) "🏁" else "${i + 1}", color = pal.accent, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.width(26.dp))
                    Text(st.name, color = pal.text, fontSize = 14.sp, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    if (i < left.lastIndex) Text("✕", color = pal.textDim, fontSize = 16.sp,
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).clickable { com.tachionx.polaris.Core.nav.removeStop(i) }.padding(horizontal = 10.dp, vertical = 4.dp))
                }
            }
        }
        Text(tr("Cerco lungo il percorso, poi ricalcolo", "Searching along the route, then rerouting"), color = pal.textDim, fontSize = 12.sp)
        Spacer(Modifier.size(10.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf("fuel", "charge", "cafe", "food", "super", "mall", "parking", "toilet", "pharmacy", "hospital", "church", "hotel", "sight", "repair", "atm").forEach { id ->
                Overpass.categories.firstOrNull { it.id == id }?.let { c -> Pill(c.label, emoji = c.emoji) { vm.searchCategory(c) } }
            }
        }
        val dictate = rememberVoiceInput(tr("Di' la tappa", "Say the stop")) { alts -> vm.voiceSearch(alts, SearchFor.STOP, auto = false) }
        OutlinedTextField(
            value = q, onValueChange = vm::onQuery, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
            placeholder = { Text(tr("…oppure cerca o detta un indirizzo", "…or search or dictate an address")) }, shape = RoundedCornerShape(18.dp),
            trailingIcon = { MicIcon(pal.accent, modifier = Modifier.padding(end = 6.dp)) { dictate() } },
        )
        LazyColumn(Modifier.heightIn(max = 300.dp)) { items(res) { p -> PlaceRow(p, vm.myLL) { vm.addDestination(p); vm.onQuery("") } } }
    }
}

@Composable
fun LayersSheet(vm: MainVm) {
    val pal = LocalPal.current
    val p by vm.settings.state.collectAsState()
    Column(Modifier.padding(horizontal = 18.dp).padding(bottom = 22.dp)) {
        Text(tr("Mappa", "Map"), color = pal.text, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        SectionTitle(tr("Tipo", "Type"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            MapLayer.entries.forEach { l ->
                Pill(l.label, selected = p.layer == l, emoji = when (l) { MapLayer.STREET -> "🛣️"; MapLayer.SATELLITE -> "🛰️"; MapLayer.HYBRID -> "🗺️"; MapLayer.TRAILS -> "🥾"; MapLayer.TOPO -> "⛰️" }) {
                    vm.settings.update { it.copy(layer = l) }
                }
            }
        }
        SectionTitle(tr("Sovrapposizioni", "Overlays"))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.horizontalScroll(rememberScrollState())) {
            Pill(tr("Luoghi", "Places"), selected = p.autoPois, emoji = "🍴") { vm.settings.update { it.copy(autoPois = !it.autoPois) } }
            Pill(tr("Catasto", "Cadastre"), selected = p.cadastre, emoji = "📐") { vm.settings.update { it.copy(cadastre = !it.cadastre) } }
            Pill(tr("Autovelox", "Speed cameras"), selected = p.cameraAlerts, emoji = "📷") { vm.settings.update { it.copy(cameraAlerts = !it.cameraAlerts) } }
            Pill(tr("Segnali nautici", "Sea marks"), selected = p.seamarks, emoji = "⚓") { vm.settings.update { it.copy(seamarks = !it.seamarks) } }
            Pill(tr("Vista 3D", "3D view"), selected = p.tilt3d, emoji = "🧭") { vm.settings.update { it.copy(tilt3d = !it.tilt3d) } }
        }
        CadastreControls(vm)
        SectionTitle(tr("Offline", "Offline"))
        SecondaryBtn(tr("Mappe offline…", "Offline maps…"), Modifier.fillMaxWidth()) { vm.offline.refresh(); vm.open(Sheet.OFFLINE) }
    }
}

@Composable
fun SosSheet(vm: MainVm, ctx: Context = LocalContext.current) {
    val pal = LocalPal.current
    val p by vm.settings.state.collectAsState()
    val fix by Core.location.fix.collectAsState()
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
        Text("SOS", color = pal.danger, fontSize = 28.sp, fontWeight = FontWeight.Black)
        Text(tr("Usa solo in caso di reale necessità.", "Use only in a real emergency."), color = pal.textDim, fontSize = 13.sp)
        fix?.let {
            Panel(Modifier.fillMaxWidth().padding(top = 12.dp)) {
                Text(Geo.dms(it.ll), color = pal.text, fontSize = 15.sp, fontWeight = FontWeight.Medium)
                Text(it.ll.toString() + "  ±${it.accuracy.toInt()} m", color = pal.textDim, fontSize = 12.sp)
                Core.where.value?.municipality?.let { m -> Text(m, color = pal.textDim, fontSize = 12.sp) }
            }
        }
        PrimaryBtn(tr("Chiama ${p.emergencyNumber}", "Call ${p.emergencyNumber}"), Modifier.fillMaxWidth().padding(top = 14.dp), color = pal.danger) { Actions.dial(ctx, p.emergencyNumber) }
        val n = Actions.contacts().size
        PrimaryBtn(
            if (n > 0) tr("Invia posizione ai $n contatti SOS", "Send location to $n SOS contacts") else tr("Invia posizione (scegli app)", "Send location (choose app)"),
            Modifier.fillMaxWidth().padding(top = 8.dp), color = Color(0xFFB4532A),
        ) { Actions.sosMessage(ctx, auto = false) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            SecondaryBtn("WhatsApp", Modifier.weight(1f)) { Actions.whatsappPosition(ctx) }
            SecondaryBtn(tr("Email / altro", "Email / other"), Modifier.weight(1f)) { Actions.sharePosition(ctx) }
        }
        if (n == 0) Text(
            tr("Aggiungi i contatti di emergenza nelle Impostazioni › Sicurezza.", "Add emergency contacts in Settings › Safety."),
            color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 10.dp),
        )
    }
}

/** Salva un luogo tra i miei luoghi con un'etichetta (Casa, Lavoro… o personale) e un'icona. */
@Composable
fun SaveMyPlaceDialog(place: Place, existing: com.tachionx.polaris.data.MyPlace?, onClose: () -> Unit) {
    val pal = LocalPal.current
    var label by remember { mutableStateOf(existing?.label ?: "") }
    var emoji by remember { mutableStateOf(existing?.emoji ?: "⭐") }
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onClose,
        title = { Text(if (existing != null) tr("Modifica luogo", "Edit place") else tr("Salva nei miei luoghi", "Save to my places")) },
        text = {
            Column {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.tachionx.polaris.data.MyPlaces.presets.forEach { (e, it, en) ->
                        val l = tr(it, en)
                        Pill(l, selected = label == l, emoji = e) { label = l; emoji = e }
                    }
                }
                OutlinedTextField(label, { label = it.take(40) }, singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    label = { Text(tr("Etichetta (es. Casa Lucca)", "Label (e.g. Beach house)")) })
                Row(Modifier.padding(top = 10.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    com.tachionx.polaris.data.MyPlaces.emojis.forEach { e ->
                        Text(e, fontSize = 24.sp, modifier = Modifier.clip(RoundedCornerShape(10.dp))
                            .background(if (e == emoji) pal.accent.copy(alpha = 0.25f) else androidx.compose.ui.graphics.Color.Transparent)
                            .clickable { emoji = e }.padding(6.dp))
                    }
                }
                Text(place.detail.ifBlank { place.title }, color = pal.textDim, fontSize = 12.sp, modifier = Modifier.padding(top = 8.dp), maxLines = 2)
            }
        },
        confirmButton = {
            androidx.compose.material3.TextButton({
                val addr = listOf(place.title, place.detail).filter { it.isNotBlank() && it != label }.distinct().joinToString(", ")
                com.tachionx.polaris.data.MyPlaces.put(label.ifBlank { place.title }, emoji, place.ll, addr, existing?.id)
                Core.toast(tr("Salvato: ", "Saved: ") + label.ifBlank { place.title })
                onClose()
            }) { Text(tr("Salva", "Save")) }
        },
        dismissButton = {
            Row {
                if (existing != null) androidx.compose.material3.TextButton({ com.tachionx.polaris.data.MyPlaces.remove(existing.id); onClose() }) {
                    Text(tr("Rimuovi", "Remove"), color = pal.danger)
                }
                androidx.compose.material3.TextButton(onClose) { Text(tr("Annulla", "Cancel")) }
            }
        },
    )
}

/** I miei luoghi: elenco con Vai, Parti da qui, Modifica; aggiunta della posizione attuale. */
@Composable
fun MyPlacesSheet(vm: MainVm) {
    val pal = LocalPal.current
    val list by com.tachionx.polaris.data.MyPlaces.all.collectAsState()
    val nav by Core.nav.state.collectAsState()
    var edit by remember { mutableStateOf<com.tachionx.polaris.data.MyPlace?>(null) }
    var addHere by remember { mutableStateOf<Place?>(null) }
    edit?.let { m -> SaveMyPlaceDialog(m.toPlace().copy(name = m.label, detail = m.address), m) { edit = null } }
    addHere?.let { pl -> SaveMyPlaceDialog(pl, null) { addHere = null } }
    Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 22.dp).verticalScroll(rememberScrollState())) {
        Text(tr("I miei luoghi", "My places"), color = pal.text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)
        Text(tr("Usali come destinazione, partenza o tappa, anche a voce (\"portami a casa\").", "Use them as destination, start or stop, also by voice (\"take me home\")."),
            color = pal.textDim, fontSize = 12.sp)
        if (list.isEmpty()) Text(tr("Nessun luogo salvato. Apri un luogo (ricerca o tocco sulla mappa) e tocca ☆, oppure salva dove sei ora.",
            "No saved places. Open a place (search or tap the map) and tap ☆, or save where you are now."), color = pal.textDim, fontSize = 13.sp, modifier = Modifier.padding(top = 12.dp))
        list.forEach { m ->
            Column(Modifier.padding(top = 10.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(pal.surfaceLo).padding(12.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(m.emoji, fontSize = 22.sp)
                    Spacer(Modifier.width(10.dp))
                    Column(Modifier.weight(1f)) {
                        Text(m.label, color = pal.text, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
                        val d = vm.myLL?.let { " · " + Geo.formatDist(Geo.dist(it, m.ll)) } ?: ""
                        Text(m.address.ifBlank { m.ll.toString() } + d, color = pal.textDim, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Row(Modifier.padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text(if (nav.active) tr("Tappa", "Stop") else tr("Vai", "Go"), color = pal.accent, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { vm.close(); if (nav.active) vm.addDestination(m.toPlace()) else vm.navigateTo(m.toPlace()) })
                    if (!nav.active) Text(tr("Parti da qui", "Start here"), color = pal.accent, fontSize = 14.sp, modifier = Modifier.clickable { vm.close(); vm.setOrigin(m.toPlace()) })
                    Text(tr("Mappa", "Map"), color = pal.accent, fontSize = 14.sp, modifier = Modifier.clickable { vm.showPlace(m.toPlace()) })
                    Spacer(Modifier.weight(1f))
                    Text(tr("Modifica", "Edit"), color = pal.textDim, fontSize = 14.sp, modifier = Modifier.clickable { edit = m })
                }
            }
        }
        SecondaryBtn(tr("⭐ Salva dove sono ora", "⭐ Save where I am"), Modifier.fillMaxWidth().padding(top = 14.dp)) {
            val ll = vm.myLL
            if (ll == null) Core.toast(tr("Posizione GPS non ancora disponibile", "GPS position not available yet"))
            else {
                val w = Core.where.value
                addHere = Place(listOfNotNull(w?.road, w?.municipality).joinToString(", ").ifBlank { tr("Posizione", "Position") }, w?.municipality ?: "", ll, "pin")
            }
        }
    }
}
