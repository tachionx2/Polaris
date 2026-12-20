#!/bin/bash
# Prova su emulatore: installa, simula GPS, scatta screenshot, raccoglie crash.
set -x
OUT=shots; mkdir -p $OUT
PKG=com.tachionx.polaris
adb wait-for-device
adb install -r app/build/outputs/apk/debug/app-debug.apk
for p in ACCESS_FINE_LOCATION ACCESS_COARSE_LOCATION POST_NOTIFICATIONS; do adb shell pm grant $PKG android.permission.$p || true; done
adb shell settings put secure location_mode 3 || true
adb shell appops set $PKG android:mock_location allow || true
adb logcat -c
adb shell settings put global hide_error_dialogs 1 || true
fix() { adb emu geo fix $2 $1 ${3:-240}; }
fix 45.0703 7.6869
adb shell am start -n $PKG/.MainActivity
sleep 25; fix 45.0705 7.6870; sleep 10
adb shell log -t POLTEST "SHOT 01_map"; adb exec-out screencap -p > $OUT/01_map.png
# parcheggio: salva, spostati di ~300 m, mostra veicolo e posizione insieme
adb shell am start -a android.intent.action.VIEW -d "polaris://parking?save=1" $PKG
sleep 3
fix 45.0725 7.6900; sleep 4; fix 45.0727 7.6903; sleep 6
adb shell am start -a android.intent.action.VIEW -d "polaris://parking" $PKG
sleep 6
adb shell log -t POLTEST "SHOT 01b_parking"; adb exec-out screencap -p > $OUT/01b_parking.png
adb shell input keyevent 4; sleep 2
# tocco sul pulsante "posizione attuale" e poi sulla bussola (nord/direzione)
adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml > $OUT/ui.xml
fix 45.0703 7.6869; sleep 3
# scheda ricerca
adb shell input tap 540 200; sleep 4
adb shell log -t POLTEST "SHOT 02_search"; adb exec-out screencap -p > $OUT/02_search.png
adb shell input keyevent 4; sleep 2
# navigazione verso un punto (deep link)
adb shell am start -a android.intent.action.VIEW -d "polaris://navigate?lat=45.0628\&lon=7.6787\&name=Porta%20Nuova" $PKG
sleep 20
adb shell log -t POLTEST "SHOT 03_preview"; adb exec-out screencap -p > $OUT/03_preview.png
adb shell am start -a android.intent.action.VIEW -d "polaris://start" $PKG
sleep 6
# muove il GPS lungo una linea verso sud-ovest
LAT=45.0705; LON=7.6870
for i in $(seq 1 14); do LAT=$(echo "$LAT - 0.00035" | bc); LON=$(echo "$LON - 0.0004" | bc); fix $LAT $LON; sleep 1.5; done
adb shell log -t POLTEST "SHOT 04_nav"; adb exec-out screencap -p > $OUT/04_nav.png
# tema scuro
adb shell am start -a android.intent.action.VIEW -d "polaris://theme?dark=1" $PKG
sleep 8
adb shell log -t POLTEST "SHOT 05_nav_dark"; adb exec-out screencap -p > $OUT/05_nav_dark.png
adb shell am start -a android.intent.action.VIEW -d "polaris://hud" $PKG
sleep 5
adb shell log -t POLTEST "SHOT 06_hud"; adb exec-out screencap -p > $OUT/06_hud.png
adb shell am start -a android.intent.action.VIEW -d "polaris://end" $PKG
sleep 3
adb shell am start -a android.intent.action.VIEW -d "polaris://sheet?name=DASH" $PKG
sleep 6
adb shell log -t POLTEST "SHOT 07_dash"; adb exec-out screencap -p > $OUT/07_dash.png
adb shell am start -a android.intent.action.VIEW -d "polaris://sheet?name=SETTINGS" $PKG
sleep 4
adb shell log -t POLTEST "SHOT 08_settings"; adb exec-out screencap -p > $OUT/08_settings.png
adb shell am start -a android.intent.action.VIEW -d "polaris://theme?dark=0" $PKG
adb shell am start -a android.intent.action.VIEW -d "polaris://sheet?name=TRACKS" $PKG
sleep 4
adb shell log -t POLTEST "SHOT 09_tracks"; adb exec-out screencap -p > $OUT/09_tracks.png
adb shell am start -a android.intent.action.VIEW -d "polaris://plan" $PKG
sleep 3
adb shell input tap 300 900; sleep 2; adb shell input tap 600 1100; sleep 2; adb shell input tap 800 800; sleep 8
adb shell log -t POLTEST "SHOT 10_plan"; adb exec-out screencap -p > $OUT/10_plan.png
adb shell run-as com.tachionx.polaris cat files/styles/sand_v3.json > $OUT/sand.json || true
adb shell run-as com.tachionx.polaris cat files/styles/light_raw.json > $OUT/light_raw.json || true
adb logcat -d > $OUT/logcat.txt
grep -E "FATAL|AndroidRuntime|polaris" $OUT/logcat.txt | grep -iE "fatal|exception|error" | head -80 > $OUT/errors.txt
grep -nE "POLTEST|Fatal signal|DEBUG   :|Mbgl|maplibre|MapLibre|AndroidRuntime" $OUT/logcat.txt | head -120 >> $OUT/errors.txt
echo "--- errori ---"; cat $OUT/errors.txt
exit 0
