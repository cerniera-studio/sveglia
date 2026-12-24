#!/usr/bin/env bash
# The four shapes of the phone (13 Nov 2026). The Fold's glass in dp, from its own screenshots:
# cover 411 x 960, main 859 x 896. The emulator can't go past 1920 px, so densities are lowered to
# keep the dp. Landscape is the same glass turned: the display really rotates (user_rotation).
#
# For each shape: the alarm list, with the next alarm, Add an alarm and the first alarm in view at
# rest (checked from files/layout.json, which the screen writes once laid out); the bedside clock;
# and the dawn preview, ringing, with Snooze and Stop, then Mattina once it stops. Expects one alarm to have been saved.
PKG=com.cerniera.sveglia
source tools/emu.sh

# On the phone the heads-up shows only while it is in use; here it would cover the ringing time
adb shell settings put global heads_up_notifications_enabled 0
adb shell settings put system accelerometer_rotation 0

shape() {  # WxH (upright) dpi rotation
  adb shell wm density "$2"; adb shell wm size "$1"
  adb shell settings put system user_rotation "$3"
  sleep 3
}

check() {  # name: each part ends inside the view, clear of the bars
  # The screen writes its layout once laid out, which can take a moment after a turn: wait for it
  for try in 1 2 3 4 5 6; do
    json=$(adb shell run-as $PKG cat files/layout.json 2>/dev/null)
    [ -n "$json" ] && break; sleep 1
  done
  python3 - "$1" "$json" <<'PY'
import sys, json
name = sys.argv[1]
try:
    d = json.loads(sys.argv[2])
except Exception:
    print(f"::error::{name}: no layout recorded"); sys.exit(0)
vw, vh = d["view"]; il, it, ir, ib = d["insets"]; ox, oy = d["origin"]
bad, seen = [], []
for k in ("next", "add", "first-alarm", "roll"):
    if k not in d["parts"]: bad.append(f"{k} not laid out"); continue
    # Boxes are in window coordinates; the view starts at origin within the window
    l, t, r, b = d["parts"][k]
    l -= ox; r -= ox; t -= oy; b -= oy
    if l < 0 or t < 0 or r > vw or b > vh - ib: bad.append(f"{k} at {[l, t, r, b]} leaves the view {vw}x{vh} (bottom bar {ib})")
    else: seen.append(k)
lay = "two panes" if d["wide"] else "one column"
print(("::error::" if bad else "::notice::") + f"{name} ({lay}): " + ("; ".join(bad) if bad else ", ".join(seen) + f" in view {vw}x{vh}"))
PY
}

open_list() {
  adb shell run-as $PKG rm -f files/layout.json
  adb shell am force-stop $PKG
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 5
}

for s in "cover-portrait 823x1920 320 0" "cover-landscape 823x1920 320 1" "main-portrait 1503x1568 280 0" "main-landscape 1503x1568 280 1"; do
  set -- $s
  name=$1
  shape "$2" "$3" "$4"
  open_list
  # The emulator sometimes ignores a rotation: ask again until the screen really is the right way round
  want=$([ "$4" = 0 ] && echo 0 || echo 1)
  for try in 1 2 3; do
    # The display's own rotation, as the app saw it (the main screen is nearly square, so the
    # view's proportions can't tell upright from turned)
    turned=$(adb shell run-as $PKG cat files/layout.json 2>/dev/null | python3 -c "import sys,json;print(int(json.load(sys.stdin)['rotation'] % 2))" 2>/dev/null)
    [ "$turned" = "$want" ] && break
    echo "rotation not applied (try $try), asking again"
    adb shell settings put system user_rotation 0; sleep 1; adb shell settings put system user_rotation "$4"; sleep 3
    open_list
  done
  [ "$turned" = "$want" ] || echo "::error::$name: the screen never turned" | tee -a shapes.txt
  sleep 1
  adb exec-out screencap -p > "shot-shape-$name-list.png"
  check "Alarms, $name" | tee -a shapes.txt

  # Deroga: its sheet, with the drum and its buttons whole
  bash tools/deroga.sh shape "$name"

  # Accordo: the percentages and the source, at the foot of the settings
  bash tools/accordo.sh seed
  open_list
  set -- $(adb exec-out screencap -p | python3 -c "import sys,struct;b=sys.stdin.buffer.read(24);print(*struct.unpack('>II',b[16:24]))")
  for i in 1 2 3 4 5 6 7 8 9; do adb shell input swipe $(($1 * 3 / 4)) $(($2 * 8 / 10)) $(($1 * 3 / 4)) $(($2 * 2 / 10)) 500; sleep 0.6; done
  tap_text "The forecast"; sleep 1.5
  for i in 1 2 3; do adb shell input swipe $(($1 * 3 / 4)) $(($2 * 8 / 10)) $(($1 * 3 / 4)) $(($2 * 2 / 10)) 500; sleep 0.6; done
  adb exec-out screencap -p > "shot-shape-$name-forecast.png"
  # A swipe the emulator took for a tap may have opened one of Android's own pages: leave it, or the
  # wake screen can't come up over it
  adb shell am force-stop com.android.settings; adb shell input keyevent KEYCODE_HOME; sleep 1

  # The bedside clock (from a fresh start: a running list would take the extra as a new intent)
  adb shell am force-stop $PKG
  adb shell am start -n $PKG/.MainActivity --es open bedside; sleep 4
  adb exec-out screencap -p > "shot-shape-$name-bedside.png"
  adb shell am force-stop $PKG
  # Diurno by day (10 Dec 2026): the demo afternoon, posts and their words inside the glass
  adb shell am start -n $PKG/.MainActivity --es open bedside --es diurno demo; sleep 4
  adb exec-out screencap -p > "shot-shape-$name-diurno.png"
  adb shell am force-stop $PKG

  # The dawn preview (30 s of sunrise, then the ring): late in the dawn, then ringing
  bash tools/accordo.sh seed
  adb shell am start -n $PKG/.MainActivity --es open preview; sleep 24
  adb exec-out screencap -p > "shot-shape-$name-dawn.png"
  sleep 10
  adb exec-out screencap -p > "shot-shape-$name-ringing.png"
  # The preview stops itself after ten seconds of ringing: then Mattina puts the morning together
  sleep 12
  adb exec-out screencap -p > "shot-shape-$name-mattina.png"
  bash tools/accordo.sh check "$name"
  adb shell am force-stop $PKG; sleep 1

  # Cronografo (23 Nov 2026): two timers running (the second in the register at 9), the stopwatch
  # with laps, and nothing set (the drums). The dial and both pushers must sit inside the view.
  for c in "timers running timer" "stopwatch running stopwatch" "set empty timer"; do
    set -- $c
    adb shell run-as $PKG rm -f files/chrono-layout.json
    adb shell am start -S -n $PKG/.CronografoActivity --es demo "$2" --es face "$3"; sleep 5
    adb exec-out screencap -p > "shot-shape-$name-chrono-$1.png"
    json=$(adb shell run-as $PKG cat files/chrono-layout.json 2>/dev/null)
    python3 - "Cronografo $1, $name" "$json" <<'PY' | tee -a shapes.txt
import sys, json
name = sys.argv[1]
try: d = json.loads(sys.argv[2])
except Exception: print(f"::error::{name}: no layout recorded"); sys.exit(0)
vw, vh = d["view"]; ox, oy = d["origin"]; bad = []
for k in ("dial", "pusher-top", "pusher-bottom"):
    if k not in d["parts"]: bad.append(f"{k} not shown"); continue
    l, t, r, b = d["parts"][k]; l -= ox; r -= ox; t -= oy; b -= oy
    if l < 0 or t < 0 or r > vw or b > vh: bad.append(f"{k} at {[l, t, r, b]} leaves the view {vw}x{vh}")
print(("::error::" if bad else "::notice::") + f"{name}: " + ("; ".join(bad) if bad else f"dial and pushers in view {vw}x{vh}"))
PY
  done
  # Hand a timer over as an assistant would (SET_TIMER, five minutes, labelled)
  adb shell am start -a android.intent.action.SET_TIMER --ei android.intent.extra.alarm.LENGTH 300 --es android.intent.extra.alarm.MESSAGE "Tea" -n $PKG/.CronografoActivity; sleep 4
  adb exec-out screencap -p > "shot-shape-$name-chrono-set-timer.png"
  adb shell am start -S -n $PKG/.CronografoActivity --es demo empty; sleep 2
  adb shell am force-stop $PKG; sleep 1
done

adb shell settings put global heads_up_notifications_enabled 1
adb shell settings put system user_rotation 0
adb shell wm size reset; adb shell wm density reset
sleep 3
