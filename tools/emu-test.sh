#!/bin/bash
# Prova su emulatore: installa, simula GPS, usa i pulsanti veri, scatta screenshot, raccoglie crash.
set -x
OUT=shots; mkdir -p $OUT
PKG=com.tachionx.polaris
adb wait-for-device
# attende che il sistema sia davvero pronto (servizio pacchetti attivo), poi installa con tentativi
for k in $(seq 1 30); do adb shell pm path android >/dev/null 2>&1 && break; sleep 5; done
sleep 20
for k in 1 2 3 4 5 6; do adb install -r app/build/outputs/apk/debug/app-debug.apk && break; sleep 15; done
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p || true; done
adb shell cmd location set-location-enabled true || true
adb logcat -c
adb shell settings put global hide_error_dialogs 1 || true
fix() { adb emu geo fix $2 $1 ${3:-240}; }
dump() { adb shell uiautomator dump /sdcard/u.xml >/dev/null 2>&1; adb shell cat /sdcard/u.xml; }
# chiude i dialoghi "isn't responding" dell'emulatore (lento su CI), premendo "Wait"
dismissAnr() {
  for k in 1 2 3; do
    local d; d=$(dump)
    echo "$d" | grep -q "isn't responding" || return 0
    local w; w=$(echo "$d" | tr '>' '\n' | grep -F 'text="Wait"' | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -1 | grep -o '[0-9]*' | tr '\n' ' ')
    [ -n "$w" ] && { set -- $w; adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); adb shell log -t POLTEST "ANR dismissed"; sleep 2; }
  done
}
# tocca il primo elemento che contiene il testo indicato
tapText() {
  dismissAnr
  local d; d=$(dump | tr '>' '\n')
  # prima i pulsanti (resource-id "btn:Testo"), poi qualsiasi testo con bounds non nulli
  local b; b=$(echo "$d" | grep -F "resource-id=\"btn:$1" | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -1 | grep -o '[0-9]*' | tr '\n' ' ')
  [ -z "$b" ] && b=$(echo "$d" | grep -F "text=\"$1" | grep -v 'bounds="\[0,0\]\[0,0\]"' | grep -o 'bounds="\[[0-9]*,[0-9]*\]\[[0-9]*,[0-9]*\]"' | head -1 | grep -o '[0-9]*' | tr '\n' ' ')
  if [ -z "$b" ]; then echo "NON TROVATO: $1"; adb shell log -t POLTEST "MISSING $1"; return 1; fi
  set -- $b; adb shell input tap $(( ($1+$3)/2 )) $(( ($2+$4)/2 )); adb shell log -t POLTEST "TAP ok"
}
shot() { dismissAnr; adb shell log -t POLTEST "SHOT $1"; sleep 1; adb exec-out screencap -p > $OUT/$1.png; }
CX=540; CY=1170

fix 45.0703 7.6869
adb shell am start -n $PKG/.MainActivity
sleep 25; fix 45.0705 7.6870; sleep 8
shot 01_map

# 1) Avvio navigazione con il PULSANTE vero
adb shell am start -a android.intent.action.VIEW -d "polaris://navigate?lat=45.0628\&lon=7.6787\&name=Porta%20Nuova" $PKG
sleep 20
shot 02_preview
dump > $OUT/ui_preview.xml
tapText "Avvia"; sleep 6
dump > $OUT/ui_after_avvia.xml
LAT=45.0705; LON=7.6870
for i in $(seq 1 8); do LAT=$(echo "$LAT - 0.00035" | bc); LON=$(echo "$LON - 0.0004" | bc); fix $LAT $LON; sleep 1.5; done
shot 03_nav_after_button
adb shell am start -a android.intent.action.VIEW -d "polaris://end" $PKG; sleep 3

# 2) Scelta destinazione dalla mappa con il mirino
adb shell am start -a android.intent.action.VIEW -d "polaris://sheet?name=SEARCH" $PKG; sleep 4
adb shell input keyevent 111; sleep 1
tapText "Scegli sulla mappa"; sleep 4
adb shell input swipe 540 1400 700 1150 400; sleep 5
shot 04_pick_crosshair
tapText "Conferma punto"; sleep 15
shot 05_preview_from_pick
tapText "Avvia"; sleep 5
shot 06_nav_from_pick
adb shell am start -a android.intent.action.VIEW -d "polaris://end" $PKG; sleep 3

# 3) GPS spento
adb shell cmd location set-location-enabled false || true
sleep 4
shot 07_gps_off_dialog
adb shell input keyevent 4; sleep 2
adb shell cmd location set-location-enabled true || true
sleep 3

# 4) Pianificatore: tre punti col mirino, poi selezione e spostamento di un vertice
adb shell am start -a android.intent.action.VIEW -d "polaris://plan" $PKG; sleep 4
tapText "＋"; sleep 2
adb shell input swipe 540 1300 300 900 400; sleep 3
tapText "＋"; sleep 2
adb shell input swipe 540 1300 800 1000 400; sleep 3
tapText "＋"; sleep 6
shot 08_plan_three_points
# il mirino sta a metà dell'area sopra il pannello: tocca lì per selezionare l'ultimo vertice
TOPY=$(dump | tr '>' '\n' | grep -F 'text="Disegna percorso' | grep -o 'bounds="\[[0-9]*,[0-9]*\]' | grep -o ',[0-9]*' | tr -d ',')
FY=$(( (TOPY - 50) / 2 )); echo "focusY=$FY"
adb shell input tap $CX $FY; sleep 3
shot 09_plan_vertex_selected
adb shell input swipe 540 1300 540 1000 400; sleep 3
tapText "Sposta qui"; sleep 6
shot 10_plan_vertex_moved

adb shell run-as $PKG ls files/styles > $OUT/styles.txt 2>&1 || true
adb logcat -d > $OUT/logcat.txt
grep -nE "POLTEST|POLAPP|FATAL EXCEPTION|Fatal signal|Caused by" $OUT/logcat.txt | head -120 > $OUT/errors.txt
echo "--- errori ---"; cat $OUT/errors.txt
exit 0
