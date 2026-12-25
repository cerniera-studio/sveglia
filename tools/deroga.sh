#!/usr/bin/env bash
# Deroga (24 Dec 2026): the next alarm rolled for one day alone. Expects one repeating alarm.
#   deroga.sh              rolls it later, earlier, lets it off and puts it back, each through the
#                          screen, and asks Android itself which alarm is next (not just the app)
#   deroga.sh shape NAME   opens the sheet in the present shape and checks it is whole
PKG=com.cerniera.sveglia
source tools/emu.sh
say() { echo "$1" | tee -a shapes.txt; }
size() { adb exec-out screencap -p | python3 -c "import sys,struct;b=sys.stdin.buffer.read(24);print(*struct.unpack('>II',b[16:24]))"; }
sheet() {
  adb shell run-as $PKG rm -f files/deroga-layout.json
  adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es open deroga >/dev/null
  # The record is written once the sheet has risen, which a slow emulator can take a while over
  for try in $(seq 1 15); do sleep 1; adb shell run-as $PKG ls files/deroga-layout.json 2>/dev/null | grep -q layout && break; done; sleep 1
}
part() { adb shell run-as $PKG cat files/deroga-layout.json 2>/dev/null | python3 -c "import sys,json;print(*json.load(sys.stdin)['parts']['$1'])" 2>/dev/null; }
roll() {  # dx in tenths of the drum's width, along the drum itself
  set -- "$1" $(part drum); [ -n "$5" ] || { say "::error::Deroga: no drum on screen"; return; }
  local y=$(( $3 + ($5 - $3) * 3 / 4 )) mid=$(( ($2 + $4) / 2 )) d=$(( ($4 - $2) * $1 / 20 ))
  adb shell input swipe $((mid - d)) $y $((mid + d)) $y 900; sleep 2
}
# The next alarm clock as Android holds it, in ms: what the lock screen and the wake-up really follow
clock() { adb shell dumpsys alarm | tr -d '\r' | python3 -c "
import sys,re
t=sys.stdin.read(); i=t.find('Next alarm clock information')
m=re.search(r'triggerTime.*?(\d{4}-\d\d-\d\d[ T]\d\d:\d\d)', t[i:i+600]) or re.search(r'user:\d+ pendingSend:\w+ time:(\d+)', t[i:i+600])
print(m.group(1) if m else re.sub(r'\s+',' ',t[i:i+300]))"; }
stored() { adb shell run-as $PKG cat /data/user_de/0/$PKG/shared_prefs/sveglia.xml | tr -d '\r' | sed 's/&quot;/"/g' | grep -o '"deroga":{[^}]*}'; }

if [ "$1" = shape ]; then
  sheet; adb exec-out screencap -p > "shot-shape-$2-deroga.png"
  # In the picture too, not only in the record: with the sheet up, the page beside it is dimmed
  adb exec-out screencap | python3 -c "
import sys,struct
b=sys.stdin.buffer.read(); w,h=struct.unpack('<II',b[:8]); o=len(b)-w*h*4+(h*3//10*w+5)*4
print('::error::Deroga, $2: the sheet is not up in the picture' if b[o]>0xC0 else '::notice::Deroga, $2: the sheet is up')" | tee -a shapes.txt
  python3 - "$2" "$(adb shell run-as $PKG cat files/deroga-layout.json 2>/dev/null)" <<'PY' | tee -a shapes.txt
import sys, json
n = sys.argv[1]
try: d = json.loads(sys.argv[2])
except Exception: print(f"::error::Deroga, {n}: the sheet didn't open"); sys.exit()
vw, vh = d["view"]; ib = d["insets"][3]; ox, oy = d["origin"]; bad = []
for k in ("drum", "skip"):
    if k not in d["parts"]: bad.append(f"{k} not shown"); continue
    l, t, r, b = d["parts"][k]; l -= ox; r -= ox; t -= oy; b -= oy
    if l < 0 or t < 0 or r > vw or b > vh - ib: bad.append(f"{k} at {[l, t, r, b]} leaves the view {vw}x{vh}, bar {ib}")
print(("::error::" if bad else "::notice::") + f"Deroga, {n}: " + ("; ".join(bad) or "the drum and Not at all in view"))
PY
  # The other light, changed with the sheet open: it is drawn again as it was
  adb shell "cmd uimode night yes"; sleep 5; adb exec-out screencap -p > "shot-shape-$2-deroga-dark.png"
  adb shell "cmd uimode night no"; sleep 2
  adb shell am force-stop $PKG
  exit 0
fi

usual=$(clock); say "::notice::Deroga: usual next alarm $usual"
sheet; adb exec-out screencap -p > shot-deroga-sheet.png
roll -4; adb exec-out screencap -p > shot-deroga-later.png
# Turned with the sheet open, the time rolled to must still be there
adb shell settings put system accelerometer_rotation 0; adb shell settings put system user_rotation 1; sleep 5
adb exec-out screencap -p > shot-deroga-later-turned.png
adb shell settings put system user_rotation 0; sleep 5
tap_text "Set"; sleep 2; later=$(clock); adb exec-out screencap -p > shot-deroga-later-set.png
say "::notice::Deroga: rolled later $later $(stored)"
[[ "$later" > "$usual" ]] || say "::error::Deroga: rolled later, but Android's next alarm is $later (usual $usual)"

sheet; roll 7; roll 3; adb exec-out screencap -p > shot-deroga-earlier.png
tap_text "Set"; sleep 2; early=$(clock); adb exec-out screencap -p > shot-deroga-earlier-set.png
say "::notice::Deroga: rolled earlier $early $(stored)"
[[ "$early" < "$usual" ]] || say "::error::Deroga: rolled earlier, but Android's next alarm is $early (usual $usual)"

sheet; set -- $(part skip); adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); sleep 2
off=$(clock); adb exec-out screencap -p > shot-deroga-off.png
say "::notice::Deroga: not at all, next is $off $(stored)"
[[ "${off:0:10}" > "${usual:0:10}" || ( "$off" =~ ^[0-9]+$ && "$off" -gt "$usual" ) ]] || say "::error::Deroga: let off, but Android's next alarm is $off (usual $usual)"

sheet; adb exec-out screencap -p > shot-deroga-off-sheet.png
set -- $(part back); adb shell input tap $(( ($1 + $3) / 2 )) $(( ($2 + $4) / 2 )); sleep 2
again=$(clock); adb exec-out screencap -p > shot-deroga-back.png
[ "$again" = "$usual" ] && [ -z "$(stored)" ] && say "::notice::Deroga: back to $again" || say "::error::Deroga: put back, but Android's next alarm is $again $(stored) (usual $usual)"
