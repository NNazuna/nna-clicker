#!/usr/bin/env bash
# Capture the main screens of a debug build on a running emulator, in dark and light theme.
# Output: shots/*.jpg, and each image printed as base64 between markers (for reading from the job log).
set -u
PKG=com.nnazuna.nnaclicker
APK=${1:-app/build/outputs/apk/debug/app-debug.apk}
mkdir -p shots
adb install -r "$APK" >/dev/null
adb shell settings put global window_animation_scale 0
adb shell settings put global transition_animation_scale 0
adb shell settings put global animator_duration_scale 0

# Sample data: one recording with taps, a label, an image step, a recovery rule; a run log entry.
adb shell screencap -p /data/local/tmp/shot.png
NOW=$(date +%s)000
cat > /tmp/rec1.json <<JSON
{"id":"rec1","name":"Farm gold","created":$NOW,"screenSize":[1080,2400],"retries":2,
 "gestures":[{"at":0,"strokes":[[540,1200,0,540,1200,60]]},{"at":900,"strokes":[[300,1800,0,800,600,300]]},{"at":2400,"strokes":[[540,2000,0,540,2000,60]]}],
 "flow":[{"at":500,"kind":0,"ref":"lb1","name":"Start"},{"at":3000,"kind":1,"ref":"lb1","count":3}],
 "images":[{"at":1500,"snap":"snap-1.png","rect":[400,1000,280,160],"screen":[1080,2400],"tw":0,"th":0,"tpl":"","action":1,"timeout":15000}],
 "recovery":[{"at":0,"snap":"snap-1.png","rect":[400,1000,280,160],"screen":[1080,2400],"tw":0,"th":0,"tpl":"","action":1,"anywhere":true,"timeout":0,"foundGoto":"lb1"}]}
JSON
cat > /tmp/rec2.json <<JSON
{"id":"rec2","name":"Daily login","created":$((NOW-86400000)),"gestures":[{"at":0,"strokes":[[200,400,0,200,400,60]]}]}
JSON
cat > /tmp/log.json <<JSON
[{"time":$NOW,"rec":"rec1","name":"Farm gold","step":4,"at":1500,"closest":61,"need":82,"message":"Image not found at step 4 (closest 61%, needs 82%). Playback stopped.","shot":"fail-1.png"}]
JSON
cat > /tmp/settings.xml <<XML
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><boolean name="setup_seen" value="true" /><boolean name="tutorial_seen" value="true" /><string name="selected">rec1</string></map>
XML
cat > /tmp/setup1.json <<JSON
{"id":"s1","name":"Setup 1","every":800,"hold":60,"created":$NOW,"points":[{"x":300,"y":900},{"x":780,"y":1300,"delay":400},{"x":540,"y":1800}]}
JSON
cat > /tmp/setup2.json <<JSON
{"id":"s2","name":"Boss fight","every":1500,"hold":120,"created":$((NOW+1)),"points":[{"x":540,"y":1500}]}
JSON
for f in rec1.json rec2.json log.json settings.xml setup1.json setup2.json; do adb push /tmp/$f /data/local/tmp/$f >/dev/null; done
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 2; adb shell am force-stop $PKG
adb shell run-as $PKG sh -c "'mkdir -p files/recordings files/snaps files/runlog shared_prefs && cp /data/local/tmp/rec1.json /data/local/tmp/rec2.json files/recordings/ && cp /data/local/tmp/shot.png files/snaps/snap-1.png && cp /data/local/tmp/shot.png files/runlog/fail-1.png && cp /data/local/tmp/log.json files/runlog/log.json && cp /data/local/tmp/settings.xml shared_prefs/settings.xml && mkdir -p files/multi && cp /data/local/tmp/setup1.json /data/local/tmp/setup2.json files/multi/'"

shot() { # name, then am start args
  local name=$1; shift
  adb shell am force-stop $PKG
  adb shell am start -W "$@" >/dev/null
  sleep 2.5
  adb exec-out screencap -p > "shots/$THEME-$name.png"
}
for THEME in dark light; do
  if [ $THEME = dark ]; then adb shell cmd uimode night yes; else adb shell cmd uimode night no; fi
  sleep 1
  shot 1-main -n $PKG/.MainActivity
  adb shell input swipe 540 1900 540 500 300; sleep 1.2
  adb exec-out screencap -p > "shots/$THEME-2-main-scrolled.png"
  adb shell input swipe 540 1900 540 300 300; sleep 1.2
  adb exec-out screencap -p > "shots/$THEME-3-main-bottom.png"
  shot 4-editor -n $PKG/.EditorActivity --es id rec1
  shot 5-recovery -n $PKG/.RecoveryActivity --es id rec1
  shot 6-runlog -n $PKG/.RunLogActivity
  shot 7-tutorial -n $PKG/.TutorialActivity
  shot 8-setup -n $PKG/.SetupActivity
done
adb shell cmd uimode night no

# Floating panel and overlays: turn on the accessibility service, then open each overlay on the home screen.
adb shell settings put secure enabled_accessibility_services $PKG/$PKG.RecorderService
adb shell settings put secure accessibility_enabled 1
sleep 4
overlay() { # name, what
  adb shell am broadcast -p $PKG -a $PKG.DEBUG_UI --es show hide >/dev/null
  adb shell input keyevent KEYCODE_HOME
  sleep 1.5
  adb shell am broadcast -p $PKG -a $PKG.DEBUG_UI --es show "$2" >/dev/null
  sleep 2
  adb exec-out screencap -p > "shots/overlay-$1.png"
}
overlay 1-panel panel
overlay 2-menu menu
overlay 3-setups setups
overlay 4-quick quick
overlay 5-multi multi
overlay 6-pill pill

for f in shots/*.png; do
  ffmpeg -loglevel error -y -i "$f" -vf scale=iw/2:-2 -q:v 4 "${f%.png}.jpg" && rm "$f"
done
for f in shots/*.jpg shots/*.png; do
  [ -e "$f" ] || continue
  echo "@@SHOT-BEGIN $(basename "$f")"
  base64 -w 0 "$f"; echo
  echo "@@SHOT-END"
done
