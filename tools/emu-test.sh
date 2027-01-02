#!/bin/bash
# Prova su emulatore: installa, simula GPS, usa i pulsanti veri, scatta screenshot, raccoglie crash.
set -x
OUT=shots; mkdir -p $OUT
PKG=com.tachionx.polaris
adb wait-for-device
for k in $(seq 1 30); do adb shell pm path android >/dev/null 2>&1 && break; sleep 5; done
sleep 20
for k in 1 2 3 4 5 6; do adb install -r app/build/outputs/apk/debug/app-debug.apk && break; sleep 15; done
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p || true; done
adb shell cmd location set-location-enabled true || true
adb logcat -c
adb shell settings put global hide_error_dialogs 1 || true
fix() { adb emu geo fix $2 $1 ${3:-240} < /dev/null; }
dump() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml; }
dismissAnr() {
  for k in 1 2 3; do
    local d; d=$(dump)
    echo "$d" | grep -q "isn't responding" || return 0
    local w; w=$(echo "$d" | tr '>' '\n' | grep -F 'text="Wait"' | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -1 | grep -o '[0-9]*' | tr '\n' ' ')
    [ -n "$w" ] && { set -- $w; adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); adb shell log -t POLTEST "ANR dismissed"; sleep 2; }
  done
}
tapText() {
  dismissAnr
  local d; d=$(dump | tr '>' '\n')
  local b; b=$(echo "$d" | grep -F "resource-id=\"btn:$1" | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -1 | grep -o '[0-9]*' | tr '\n' ' ')
  [ -z "$b" ] && b=$(echo "$d" | grep -F "text=\"$1" | grep -v 'bounds="\[0,0\]\[0,0\]"' | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -1 | grep -o '[0-9]*' | tr '\n' ' ')
  if [ -z "$b" ]; then echo "NON TROVATO: $1"; adb shell log -t POLTEST "MISSING $1"; return 1; fi
  set -- $b; adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); adb shell log -t POLTEST "TAP $1 ok"
}
shot() { dismissAnr; adb shell log -t POLTEST "SHOT $1"; sleep 1; adb exec-out screencap -p > $OUT/$1.png; }
deep() { adb shell am start -a android.intent.action.VIEW -d "$1" $PKG < /dev/null; }
CX=540

fix 45.0703 7.6869
adb shell am start -n $PKG/.MainActivity
sleep 25; fix 45.0705 7.6870; sleep 8
shot 01_map
land() { adb shell settings put system accelerometer_rotation 0 < /dev/null; adb shell settings put system user_rotation 1 < /dev/null; sleep 5; }
port() { adb shell settings put system user_rotation 0 < /dev/null; sleep 5; }
# misure, catasto, particella, guida a un punto (particella nota: Alcamo, foglio 31 n. 329, 2.128 m²)
survey_test() {
  deep "polaris://measure?close=1\&pts=45.0705000,7.6870000\;45.0713998,7.6870000\;45.0713998,7.6882698\;45.0705000,7.6882698"; sleep 6
  shot S1_measure_area
  deep "polaris://stake?i=2"; sleep 6
  shot S2_stake_from_drawing
  deep "polaris://precise"; sleep 14
  shot S3_stake_precise
  deep "polaris://stakenext"; sleep 4
  land; shot S4_stake_land; port
  deep "polaris://stakeend"; sleep 2
  shot S5_back_to_drawing
  deep "polaris://planexit"; sleep 2
  fix 38.00040 12.99940; sleep 4
  deep "polaris://cadastre?on=1\&ll=38.0000,13.0000\&z=17.2\&layer=SATELLITE"; sleep 25
  shot S6_cadastre_satellite
  deep "polaris://cadastre?on=1\&ll=38.0000,13.0000\&z=17.2\&layer=STREET\&op=100"; sleep 20
  shot S7_cadastre_street
  adb shell input tap 540 1000 < /dev/null; sleep 14
  shot S8_parcel
  tapText "Raggiungi i vertici"; sleep 8
  shot S9_parcel_stake
  deep "polaris://stakeend"; sleep 2
  tapText "Disegna"; sleep 6
  shot S10_parcel_drawing
  deep "polaris://planexit"; sleep 2
  deep "polaris://cadastre?on=1\&ll=38.0000,13.0000\&z=12.5"; sleep 8
  shot S11_cadastre_far
  deep "polaris://sheet?name=LAYERS"; sleep 3
  shot S12_layers
  adb shell input keyevent 4 < /dev/null; sleep 2
  deep "polaris://cadastre?on=0\&ll=45.0705,7.6870\&z=15.5\&layer=STREET\&op=85"; sleep 3
  fix 45.0705 7.6870; sleep 5
  shot S13_clean
}
# satellite + sentieri: collina di Torino (sentieri e sterrate), poi una zona con strade
trails_test() {
  deep "polaris://cadastre?on=0\&ll=45.0345,7.7275\&z=15.6\&layer=TRAILS"; sleep 25
  shot X1_trails_hill
  deep "polaris://cadastre?on=0\&ll=45.0345,7.7275\&z=17.2\&layer=TRAILS"; sleep 12
  shot X2_trails_close
  deep "polaris://cadastre?on=0\&ll=45.0345,7.7275\&z=13.2\&layer=TRAILS"; sleep 12
  shot X3_trails_far
  deep "polaris://cadastre?on=0\&ll=45.0628,7.6787\&z=15.2\&layer=TRAILS"; sleep 14
  shot X3b_trails_city
  deep "polaris://cadastre?on=0\&ll=45.0345,7.7275\&z=17.2\&layer=HYBRID"; sleep 14
  shot X3c_hybrid_close
  deep "polaris://cadastre?on=0\&ll=45.0628,7.6787\&z=15.2\&layer=HYBRID"; sleep 12
  shot X3d_hybrid_city
  deep "polaris://cadastre?on=0\&ll=45.0500,7.7000\&z=11.5\&layer=HYBRID"; sleep 12
  shot X3e_hybrid_far
  deep "polaris://cadastre?on=0\&ll=45.0345,7.7275\&z=15.6\&layer=TRAILS"; sleep 6
  deep "polaris://sheet?name=LAYERS"; sleep 3
  shot X4_trails_layers
  adb shell input keyevent 4 < /dev/null; sleep 2
  deep "polaris://cadastre?on=0\&ll=45.0345,7.7275\&z=15.6\&layer=TOPO"; sleep 15
  shot X5_topo_same_place
  deep "polaris://cadastre?on=0\&ll=45.0705,7.6870\&z=15.5\&layer=STREET"; sleep 8
  shot X6_clean
}
# luoghi mostrati da soli e risultati di ricerca più visibili
pois_test() {
  deep "polaris://cadastre?on=0\&ll=45.0680,7.6830\&z=16.6\&layer=STREET"; sleep 14
  shot A1_autopois_street
  deep "polaris://autopoitest"; sleep 5
  shot A2_autopoi_sheet
  adb shell input keyevent 4 < /dev/null; sleep 2
  deep "polaris://cadastre?on=0\&ll=45.0680,7.6830\&z=14.3\&layer=STREET"; sleep 8
  shot A3_autopois_main_only
  deep "polaris://cadastre?on=0\&ll=45.0680,7.6830\&z=16.6\&layer=HYBRID"; sleep 14
  deep "polaris://autopoitest"; sleep 4
  adb shell input keyevent 4 < /dev/null; sleep 2
  shot A4_autopois_hybrid
  deep "polaris://cadastre?on=0\&ll=45.0680,7.6830\&z=16.6\&layer=TRAILS"; sleep 12
  shot A5_autopois_trails
  deep "polaris://theme?dark=1"; sleep 3
  deep "polaris://cadastre?on=0\&ll=45.0680,7.6830\&z=16.6\&layer=STREET"; sleep 12
  shot A6_autopois_dark
  deep "polaris://theme?dark=0"; sleep 8
  deep "polaris://cadastre?on=0\&ll=45.0680,7.6830\&z=16.6\&layer=STREET"; sleep 10
  deep "polaris://autopoitest"; sleep 4
  shot A6b_autopois_light
  adb shell input keyevent 4 < /dev/null; sleep 2
  deep "polaris://theme?dark=0"; sleep 6
  tapText "Bar"; sleep 14
  tapText "Vedi sulla mappa"; sleep 5
  shot A7_results_near
  deep "polaris://zoom?z=13"; sleep 4
  shot A8_results_z13
  deep "polaris://zoom?z=10.5"; sleep 4
  shot A9_results_z10
  deep "polaris://cadastre?on=0\&ll=45.0680,7.6830\&z=13\&layer=HYBRID"; sleep 10
  shot A10_results_hybrid
  deep "polaris://cadastre?on=0\&ll=45.0705,7.6870\&z=15.5\&layer=STREET"; sleep 6
  tapText "Elenco"; sleep 3
  tapText "Chiudi ricerca"; sleep 3
  shot A11_clean
}
# condivisione di un tragitto a più tappe: testo, file, riapertura da collegamento e da file
share_test() {
  deep "polaris://route?v=1\&m=CAR\&s=45.06280,7.67870,Porta%20Nuova\&s=45.07330,7.68650,Mole%20Antonelliana\&s=45.05890,7.69750,Parco%20del%20Valentino"; sleep 14
  shot R1_shared_link_opened
  deep "polaris://sheet?name=SHARE"; sleep 3
  shot R2_share_sheet
  adb shell input keyevent 4 < /dev/null; sleep 2
  deep "polaris://routesharetest?open=1"; sleep 5
  shot R3_file_dialog
  tapText "Naviga con le tappe"; sleep 12
  shot R4_file_reopened
  deep "polaris://routesharetest?open=1"; sleep 5
  tapText "Salva come traccia"; sleep 6
  shot R5_file_as_track
  adb shell input keyevent 4 < /dev/null; sleep 2
  deep "polaris://end"; sleep 2
}
if [ -f tools/emu-share ]; then
  share_test
  adb logcat -d > $OUT/logcat.txt
  exit 0
fi
# auto elettrica: profilo, viaggio con soste di ricarica, varianti, carica in viaggio, colonnine, autonomia
ev_state() { deep "polaris://evstate"; sleep 2; }
ev_test() {
  deep "polaris://evselftest"; sleep 3
  # archivio settimanale d'Europa: Torino, Zurigo, Monaco, Parigi, Madrid
  deep "polaris://europetest"; sleep 25
  deep "polaris://europetest?ll=47.3769,8.5417"; sleep 15
  deep "polaris://europetest?ll=48.1372,11.5756"; sleep 15
  deep "polaris://europetest?ll=48.8566,2.3522"; sleep 15
  deep "polaris://europetest?ll=40.4168,-3.7038"; sleep 15
  deep "polaris://ev?on=1\&model=Elroq%2085\&soc=80\&min=15\&max=80"; sleep 4
  shot E1_map_ev
  # viaggio corto: la carica basta, nessuna sosta
  deep "polaris://navigate?lat=45.0621\&lon=7.6785\&name=Porta%20Nuova"; sleep 20
  adb shell input swipe 540 1900 540 1200 400 < /dev/null; sleep 2
  shot E2_short_trip; ev_state
  # viaggio lungo: servono ricariche
  deep "polaris://navigate?lat=41.9028\&lon=12.4964\&name=Roma"
  for k in $(seq 1 30); do adb logcat -d | grep -qE "POLAPP.*(ev plan|ev chargers error|route error)" && break; sleep 5; done
  sleep 30
  shot E3_long_trip; ev_state
  adb shell input swipe 540 1900 540 1100 400 < /dev/null; sleep 2
  shot E4_long_trip_card
  # meno carica alla partenza: più soste e tre viaggi tra cui scegliere
  deep "polaris://evsoc?v=45"; sleep 45
  adb shell input swipe 540 1900 540 1100 400 < /dev/null; sleep 2
  shot E5_soc_45; ev_state
  tapText "Meno soste"; sleep 45
  adb shell input swipe 540 1900 540 1100 400 < /dev/null; sleep 2
  shot E6_fewest; ev_state
  # una sosta tolta a mano: Polaris non la rimette da solo e avvisa se la carica non basta
  adb shell input swipe 540 1100 540 1900 400 < /dev/null; sleep 2
  deep "polaris://evremove?i=0"; sleep 40
  adb shell input swipe 540 1900 540 1100 400 < /dev/null; sleep 2
  shot E7_manual; ev_state
  tapText "Ricalcola soste"; sleep 45; ev_state
  deep "polaris://evplan?k=FAST"; sleep 45; ev_state
  # in viaggio: batteria, altra colonnina, arrivo alla sosta, ricarica
  deep "polaris://nomaneuver"; sleep 1
  deep "polaris://start"; sleep 10
  shot E8_nav_start; ev_state
  deep "polaris://evdialog"; sleep 3
  shot E9_dialog
  tapText "Altra colonnina"
  for k in $(seq 1 24); do sleep 5; adb logcat -d | grep -qE "POLAPP.*(Prossima ricarica|ev replan error|nessuna sosta)" && break; done
  sleep 12
  shot E10_other_charger; ev_state
  deep "polaris://simnav?kmh=5000"; sleep 25
  shot E11_nav_moving; ev_state
  for k in $(seq 1 30); do adb logcat -d | grep -q "POLAPP.*sim leg=1" && break; sleep 5; done
  sleep 6
  shot E12_after_charge; ev_state
  deep "polaris://end"; sleep 4
  # colonnine: elenco, filtri, mappa, scheda
  fix 45.0705 7.6870; sleep 20
  tapText "Ricarica EV"; sleep 70
  shot E13_chargers_list
  tapText "Rapide"; sleep 4
  shot E14_fast_filter
  tapText "Per la mia auto"; sleep 4
  shot E14b_my_car_filter
  tapText "Tutte"; sleep 3
  tapText "Vedi sulla mappa"; sleep 5
  shot E15_chargers_map
  deep "polaris://sheet?name=POIS"; sleep 3
  adb shell input tap 400 1900 < /dev/null; sleep 8
  shot E16_charger_place
  adb shell input keyevent 4 < /dev/null; sleep 2
  deep "polaris://sheet?name=POIS"; sleep 3
  tapText "Chiudi ricerca"; sleep 3
  # autonomia sulla mappa
  deep "polaris://ev?range=1"; sleep 2
  deep "polaris://zoom?z=6.3"; sleep 8
  shot E17_range
  deep "polaris://ev?range=0"; sleep 2
  deep "polaris://zoom?z=15.5"; sleep 5
  # impostazioni dell'auto elettrica
  deep "polaris://sheet?name=SETTINGS"; sleep 4
  for k in 1 2; do adb shell input swipe 540 1900 540 900 400 < /dev/null; sleep 1; done
  shot E18_settings
  tapText "Škoda Elroq 85"; sleep 3
  shot E19_models
  adb shell input keyevent 4 < /dev/null; sleep 2
  adb shell input keyevent 4 < /dev/null; sleep 2
  # si torna all'auto normale: tutto come prima
  deep "polaris://ev?on=0"; sleep 3
  deep "polaris://navigate?lat=45.0621\&lon=7.6785\&name=Porta%20Nuova"; sleep 15
  shot E20_back_to_car
  deep "polaris://end"; sleep 2
  adb shell input keyevent 4 < /dev/null; sleep 2
}
if [ -f tools/emu-ev ]; then
  ev_test
  adb logcat -d > $OUT/logcat.txt
  exit 0
fi
# freccia della posizione su ogni tipo di mappa
puck_test() {
  deep "polaris://cadastre?on=0\&ll=45.0705,7.6870\&z=16.5\&layer=SATELLITE"; sleep 14; shot Z1_puck_satellite
  fix 45.0345 7.7275; sleep 4
  deep "polaris://cadastre?on=0\&ll=45.0345,7.7275\&z=16.5\&layer=TRAILS"; sleep 14; shot Z2_puck_woods
  fix 45.0705 7.6870; sleep 4
  deep "polaris://cadastre?on=0\&ll=45.0705,7.6870\&z=16.5\&layer=STREET"; sleep 10; shot Z3_puck_street
  deep "polaris://theme?dark=1"; sleep 8; shot Z4_puck_dark
  deep "polaris://theme?dark=0"; sleep 6
}
if [ -f tools/emu-puck ]; then
  puck_test
  adb logcat -d > $OUT/logcat.txt
  exit 0
fi
# blocco schermo (con PIN vero), finestra ridotta, orizzontale
screen_test() {
  land; sleep 2; shot W1_land_map
  tapText "Bar"; sleep 14; shot W2_land_search_list
  tapText "Vedi sulla mappa"; sleep 4; shot W3_land_search_map
  tapText "Elenco"; sleep 3; tapText "Chiudi ricerca"; sleep 3
  port
  # finestra ridotta a mappa ferma (opzione "sempre"): Home
  deep "polaris://lockopt?always=0\&pip=2"; sleep 2
  adb shell input keyevent 3 < /dev/null; sleep 5
  shot W4_pip_home_map
  adb shell am start -n $PKG/.MainActivity < /dev/null; sleep 4
  shot W5_back_full
  # in viaggio simulato (opzione normale "in viaggio"): Home → finestra con svolta e arrivo
  deep "polaris://lockopt?always=0\&pip=1"; sleep 2
  deep "polaris://nomaneuver"; sleep 1
  deep "polaris://navigate?lat=45.0628\&lon=7.6787\&name=Porta%20Nuova"; sleep 12
  tapText "Avvia"; sleep 6
  deep "polaris://simnav?kmh=40"; sleep 6
  adb shell input keyevent 3 < /dev/null; sleep 6
  shot W6_pip_home_nav
  adb shell am start -n $PKG/.MainActivity < /dev/null; sleep 4
  shot W7_nav_back_full
  # blocco schermo con PIN vero, in navigazione: Polaris deve restare sopra
  adb shell locksettings set-pin 1234 < /dev/null; sleep 2
  adb shell input keyevent 26 < /dev/null; sleep 3; adb shell input keyevent 26 < /dev/null; sleep 3
  shot W8_lock_nav
  deep "polaris://end"; sleep 3
  # a mappa ferma, opzione "sempre" spenta: compare il blocco schermo del telefono
  adb shell input keyevent 26 < /dev/null; sleep 3; adb shell input keyevent 26 < /dev/null; sleep 3
  shot W9_lock_map_default
  adb shell input keyevent 82 < /dev/null; sleep 2; adb shell input text 1234 < /dev/null; adb shell input keyevent 66 < /dev/null; sleep 4
  # opzione "sempre": sopra il blocco anche a mappa ferma
  deep "polaris://lockopt?always=1\&pip=1"; sleep 2
  adb shell input keyevent 26 < /dev/null; sleep 3; adb shell input keyevent 26 < /dev/null; sleep 3
  shot W10_lock_map_always
  adb shell locksettings clear --old 1234 < /dev/null; sleep 2
  adb shell wm dismiss-keyguard < /dev/null; sleep 3
  deep "polaris://lockopt?always=0\&pip=1"; sleep 2
  shot W11_clean
}
if [ -f tools/emu-screen ]; then
  screen_test
  adb logcat -d > $OUT/logcat.txt
  grep -nE "POLTEST|POLAPP|FATAL EXCEPTION|Fatal signal|Caused by" $OUT/logcat.txt | head -150 > $OUT/errors.txt
  exit 0
fi
if [ -f tools/emu-pois ]; then
  pois_test
  adb logcat -d > $OUT/logcat.txt
  grep -nE "POLTEST|POLAPP|FATAL EXCEPTION|Fatal signal|Caused by" $OUT/logcat.txt | head -150 > $OUT/errors.txt
  exit 0
fi
if [ -f tools/emu-trails ]; then
  trails_test
  adb logcat -d > $OUT/logcat.txt
  grep -nE "POLTEST|POLAPP|FATAL EXCEPTION|Fatal signal|Caused by" $OUT/logcat.txt | head -150 > $OUT/errors.txt
  exit 0
fi
if [ -f tools/emu-survey ]; then
  survey_test
  adb logcat -d > $OUT/logcat.txt
  grep -nE "POLTEST|POLAPP|FATAL EXCEPTION|Fatal signal|Caused by" $OUT/logcat.txt | head -150 > $OUT/errors.txt
  exit 0
fi
land; shot L1_map; port
# ricerca per categoria: elenco con distanze, etichette sulla mappa, "Cerca qui", chiusura
tapText "Bar"; sleep 14
shot P1_pois_list
tapText "Vedi sulla mappa"; sleep 4
shot P2_pois_map
adb shell input swipe 540 1300 200 900 400 < /dev/null; sleep 3
tapText "Cerca qui"; sleep 14
shot P3_pois_here
tapText "Elenco"; sleep 3
shot P4_pois_list_again
tapText "Chiudi ricerca"; sleep 3
shot P5_pois_closed
tapText "Benzina"; sleep 16
shot F1_fuel_list
tapText "Vedi sulla mappa"; sleep 4
shot F2_fuel_map
tapText "Elenco"; sleep 3
tapText "Chiudi ricerca"; sleep 3
# categoria scritta a parole nella barra di ricerca + parcheggi gratuiti / a pagamento
deep "polaris://sheet?name=SEARCH"; sleep 3
adb shell input text "officine" < /dev/null; sleep 5
shot T1_typed_category
tapText "Officine e gommisti"; sleep 14
shot T2_typed_list
tapText "Vedi sulla mappa"; sleep 4
shot T3_typed_map
tapText "Elenco"; sleep 2; tapText "Chiudi ricerca"; sleep 2
deep "polaris://sheet?name=SEARCH"; sleep 3
adb shell input text "parcheggi" < /dev/null; sleep 5
tapText "Parcheggi vicino"; sleep 14
shot T4_parking_list
tapText "Gratuiti"; sleep 3
shot T5_parking_free
tapText "Vedi sulla mappa"; sleep 4
shot T6_parking_map
tapText "Elenco"; sleep 2; tapText "Chiudi ricerca"; sleep 2
deep "polaris://sheet?name=SEARCH"; sleep 3
adb shell input text "scuola%selementare" < /dev/null; sleep 5
shot T7_typed_school
adb shell input keyevent 4 < /dev/null; sleep 1; adb shell input keyevent 4 < /dev/null; sleep 2
# prezzi carburante all'estero (fonti ufficiali): Parigi, Madrid, Vienna, Amsterdam (nessuna fonte)
deep "polaris://fueltest?ll=48.8566,2.3522"; sleep 12
# prova breve (file tools/emu-quick presente): ci si ferma qui
if [ -f tools/emu-quick ]; then
  adb logcat -d > $OUT/logcat.txt
  grep -nE "POLTEST|POLAPP|FATAL EXCEPTION|Fatal signal|Caused by" $OUT/logcat.txt | head -150 > $OUT/errors.txt
  exit 0
fi
# "dove sono": parla subito e una volta sola; un secondo tocco la ferma
echo "POLTEST where tap $(date +%T)"; adb shell log -t POLAPP "where tap" < /dev/null
deep "polaris://where"; sleep 1
deep "polaris://where"; sleep 4
deep "polaris://where"; sleep 40
adb logcat -d < /dev/null | grep "POLAPP.*where" | sed 's/^/POLTEST /'
deep "polaris://nomaneuver"; sleep 1

# 1) Posizione in tempo reale: avvio e lettura del link
deep "polaris://share?min=15\&fast=1"; sleep 6
fix 45.0708 7.6875; sleep 10; fix 45.0712 7.6880; sleep 10
shot 02_share_sheet
adb logcat -d | grep -o 'live link=[^ ]*' | tail -1 | cut -d= -f2- > $OUT/live_link.txt
adb shell input keyevent 4; sleep 2

# 2) "Parti da…": la destinazione resta, la partenza è La mia posizione
deep "polaris://place?lat=45.0628\&lon=7.6787\&name=Porta%20Nuova"; sleep 8
shot 03_place
tapText "Parti da"; sleep 4
shot 04_origin_search
tapText "La mia posizione"; sleep 15
shot 05_preview_origin
dump > $OUT/ui_preview_origin.xml
# 2a) anteprima delle svolte, poi Indietro: l'anteprima si riduce a un riquadro e si riapre
tapText "Svolte"; sleep 4
shot 05e_turns_1
tapText "Avanti"; sleep 3
tapText "Avanti"; sleep 3
shot 05f_turns_3
adb shell input keyevent 4; sleep 3
shot 05g_preview_back
adb shell input keyevent 4; sleep 3
shot 05h_minimized
tapText "Apri"; sleep 4
shot 05i_reopened
land; shot L2_preview
tapText "Svolte"; sleep 4; shot L3_turns
adb shell input keyevent 4; sleep 2
port; shot 05l_preview_portrait_again
# server di riserva (OSRM) forzato: stesso percorso, svolte generate dall'app
deep "polaris://osrm?on=1"; sleep 16
tapText "Svolte"; sleep 4
shot 05j_osrm_turns
tapText "Avanti"; sleep 3
shot 05k_osrm_turn2
adb shell input keyevent 4; sleep 2
deep "polaris://osrm?on=0"; sleep 14
deep "polaris://sheet?name=OFFLINE"; sleep 5
shot 05b_offline_route
tapText "± 2 km"; sleep 2
tapText "Scarica"; sleep 20
shot 05c_offline_downloading
tapText "Area"; sleep 2
tapText "Cerchio"; sleep 3
shot 05d_offline_circle
adb shell input keyevent 4; sleep 2
deep "polaris://zoom?z=10"; sleep 6
shot 06_zoom10
deep "polaris://zoom?z=13"; sleep 6
shot 07_zoom13
deep "polaris://end"; sleep 3

# 2b) Visualizzatore web: la stessa condivisione aperta come amico in Polaris
LINK=$(cat $OUT/live_link.txt)
[ -n "$LINK" ] && deep "polaris://live?s=${LINK#*#}"; sleep 15
shot 07b_friend_in_app

# 3) Pianificatore
deep "polaris://plan"; sleep 4
tapText "＋"; sleep 2
adb shell input swipe 540 1300 300 900 400; sleep 3
tapText "＋"; sleep 2
adb shell input swipe 540 1300 800 1000 400; sleep 3
tapText "＋"; sleep 6
shot 08_plan
deep "polaris://zoom?z=11"; sleep 5
shot 09_plan_zoom11
deep "polaris://end"; sleep 2
# 3-bis) "Segui strade": i vertici finiscono sul tracciato; un vertice diventa checkpoint
deep "polaris://zoom?z=16"; sleep 4
deep "polaris://plan"; sleep 4
deep "polaris://plansnap"; sleep 1
tapText "＋"; sleep 2
adb shell input swipe 540 1300 250 950 400; sleep 3
tapText "＋"; sleep 9
adb shell input swipe 540 1300 850 1000 400; sleep 3
tapText "＋"; sleep 9
shot 09a_plan_snap
deep "polaris://plansel?i=1"; sleep 3
shot 09b_plan_vertex
deep "polaris://planwp"; sleep 3
tapText "Salva"; sleep 3
shot 09c_plan_vertex_checkpoint
deep "polaris://end"; sleep 2

# 3b) Registrazione: me stesso (automatica) + l'amico seguito (motocross, traguardo automatico)
deep "polaris://recsheet"; sleep 4
shot 11_record_sheet
tapText "Avvia registrazione"; sleep 3
deep "polaris://rec?who=friend\&sport=motocross\&gate=1"; sleep 3
adb shell input keyevent 4; sleep 1
# due giri di un circuito di ~150 m di raggio, un punto ogni 2 s
python3 - > /tmp/circuit.txt <<'PY'
import math
clat, clon, R = 45.0712, 7.6880 + 150/78700, 150.0
for lap in range(2):
    for i in range(36):
        a = math.pi + 2*math.pi*i/36
        print("%.6f %.6f %d" % (clat + R*math.sin(a)/111320, clon + R*math.cos(a)/78700, 240 + int(10*math.sin(a))))
print("%.6f %.6f 240" % (clat, clon - R/78700))
PY
n=0
while read -u 3 la lo el; do
  fix $la $lo $el; sleep 2; n=$((n+1))
  [ $n -eq 20 ] && deep "polaris://lap"
  [ $n -eq 23 ] && deep "polaris://markhere"
  if [ $n -eq 25 ]; then shot 12a_mark_here; tapText "Salva"; fi
  [ $n -eq 30 ] && shot 12_recording_map
  if [ $n -eq 40 ]; then adb shell input keyevent 26 < /dev/null; sleep 3; adb shell input keyevent 26 < /dev/null; sleep 3; shot 12b_lockscreen; fi
done 3< /tmp/circuit.txt
sleep 4
deep "polaris://recsheet"; sleep 3
shot 13_record_live
deep "polaris://recstop?who=friend"; sleep 5
shot 14_track_friend
adb shell input swipe 540 1900 540 700 500; sleep 2
shot 14b_track_friend_laps
adb shell input swipe 540 1900 540 600 500; sleep 2
shot 14c_track_friend_zones
adb shell input keyevent 4; sleep 2
deep "polaris://recstop"; sleep 5
shot 15_track_self
# punti di interesse: anteprima punto per punto, nuovo punto dalla mappa, modifica, KMZ andata e ritorno
for k in 1 2 3 4; do adb shell input swipe 540 1900 540 500 300; sleep 1; done
shot 15a_track_points
tapText "Anteprima punto"; sleep 4
shot 15b_track_preview
tapText "Avanti"; sleep 3
shot 15c_track_preview_2
adb shell input keyevent 4; sleep 3
for k in 1 2 3 4; do adb shell input swipe 540 1900 540 500 300; sleep 1; done
tapText "＋ Punto"; sleep 4
shot 15d_pick_point
tapText "Conferma punto"; sleep 5
shot 15e_point_dialog
tapText "Salva"; sleep 3
for k in 1 2 3 4; do adb shell input swipe 540 1900 540 500 300; sleep 1; done
shot 15f_track_with_points
deep "polaris://kmztest"; sleep 8
adb shell input keyevent 4; sleep 3
shot 16_speed_map

# 3c) Percorsi e ricerca senza rete: scarica un cerchio di 1,5 km, poi spegne la rete
fix 45.0703 7.6869; deep "polaris://zoom?z=14"; sleep 4
deep "polaris://offarea?r=1800\&lat=45.0670\&lon=7.6830"; sleep 5
for k in $(seq 1 60); do adb logcat -d | grep -qE "offline data (done|error)" && break; sleep 8; done
deep "polaris://sheet?name=OFFLINE"; sleep 4
adb shell input swipe 540 1900 540 600 400; sleep 2
shot 17_offline_list
dump | tr '>' '\n' | grep -o 'text="[^"]*offline[^"]*"' | head -5 > $OUT/offline_status.txt
adb shell input keyevent 4; sleep 1
adb shell svc wifi disable; adb shell svc data disable; sleep 6
deep "polaris://offsearch?q=via%20po"; sleep 6
deep "polaris://offsearch?q=piazza%20castello"; sleep 6
deep "polaris://navigate?lat=45.0628\&lon=7.6787\&name=Porta%20Nuova"; sleep 15
shot 18_offline_route
adb shell svc wifi enable; adb shell svc data enable; sleep 6
deep "polaris://end"; sleep 2

# 3d) Fitness facoltativo
adb shell pm grant $PKG android.permission.ACTIVITY_RECOGNITION || true
deep "polaris://fitness"; sleep 4
shot 19_fitness_off
tapText "Attiva fitness"; sleep 4
deep "polaris://steps?v=1000"; sleep 2; deep "polaris://steps?v=4200"; sleep 2; deep "polaris://steps?v=9800"; sleep 3
adb shell input keyevent 4; sleep 1
deep "polaris://fitness"; sleep 4
shot 20_fitness_day
tapText "Settimana"; sleep 3
shot 21_fitness_week
adb shell input swipe 540 1900 540 700 400; sleep 2
shot 22_fitness_more
tapText "Monitoraggio continuo"; sleep 3
deep "polaris://steps?v=10400"; sleep 4
adb shell cmd statusbar expand-notifications; sleep 3
shot 23_fitness_notification
adb shell cmd statusbar collapse; sleep 2
adb shell input keyevent 4; sleep 2

# 3e-bis) Dettatura: "portami a…" e "aggiungi tappa…"
deep "polaris://dictate?q=portami%20a%20piazza%20castello%20torino"; sleep 14
shot 25_dictate_dest
deep "polaris://dictate?q=aggiungi%20tappa%20via%20po%2010%20torino"; sleep 14
shot 26_dictate_stop
deep "polaris://end"; sleep 2

# 3f) I miei luoghi: salvataggio, ricerca, voce
deep "polaris://saveplace?label=Casa\&lat=45.0628\&lon=7.6787\&addr=Porta%20Nuova%2C%20Torino"; sleep 1
deep "polaris://saveplace?label=Casa%20Lucca\&lat=43.8429\&lon=10.5027\&addr=Lucca"; sleep 1
deep "polaris://sheet?name=SEARCH"; sleep 3
adb shell input keyevent 4; sleep 1
shot 27_search_myplaces
adb shell input keyevent 4; sleep 1
deep "polaris://dictate?q=portami%20a%20casa"; sleep 12
shot 28_voice_home
deep "polaris://end"; sleep 2
deep "polaris://myplaces"; sleep 3
shot 29_myplaces
adb shell input keyevent 4; sleep 2

# 3e) Voce: elenco voci/motori e scheda impostazioni
deep "polaris://voices"; sleep 2
deep "polaris://sheet?name=SETTINGS"; sleep 4
for k in 1 2 3; do adb shell input swipe 540 1900 540 900 400; sleep 1; done
shot 24_settings_voice
adb shell input keyevent 4; sleep 2

# 4) Avvio navigazione col pulsante (l'emulatore va spesso in crash grafico qui: ultimo passo)
deep "polaris://navigate?lat=45.0628\&lon=7.6787\&name=Porta%20Nuova"; sleep 18
tapText "Avvia"; sleep 8
shot 10_nav
# viaggio simulato lungo il percorso a 45 km/h: voce, segna punto, tappe, arrivo, proposta di ritorno
deep "polaris://simnav?kmh=45"; sleep 6
deep "polaris://camahead"; sleep 19
shot 10a_nav_moving
land; shot L4_nav; sleep 6; shot L5_nav_2; port
deep "polaris://markhere"; sleep 3
shot 10b_nav_mark
tapText "Annulla"; sleep 2
deep "polaris://dictate?q=aggiungi%20tappa%20piazza%20vittorio%20veneto%20torino"; sleep 14
shot 10c_nav_stop_added
land; shot L6_nav_stop; port
deep "polaris://sheet?name=ADD_STOP"; sleep 4
shot 10d_nav_stops_sheet
adb shell input keyevent 4; sleep 2
for k in $(seq 1 45); do adb logcat -d | grep -q "POLAPP.*sim after" && break; sleep 10; done
shot 10e_after_arrival

# misure e catasto in coda alla prova completa
deep "polaris://end"; sleep 3
survey_test
trails_test
pois_test
share_test
puck_test
ev_test
screen_test
adb logcat -d > $OUT/logcat.txt
grep -nE "POLTEST|POLAPP|FATAL EXCEPTION|Fatal signal|Caused by" $OUT/logcat.txt | head -150 > $OUT/errors.txt
echo "--- errori ---"; cat $OUT/errors.txt
exit 0
