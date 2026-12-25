#!/usr/bin/env bash
# Flex mode (25 Dec 2026): Sveglia half-folded, the crease across. First with a real hinge (an emulated
# foldable): the bedside clock and its tray, an alarm that a tap can't stop and a hold can, Cronografo
# and the screen saver; flat again, each goes back. Then the Fold's own main screen size, turned, with a
# stand-in crease, for the pictures and the fit.
set +e
PKG=com.cerniera.sveglia; FAIL=0
mkdir -p shots; out=shots/flex.txt; : > $out
note() { echo "::notice::flex $*" | tee -a $out; }
fail() { echo "::error::flex $*" | tee -a $out; }
for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 40
adb install -r "$(ls app/build/outputs/apk/debug/*.apk | head -1)"
adb shell settings put global hide_error_dialogs 1
adb shell settings put secure immersive_mode_confirmations confirmed
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS
adb shell appops set $PKG USE_FULL_SCREEN_INTENT allow; adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell settings put system accelerometer_rotation 0
adb shell am force-stop com.google.android.apps.nexuslauncher; adb shell input keyevent KEYCODE_HOME; sleep 5
adb logcat -c

# A foldable has two displays, and screencap then prints a warning ahead of the picture
shot() { adb exec-out screencap -p </dev/null | python3 -c "import sys;b=sys.stdin.buffer.read();i=b.find(b'\\x89PNG');sys.stdout.buffer.write(b[max(i,0):])" > shots/$1.png; }
seed() {  # one alarm at 07:00 every day; "none" for no alarm
  adb shell am force-stop $PKG </dev/null; adb shell run-as $PKG mkdir -p shared_prefs </dev/null
  local a='[{&quot;id&quot;:1,&quot;h&quot;:7,&quot;m&quot;:0,&quot;days&quot;:[1,2,3,4,5,6,7],&quot;label&quot;:&quot;&quot;,&quot;dawn&quot;:20,&quot;on&quot;:true}]'; [ "$1" = none ] && a='[]'
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"alarms\">$a</string></map>" | adb exec-in run-as $PKG sh -c "cat > shared_prefs/sveglia.xml"
  adb shell run-as $PKG rm -f shared_prefs/cronografo.xml /data/user_de/0/$PKG/shared_prefs/cronografo.xml </dev/null
}
stored() { adb shell run-as $PKG cat /data/user_de/0/$PKG/shared_prefs/sveglia.xml </dev/null | tr -d '\r' | sed 's/&quot;/"/g'; }
lay() { timeout 15 adb shell run-as $PKG cat files/flex-layout.json 2>/dev/null </dev/null; }
get() { lay | python3 -c "import sys,json;d=json.load(sys.stdin);v=d$1;print(*v) if isinstance(v,list) else print(v)" 2>/dev/null; }
becomes() { for i in $(seq 1 ${3:-14}); do [ "$(get "['screen']")/$(get "['flex']")" = "$1/$2" ] && return 0; sleep 0.5; done; return 1; }
has() { for i in $(seq 1 14); do get "['parts']['$1']" | grep -q '[0-9]' && return 0; sleep 0.4; done; return 1; }
lost() { for i in $(seq 1 24); do [ -z "$(get "['parts']['$1']")" ] && return 0; sleep 0.5; done; return 1; }
mid() { get "['parts']['$1']" | awk '{print int(($1+$3)/2), int(($2+$4)/2)}'; }
tap() { local m; m=$(mid "$1"); [ -n "$m" ] || { fail "$1 isn't there to touch"; return; }; adb shell input tap $m </dev/null; }
press() { local m; m=$(mid "$1"); [ -n "$m" ] || { fail "$1 isn't there to hold"; return; }; adb shell input swipe $m $m 1400 </dev/null; }
clear_() { adb shell am force-stop $PKG </dev/null; adb shell run-as $PKG rm -f files/flex-layout.json </dev/null; }
main() { clear_; adb shell am start -W -n $PKG/.MainActivity "$@" >/dev/null </dev/null; }
chrono() { clear_; adb shell am start -W -n $PKG/.CronografoActivity "$@" >/dev/null </dev/null; }
touch_low() { local v; v=$(get "['view']"); set -- $v; adb shell input tap $(($1/2)) $(($2*4/5)) </dev/null; }
check() {  # NAME  parts that must be there...
  python3 - "$(lay)" "$@" <<'PY' | tee -a $out
import sys,json
name=sys.argv[2]; bad=[]
try: d=json.loads(sys.argv[1])
except Exception: print(f"::error::flex {name}: no layout recorded"); sys.exit()
if not d["flex"]: print(f"::error::flex {name}: not in flex mode"); sys.exit()
dp=d["density"]; top,bot=d["crease"]; w,h=d["view"]; P=d["parts"]
for k in sys.argv[3:]:
  if k not in P: bad.append(f"{k} is missing")
for k,(l,t,r,b) in P.items():
  if k.startswith("high") and b>top: bad.append(f"{k} ends at {b}, the crease is at {top}")
  if k.startswith("low") and t<bot+16*dp: bad.append(f"{k} starts at {t}, the crease is at {bot}")
  if l<0 or r>w or b>h or t<0: bad.append(f"{k} leaves the glass: {[l,t,r,b]} in {w}x{h}")
  if min(r-l,b-t)<47.5*dp: bad.append(f"{k} is under 48dp")
K=[k for k in P if k.startswith("low")]
for i,a in enumerate(K):
  for b in K[i+1:]:
    A,B=P[a],P[b]
    if min(A[2],B[2])-max(A[0],B[0])>0 and min(A[3],B[3])-max(A[1],B[1])>0: bad.append(f"{a} and {b} overlap")
print(("::error::" if bad else "::notice::")+f"flex {name}: "+("; ".join(bad) if bad else f"{len(P)} parts, all clear of the crease"))
PY
}
hinge() { adb emu sensor set hinge-angle0 $1 >/dev/null 2>&1; }

awake() { adb shell dumpsys activity activities </dev/null | grep -q "ResumedActivity.*WakeActivity"; }
# During a dawn, one blind touch where "I'm awake: skip the alarm" waits: it may only bring it up
blind() {
  main --es open preview; sleep 7; awake || { fail "$1: no dawn to touch"; return 2; }
  set -- "$1" $(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*' | tr x ' '); local w=$3 h=$2   # turned: the sides swap
  adb shell input tap $((w/2)) $((h - 200)) </dev/null; sleep 1.5; awake
}

# ==== a real hinge, the crease across ====
hinge 180; adb shell settings put system user_rotation 1; sleep 3
{ adb shell cmd device_state print-states; adb shell wm size; adb shell wm density; adb emu sensor get hinge-angle0; } > shots/hinge.txt 2>&1 </dev/null

# -- the bedside clock
seed; main --es open bedside --es night QUIET; sleep 5; shot bedside-flat
hinge 90; becomes bedside True && note "bedside: half-folded" || fail "bedside: the hinge never put it in flex mode (see hinge.txt)"
sleep 1; shot bedside-half
touch_low; has "low drum" && note "a touch raises the tray" || fail "a touch didn't raise the tray"
shot bedside-tray; check "bedside tray" "low drum" "low set" "low skip" "low done" "low timer 5" "low timer 45"
stored | grep -q deroga && fail "raising the tray changed the alarm"
lost "low drum" && note "left alone, the tray sinks" || fail "the tray never sank"
sleep 1; shot bedside-half-again
# The drum: roll it, and nothing changes until its key is pressed
touch_low; has "low drum"; D=$(get "['parts']['low drum']"); set -- $D
[ -n "$4" ] && adb shell input swipe $((($1+$3)*5/10)) $(($2+($4-$2)*3/4)) $(($1+($3-$1)*2/10)) $(($2+($4-$2)*3/4)) 900 </dev/null; sleep 1; shot bedside-rolled
stored | grep -q deroga && fail "rolling alone changed the alarm" || note "rolling alone changes nothing"
tap "low set"; sleep 1.5; shot bedside-set
stored | grep -q '"deroga":{"d":"[-0-9]*","m":[0-9]' && note "set: tomorrow alone is moved ($(stored | grep -o '"deroga":{[^}]*}'))" || fail "Ring at didn't set the day"
stored | grep -q '"h":7,"m":0' || fail "the repeating alarm itself changed"
sleep 1; touch_low; has "low back"; tap "low back"; sleep 1.5
stored | grep -q deroga && fail "Back to 07:00 left an exemption" || note "back to the usual time"
# Not at all: a tap does nothing, a hold does
has "low skip"; tap "low skip"; sleep 0.6; shot bedside-skip-tapped; sleep 0.6
stored | grep -q deroga && fail "a tap let the alarm off" || note "a tap on Not at all does nothing"
touch_low; has "low skip"; press "low skip"; sleep 1.5; shot bedside-skipped
stored | grep -q '"m":-1' && note "held, it lets the day off" || fail "holding Not at all did nothing"
# A timer from the bedside
sleep 9; touch_low; has "low timer 10"; tap "low timer 10"; sleep 2; shot bedside-timer
adb shell run-as $PKG cat /data/user_de/0/$PKG/shared_prefs/cronografo.xml </dev/null | grep -q '600000' && note "a touch starts a ten minute timer" || fail "the timer didn't start"
check "bedside timer" "low timer more" "low timer end" "low done"
hinge 180; becomes bedside False && note "flat again: the bedside clock is as it was" || fail "flat again but still in flex mode"
sleep 1; shot bedside-flat-again
hinge 100; sleep 0.15; hinge 180; saw=0; for i in 1 2 3 4 5 6; do [ "$(get "['flex']")" = True ] && saw=1; sleep 0.3; done
[ $saw = 1 ] && fail "a quick pass through half open showed flex mode" || note "a quick pass through half open changes nothing"

# -- the dawn, flat: a control that can't be seen can't be pressed
seed; blind "dawn, flat" && note "dawn, flat: a blind touch only brings the button up" || fail "dawn, flat: a blind touch skipped the alarm"
shot dawn-flat-touched; sleep 6; shot dawn-flat; clear_

# -- an alarm, ringing
seed; hinge 90; sleep 2; main --es open ring
becomes ringing True 30 && note "ringing half-folded: the keys are out" || fail "ringing: no keys"
sleep 0.5; shot ringing-half; check "ringing" "low snooze" "low stop"
tap "low stop"; sleep 0.5; shot ringing-stop-tapped; sleep 1
[ "$(get "['screen']")" = ringing ] && adb shell dumpsys activity activities </dev/null | grep -q "ResumedActivity.*WakeActivity" && note "a tap on Stop doesn't stop it" || fail "a tap stopped the alarm"
press "low stop"; becomes mattina True 10 && note "held, Stop stops it, and Mattina follows" || fail "holding Stop didn't stop it"
sleep 2; shot mattina-half
# Half-folded when it rang, then opened flat: the hinge has moved, so it stops
seed; main --es open ring; becomes ringing True 30; sleep 1
adb shell dumpsys notification --noredact </dev/null | grep -A3 "pkg=$PKG" | grep -o "channel=[a-z-]*" | head -2 | tr '\n' ' ' | tee -a $out; echo | tee -a $out
hinge 180; sleep 2.5; shot ringing-opened; adb shell dumpsys media.audio_flinger >/dev/null 2>&1
adb shell dumpsys activity services $PKG </dev/null | grep -q "RingService" && fail "opened flat while ringing: still ringing" || note "opened flat while ringing: it stops"
hinge 90; sleep 2
seed; main --es open ring; becomes ringing True 30; tap "low snooze"; sleep 2
adb shell dumpsys activity activities </dev/null | grep -q "ResumedActivity.*WakeActivity" && fail "Snooze left it ringing" || note "one touch snoozes"
stored | grep -q -i snooze && note "nine minutes more are booked"
seed; main --es open preview; sleep 8; shot dawn-half; touch_low; sleep 0.2
V=$(adb shell wm size | tail -1); becomes dawn True 10 || { adb shell input tap 900 1800 </dev/null; becomes dawn True 10; }
shot dawn-half-touched; check "dawn, touched" "low stop"; clear_

# -- Cronografo
hinge 180; sleep 1; chrono --es demo empty --es face timer; sleep 3; shot chrono-flat
hinge 90; becomes cronografo True && note "Cronografo: half-folded" || fail "Cronografo never went into flex mode"
sleep 1; shot chrono-half-empty; check "Cronografo, nothing set" "high dial" "low top" "low bottom" "low bench"
tap "low top"; sleep 2; shot chrono-half-started
chrono --es demo running --es face timer; becomes cronografo True; sleep 1; shot chrono-half-running; check "Cronografo, two timers" "high dial" "low top" "low bottom" "low bench"
chrono --es demo running --es face stopwatch; becomes cronografo True; sleep 1; shot chrono-half-watch; tap "low bottom"; sleep 1.5; shot chrono-half-lap
check "Cronografo, laps" "high dial" "low top" "low bottom" "low bench"
hinge 180; becomes cronografo False && note "flat again: Cronografo is as it was" || fail "Cronografo stayed in flex mode"
sleep 1; shot chrono-flat-again; adb shell am force-stop $PKG

# -- every page drawn is let go again: the views alive after many redraws, once the memory is swept
views() { local p; p=$(adb shell pidof $PKG | tr -d '\r'); for i in 1 2 3; do adb shell run-as $PKG kill -10 $p </dev/null; sleep 1; done; adb shell dumpsys meminfo $PKG </dev/null | tr -d '\r' | grep -o ' Views: *[0-9]*' | head -1 | grep -o '[0-9][0-9]*'; }
kept() { local a b; a=$(views); for i in $(seq 1 12); do eval "$2" </dev/null >/dev/null 2>&1; sleep 0.7; done; sleep 2; b=$(views)
  case "$a/$b" in */|/*|*[!0-9/]*) fail "$1: the views couldn't be counted ('$a', '$b')"; return;; esac
  [ "$b" -lt $((a * 2 + 60)) ] && note "$1: $a views, $b after twelve redraws" || fail "$1: pages are kept in memory, $a views, then $b"; }
hinge 180; sleep 1; chrono --es demo running --es face stopwatch; sleep 4
W=$(adb shell wm size | tail -1 | grep -o '[0-9]*x[0-9]*'); L=$(adb shell run-as $PKG cat files/chrono-layout.json </dev/null | python3 -c "import sys,json;print(*json.load(sys.stdin)['parts']['pusher-bottom'])")
set -- $L; X=$((($1+$3)/2)); Y=$((($2+$4)/2)); kept "Cronografo, a lap at a time" "adb shell input tap $X $Y"
seed; main; sleep 4; N=0; kept "the main page, light and dark in turn" 'N=$((1-N)); [ $N = 1 ] && adb shell cmd uimode night yes || adb shell cmd uimode night no'
adb shell cmd uimode night no; sleep 1; adb shell am force-stop $PKG

# -- the screen saver
hinge 180; seed; adb shell run-as $PKG rm -f files/flex-layout.json files/dream.txt
adb shell settings put secure screensaver_enabled 1; adb shell settings put secure screensaver_components $PKG/.Nightstand
adb root >/dev/null; sleep 4; adb wait-for-device; hinge 180; { adb shell cmd dreams start-dreaming; adb shell dumpsys dreams | head -30; } > shots/dream.txt 2>&1; sleep 6; shot dream-flat
adb shell run-as $PKG cat files/dream.txt >> $out 2>&1
hinge 90; becomes screensaver True && note "the screen saver knows it is half-folded" || fail "the screen saver never learnt the posture"
sleep 1; shot dream-half; hinge 180; becomes screensaver False && note "and flat again" ; sleep 1; shot dream-flat-again
adb shell cmd dreams stop-dreaming; adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard; sleep 2; adb shell am force-stop $PKG

# ==== half open like a book: nothing changes ====
adb shell settings put system user_rotation 0; sleep 2; seed; main --es open bedside; sleep 3; hinge 90; sleep 3; shot bedside-book
[ "$(get "['flex']")" = True ] && fail "a book posture went into flex mode" || note "half open like a book: as it always was"
hinge 180; sleep 2

# ==== the Fold's main screen, turned ====
adb shell wm density 280; adb shell wm size 1503x1568; adb shell settings put system user_rotation 1; sleep 4
for n in QUIET SKY TIDE; do seed; main --es flex half --es open bedside --es night $n; becomes bedside True; sleep 1.5; shot fold-bedside-$n; done
touch_low; has "low drum"; sleep 0.3; shot fold-bedside-tray; check "the Fold: bedside tray" "low drum" "low set" "low skip" "low done" "low timer 5" "low timer 45"
seed none; main --es flex half --es open bedside --es night QUIET; becomes bedside True; touch_low; has "low done"; shot fold-bedside-no-alarm
seed; main --es flex half --es open bedside --es diurno demo; becomes bedside True; sleep 2; shot fold-diurno
for s in QUIET SKY; do hinge 180; seed; main --es flex off --es open bedside --es night $s; sleep 4; shot fold-flat-$s; done
seed; main --es flex half --es open ring; becomes ringing True 30; sleep 0.6; shot fold-ringing; check "the Fold: ringing" "low snooze" "low stop"
M=$(mid "low stop"); set -- $M; adb shell input swipe $1 $2 $1 $2 3000 & sleep 0.9; shot fold-ringing-holding; wait $!; sleep 1; shot fold-mattina
for c in "empty timer" "running timer" "running stopwatch"; do set -- $c
  chrono --es flex half --es demo $1 --es face $2; becomes cronografo True; sleep 1.5; shot fold-chrono-$1-$2; check "the Fold: Cronografo, $1 $2" "high dial" "low top" "low bottom" "low bench"; done
adb shell cmd uimode night yes; sleep 2; chrono --es flex half --es demo running --es face timer; becomes cronografo True; sleep 1.5; shot fold-chrono-dark; adb shell cmd uimode night no
# Large text, as a reader may have set it: nothing cut off, and the keys still where they were
adb shell settings put system font_scale 1.3; sleep 3
seed; main --es flex half --es open bedside --es night QUIET; becomes bedside True; touch_low; has "low drum"; sleep 0.3; shot large-bedside-tray; check "large text: bedside tray" "low drum" "low set" "low skip" "low done"
chrono --es flex half --es demo running --es face timer; becomes cronografo True; sleep 1.5; shot large-chrono; check "large text: Cronografo" "high dial" "low top" "low bottom" "low bench"
seed; main --es flex half --es open ring; becomes ringing True 30; sleep 0.6; shot large-ringing; check "large text: ringing" "low snooze" "low stop"
adb shell settings put system font_scale 1.0; sleep 2
# The cover, turned, has no room for two halves: it stays as it is
adb shell wm density 320; adb shell wm size 823x1920; sleep 3; seed; main --es flex half --es open bedside; sleep 4; shot cover-turned
[ "$(get "['flex']")" = True ] && fail "the turned cover went into flex mode" || note "the turned cover stays as it is"
adb shell settings put system user_rotation 0; adb shell wm size reset; adb shell wm density reset
adb logcat -d > shots/logcat.txt
if grep -A2 "FATAL EXCEPTION" shots/logcat.txt | grep -q "Process: $PKG"; then grep -A 25 "FATAL EXCEPTION" shots/logcat.txt | head -30; fail "crashed"; fi
[ "$(grep -c "redraws" $out)" -ge 2 ] || { echo "::error::flex the memory check never ran"; exit 1; }
grep -q "^::error::" $out && exit 1
exit 0
