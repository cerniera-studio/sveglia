#!/usr/bin/env bash
# The alarm and timer sheets (24 Dec 2026), through the screen as a thumb does it:
#   1. A time drum dragged DOWN rolls to an earlier number, and the sheet stays (it used to close it)
#   2. The sheet still closes when it is pulled down by its title
#   3. A half-made alarm survives a turn, a fold and unfold, and Android clearing Sveglia from memory
#   4. The same for a new timer in Cronografo
# Leaves the saved alarms as it found them.
PKG=com.cerniera.sveglia
source tools/emu.sh
say() { echo "$1" | tee -a shapes.txt; }
dump() { for t in 1 2 3; do adb shell rm -f /sdcard/ui.xml; adb shell uiautomator dump /sdcard/ui.xml >/dev/null 2>&1; adb shell cat /sdcard/ui.xml 2>/dev/null | grep -q hierarchy && break; sleep 1; done; adb shell cat /sdcard/ui.xml | tr '>' '\n' | tr -d '\r' > ui.txt; }
has() { grep -qF "text=\"$1\"" ui.txt; }
drum() { grep -o "content-desc=\"$1 [^\"]*\"" ui.txt | head -1 | sed "s/content-desc=\"$1 //; s/\"//"; }
box() { grep -F "$1" ui.txt | head -1 | grep -o 'bounds="[^"]*"' | grep -o '[0-9]\+' | tr '\n' ' '; }
tap() { dump; set -- $(box "text=\"$1\""); [ -n "$4" ] && adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); sleep 1.5; }
down() {  # drag down inside the drum called $1, at $2 percent of its width
  local at=$2; set -- $(box "content-desc=\"$1 "); [ -n "$4" ] || return
  local x=$(( $1 + ($3 - $1) * at / 100 )) h=$(( $4 - $2 )); adb shell input swipe $x $(( $2 + h * 25 / 100 )) $x $(( $2 + h * 78 / 100 )) 700; sleep 2; dump
}
turn() { adb shell settings put system user_rotation $1; sleep 4; }
unfold() { adb shell wm density 280; adb shell wm size 1503x1568; sleep 6; adb exec-out screencap -p > "shot-edit-$1.png"; adb shell wm size reset; adb shell wm density reset; sleep 6; }
forget() { adb shell input keyevent HOME; sleep 2; adb shell am kill $PKG; sleep 2; echo "after am kill: $(adb shell pidof $PKG)"; }

adb shell am force-stop $PKG
adb shell run-as $PKG cp /data/user_de/0/$PKG/shared_prefs/sveglia.xml files/edit-before.xml
adb shell settings put system accelerometer_rotation 0; turn 0

# ---- 1. Down is earlier
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 4
tap "Add an alarm"; dump; was=$(drum "Alarm time")
down "Alarm time" 30; now=$(drum "Alarm time"); adb exec-out screencap -p > shot-edit-down.png
if ! has Save; then say "::error::Edit: dragging the hour drum down closed the sheet"
elif [[ "$now" < "$was" ]]; then say "::notice::Edit: dragged down, $was became $now and the sheet stayed"
else say "::error::Edit: dragged down, but the time went from $was to $now"; fi

# ---- 3. A half-made alarm: earlier hour, Saturday too, a 30 minute dawn, a label
has Save || { tap "Add an alarm"; dump; }
time=$(drum "Alarm time"); tap "30 min"; adb shell input swipe 160 560 160 300 500; sleep 1; dump
has "Label (optional)" || { adb shell input swipe 160 560 160 420 500; sleep 1; }
tap "Label (optional)"; adb shell input text Gym; sleep 2; adb exec-out screencap -p > shot-edit-typing.png
turn 1; adb exec-out screencap -p > shot-edit-turned.png; turn 0
dump; has Save && say "::notice::Edit: the sheet is open after a turn" || say "::error::Edit: turning the phone lost the open alarm sheet"
unfold main; dump; has Save && say "::notice::Edit: the sheet is open after unfolding and folding" || say "::error::Edit: folding the phone lost the open alarm sheet"
forget; adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 5
dump; has Save && say "::notice::Edit: the sheet is open after Android cleared Sveglia" || say "::error::Edit: the open alarm sheet was lost when Android cleared Sveglia from memory"
adb exec-out screencap -p > shot-edit-back.png
tap Save; sleep 2
adb shell run-as $PKG cat /data/user_de/0/$PKG/shared_prefs/sveglia.xml | sed 's/&quot;/"/g' | python3 -c "
import sys,re,json
m=re.search(r'name=\"alarms\">(.*?)</string>', sys.stdin.read(), re.S); l=json.loads(m.group(1)) if m else []
a=max(l, key=lambda x:x['id']) if l else {}
got='%02d:%02d dawn %s label %s' % (a.get('h',-1),a.get('m',-1),a.get('dawn'),a.get('label')); want='$time dawn 30 label Gym'
print(('::notice::' if got==want else '::error::')+'Edit: saved '+got+', wanted '+want)" | tee -a shapes.txt

# ---- 2. The title still pulls it down
tap "Add an alarm"; dump; set -- $(box 'text="New alarm"')
[ -n "$4" ] && adb shell input swipe $1 $(( ($2 + $4) / 2 )) $1 $(( $4 + 400 )) 300; sleep 2; dump
has Save && say "::error::Edit: pulling the title down no longer closes the sheet" || say "::notice::Edit: pulled by its title, the sheet closes"

# ---- 4. Cronografo's new timer
adb shell am force-stop $PKG
adb shell am start -W -n $PKG/.CronografoActivity --es face timer --es demo one >/dev/null; sleep 4
dump; for t in 1 2 3 4; do has "Add a timer" && break; adb shell input swipe 160 560 160 200 400; sleep 1.5; dump; done
tap "Add a timer"; tap "10 min"; dump; was=$(drum "Timer length"); down "Timer length" 50; now=$(drum "Timer length")
if ! has Start; then say "::error::Edit: dragging the timer's drum down closed the sheet"
elif [ "$now" != "$was" ]; then say "::notice::Edit: timer dragged down, $was became $now and the sheet stayed"
else say "::error::Edit: the timer's drum didn't move from $was"; fi
has Start || { tap "Add a timer"; dump; now=$(drum "Timer length"); }
turn 1; adb exec-out screencap -p > shot-edit-timer-turned.png; turn 0; unfold timer-main; dump
[ -n "$now" ] && [ "$(drum "Timer length")" = "$now" ] && say "::notice::Edit: the new timer keeps $now after a turn and a fold" || say "::error::Edit: the new timer was lost by a turn or a fold"

# ---- 5. Unfolded, both ways round (Mechack's recording, 24 Dec 2026): each drum dragged down slowly,
# flicked, and held half-way, when the sheet must not have moved under the finger. The launcher's
# taskbar comes and goes at this size and keeps the screen from being read, so the launcher is off.
LAUNCHER=$(adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME | tail -1 | cut -d/ -f1 | tr -d '\r')
adb shell pm disable-user --user 0 "$LAUNCHER" >/dev/null 2>&1
adb shell am force-stop $PKG; adb shell wm density 280
for shape in 1503x1568 1568x1503; do
  adb shell wm size $shape; sleep 5
  adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 5
  tap "Add an alarm"; dump; top=$(box 'text="Save"')
  has Save || { say "::error::Edit, unfolded $shape: the sheet didn't open"; adb exec-out screencap -p > "shot-edit-unfolded-$shape.png"; continue; }
  for part in "Hour 30" "Minute 70"; do
    set -- $part; name=$1; at=$2
    set -- $(box 'content-desc="Alarm time '); x=$(( $1 + ($3 - $1) * at / 100 )); h=$(( $4 - $2 )); a=$(( $2 + h / 5 )); b=$(( $2 + h * 9 / 10 ))
    was=$(drum "Alarm time"); adb shell input swipe $x $a $x $b 1500; sleep 2; dump; slow=$(drum "Alarm time")
    adb shell input swipe $x $a $x $b 120; sleep 2; dump; flick=$(drum "Alarm time")
    # Held: finger down, drawn down past the drum's own foot, and still there while the screen is read
    adb shell input motionevent DOWN $x $a
    for i in 1 2 3 4 5 6 7 8; do adb shell input motionevent MOVE $x $(( a + (b + h / 2 - a) * i / 8 )); done
    dump; mid=$(box 'text="Save"'); adb exec-out screencap -p > "shot-edit-unfolded-$shape-$name.png"
    adb shell input motionevent UP $x $(( b + h / 2 )); sleep 2; dump; held=$(drum "Alarm time")
    got="$name $was, slow $slow, flick $flick, held $held"
    if has Save && [ "$mid" = "$top" ] && [ "$(box 'text="Save"')" = "$top" ] && [ "$slow" != "$was" ] && [ "$flick" != "$slow" ] && [ "$held" != "$flick" ]; then
      say "::notice::Edit, unfolded $shape: $got; the sheet never moved"
    else say "::error::Edit, unfolded $shape: $got; Save at $top, held at ${mid:-nowhere}"; fi
  done
  adb shell am force-stop $PKG
done
adb shell wm size reset; adb shell wm density reset; adb shell pm enable "$LAUNCHER" >/dev/null 2>&1; sleep 5

adb shell am force-stop $PKG
adb shell run-as $PKG cp files/edit-before.xml /data/user_de/0/$PKG/shared_prefs/sveglia.xml
adb shell run-as $PKG rm -f files/edit-before.xml /data/user_de/0/$PKG/shared_prefs/cronografo.xml
adb shell am start -W -n $PKG/.MainActivity >/dev/null; sleep 3
