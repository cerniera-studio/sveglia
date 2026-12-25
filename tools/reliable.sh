#!/usr/bin/env bash
# Whether the alarm can be relied on (25 Dec 2026): what happens when things go wrong around it. A sound
# that has gone, Sveglia closed in the middle of a ring, two alarms at once, a snooze beside another
# alarm, a preview when a real one comes due, and a phone that restarted itself and was never unlocked.
set +e
PKG=com.cerniera.sveglia; DE=/data/user_de/0/$PKG/shared_prefs; out=reliable.txt; : > $out
note() { echo "::notice::$*" | tee -a $out; }
fail() { echo "::error::$*" | tee -a $out; }
shot() { adb exec-out screencap -p > shot-reliable-$1.png </dev/null; }
root() { adb root >/dev/null 2>&1; sleep 3; adb wait-for-device; }
prefs() { adb shell cat $DE/${1:-sveglia}.xml </dev/null 2>/dev/null | tr -d '\r' | sed 's/&quot;/"/g'; }
serving() { adb shell dumpsys activity services $PKG </dev/null | grep -q "ServiceRecord.*RingService"; }
heard() { adb shell dumpsys audio </dev/null | grep "AudioPlaybackConfiguration" | grep "USAGE_ALARM" | grep -q "state:started"; }
sounds() { for i in $(seq 1 ${1:-20}); do serving && heard && return 0; sleep 1; done; return 1; }
quiet() { for i in $(seq 1 ${1:-15}); do serving || return 0; sleep 1; done; return 1; }
tell() { adb shell am startservice -n $PKG/.RingService -a $PKG.$1 >/dev/null 2>&1 </dev/null; }
# seed ALARMS: written to the old place, as an update from an earlier build finds it
seed() {
  adb shell am force-stop $PKG </dev/null
  printf '%s' "<?xml version='1.0' encoding='utf-8' standalone='yes' ?><map><string name=\"alarms\">[$(echo "$1" | sed 's/"/\&quot;/g')]</string></map>" > /tmp/seed.xml
  adb push /tmp/seed.xml /data/local/tmp/seed.xml >/dev/null; adb shell chmod 644 /data/local/tmp/seed.xml
  adb shell "run-as $PKG mkdir -p shared_prefs; cat /data/local/tmp/seed.xml | run-as $PKG sh -c 'cat > shared_prefs/sveglia.xml'" </dev/null
  adb shell am start -W -n $PKG/.MainActivity $2 >/dev/null 2>&1 </dev/null
}
at() { adb shell "date -d @$(( $(adb shell date +%s </dev/null | tr -d '\r') + $1 * 60 )) '+%H %M'" </dev/null | tr -d '\r'; }  # MINUTES from now
alarm() { set -- $1 $2 $3 "$4" "$5"; echo "{\"id\":$1,\"h\":$((10#$2)),\"m\":$((10#$3)),\"days\":[$4],\"label\":\"\",\"dawn\":0,\"on\":true$5}"; }
DAILY=1,2,3,4,5,6,7
on() { prefs | python3 -c "import sys,re,json;t=sys.stdin.read();a=json.loads(re.search(r'name=\"alarms\">(.*?)</string>',t).group(1));print([x['on'] for x in a if x['id']==$1][0])"; }
wait_minute() { sleep $(( 60 - $(adb shell date +%S </dev/null | tr -d '\r' | sed 's/^0//') )); }

for i in $(seq 1 60); do [ "$(adb shell getprop sys.boot_completed | tr -d '\r')" = 1 ] && break; sleep 2; done; sleep 20
root; adb install -r Sveglia.apk
adb shell pm grant $PKG android.permission.POST_NOTIFICATIONS; adb shell appops set $PKG USE_FULL_SCREEN_INTENT allow; adb shell appops set $PKG SYSTEM_ALERT_WINDOW allow
adb shell settings put global hide_error_dialogs 1; adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard; adb logcat -c

# -- the alarms are carried across to the store that can be read before the first unlock
seed "$(alarm 1 07 00 $DAILY)"; sleep 4
prefs | grep -q '"h":7' && ! adb shell run-as $PKG ls shared_prefs </dev/null | grep -q sveglia.xml && note "an earlier build's alarms are carried across" || fail "the alarms weren't carried across"

# -- every word keeps its face, whatever hands it another
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity --es open faces >/dev/null </dev/null; sleep 5
F=$(adb shell run-as $PKG cat files/faces.txt </dev/null | tr -d '\r'); set -- $F
[ -n "$2" ] && [ "$2" -gt 10 ] && [ "$3" = 0 ] && note "faces: $2 of $1 words were given the phone's font, $3 kept it" || fail "faces: $F"
shot faces

# -- a report from a failure is shown, not drawn over
adb shell am force-stop $PKG; adb shell run-as $PKG sh -c "'echo test > files/crash.txt'" </dev/null; adb shell am start -W -n $PKG/.MainActivity >/dev/null </dev/null; sleep 4
adb shell uiautomator dump /sdcard/u.xml >/dev/null; adb shell cat /sdcard/u.xml | grep -q "Closed unexpectedly" && note "a failure's report is shown" || fail "a failure's report is drawn over"
adb shell run-as $PKG rm -f files/crash.txt </dev/null

# -- the page stands where it was left
adb shell am force-stop $PKG; adb shell am start -W -n $PKG/.MainActivity >/dev/null </dev/null; sleep 3
where() { adb shell uiautomator dump /sdcard/u.xml >/dev/null </dev/null; adb shell cat /sdcard/u.xml </dev/null | tr '>' '\n' | grep -o 'text="[A-Za-z][^"0-9]*".*bounds="[^"]*"' | sed 's/ resource-id.* bounds=/ /' | tail -4 | tr '\n' ' '; }
H=$(adb shell wm size | tr -d '\r' | sed 's/.*x//'); W=$(adb shell wm size | tr -d '\r' | sed 's/.* \([0-9]*\)x.*/\1/')
Z=$(where); for i in 1 2; do adb shell input swipe $((W/2)) $((H*7/10)) $((W/2)) $((H*3/10)) 400 </dev/null; sleep 1; done; sleep 1
A=$(where); adb shell input keyevent KEYCODE_HOME; sleep 2; adb shell am start -n $PKG/.MainActivity >/dev/null </dev/null; sleep 3; B=$(where)
[ "$A" = "$Z" ] && fail "the test didn't scroll the page"
[ -n "$A" ] && [ "$A" = "$B" ] && note "the page is where it was left ($A)" || fail "the page moved: '$A', then '$B'"

# -- a phone sound that has gone gives way to Sveglia's own
adb logcat -c; seed "$(alarm 1 07 00 $DAILY ',"sound":"content://media/external/audio/media/999999"')" "--es open ring"
sounds && adb logcat -d | grep -q "wouldn't play" && note "a sound that has gone: Sveglia's own is heard" || fail "a sound that has gone: silence"
# -- closed in the middle of the ring, it comes back
adb shell kill -9 $(adb shell pidof $PKG | tr -d '\r') </dev/null; sleep 2; serving && fail "the test didn't close Sveglia"
S=$(date +%s); sounds 150 && note "closed while ringing: it rings again after $(( $(date +%s) - S )) seconds" || fail "closed while ringing: it never came back"
tell STOP; quiet && note "and Stop still stops it" || fail "Stop didn't stop it"
prefs | grep -q ringing_id && fail "stopped, but a ring is still owed" || note "nothing more is owed"

# -- two alarms for the same minute are one ring; a one-off among them is spent
wait_minute; T=$(at 1); seed "$(alarm 1 $T $DAILY),$(alarm 2 $T '')"; sounds 90 || fail "twins: no ring"; sleep 1; tell STOP; quiet
[ "$(on 1)/$(on 2)" = "True/False" ] && note "two at once: the one-off is spent, the daily one stays" || fail "two at once: $(on 1)/$(on 2)"
# -- a snooze outlives another alarm
wait_minute; T=$(at 1); U=$(at 2); seed "$(alarm 1 $T $DAILY),$(alarm 2 $U $DAILY)"; sounds 90 || fail "snooze: no ring"; tell SNOOZE; quiet
sounds 90 && note "the next alarm rings a minute after the one before was snoozed" || fail "the second alarm didn't ring"; tell STOP; quiet
prefs | grep -q 'name="snooze_id" value="1"' && note "stopping it leaves the first one's snooze" || fail "the snooze was lost"
# -- one still sounding doesn't hold back the next, and is done with
wait_minute; T=$(at 1); U=$(at 2); seed "$(alarm 1 $T ''),$(alarm 2 $U $DAILY)"; sounds 90; sleep 62; sounds 10 && [ "$(on 1)" = False ] && note "a second alarm takes over from one left ringing" || fail "a second alarm was held back by the first ($(on 1))"; tell STOP; quiet
# -- a real alarm in the middle of a preview isn't stopped by it
wait_minute; T=$(at 1); seed "$(alarm 1 $T $DAILY)"; sleep $(( 40 - $(adb shell date +%S | tr -d '\r' | sed 's/^0//') )); adb shell am force-stop nothing; adb shell am start -S -n $PKG/.MainActivity --es open preview >/dev/null </dev/null
sounds 40; sleep 38; serving && heard && note "a real alarm outlasts the preview it interrupts" || fail "the preview stopped a real alarm"; tell STOP; quiet

# -- the phone restarts itself and nobody unlocks it
adb shell locksettings set-pin 1234 >/dev/null
T=$(at 1); U=$(at 6); seed "$(alarm 1 $T ''),$(alarm 2 $U $DAILY)"; sleep 2
# and a timer due three minutes from now, while it is still locked
adb shell am start -W -a android.intent.action.SET_TIMER -p $PKG --ei android.intent.extra.alarm.LENGTH 180 --ez android.intent.extra.alarm.SKIP_UI true >/dev/null 2>&1 </dev/null; sleep 3; prefs cronografo | grep -q '"end":1' || fail "the test didn't start a timer"; prefs > before.xml
adb reboot; sleep 25; adb wait-for-device; for i in $(seq 1 90); do [ "$(adb shell getprop sys.boot_completed 2>/dev/null | tr -d '\r')" = 1 ] && break; sleep 2; done
root; adb shell dumpsys user </dev/null | grep -i "State:" | head -2 | tee -a $out
adb shell dumpsys user </dev/null | grep -q "RUNNING_LOCKED" || fail "the phone wasn't locked after its restart, so this proves nothing"
sounds 90 && note "due while it restarted: it rings as soon as the phone is up, still locked" || fail "restarted and locked: the alarm was missed"
sleep 6; shot locked-ringing; adb shell uiautomator dump /sdcard/u.xml >/dev/null </dev/null; adb shell cat /sdcard/u.xml </dev/null | grep -q 'Dry\|Rain\|shower\|Snow' && fail "locked: it guesses at the weather" || note "and says nothing of the weather it can't know"; tell STOP; quiet; [ "$(on 1)" = False ] && note "and the one-off is spent" || fail "locked: the one-off is still on"
timing() { adb shell dumpsys activity services $PKG </dev/null | grep -q "ServiceRecord.*TimerRing"; }
for i in $(seq 1 200); do timing && heard && break; sleep 1; done; timing && heard && note "a timer set before the restart rings on time, still locked" || fail "locked: the timer didn't ring"
sleep 2; shot locked-timer; adb shell am startservice -n $PKG/.TimerRing -a $PKG.TIMER_STOP >/dev/null 2>&1 </dev/null
sounds 330 && note "the next alarm rings on time, still locked" || fail "locked: the next alarm didn't ring"
tell SNOOZE; quiet; prefs | grep -q snooze_id && note "and can be snoozed" || fail "locked: no snooze"
adb shell input keyevent KEYCODE_WAKEUP; adb shell wm dismiss-keyguard; sleep 2; adb shell input text 1234; adb shell input keyevent KEYCODE_ENTER; sleep 6
adb shell locksettings clear --old 1234 >/dev/null
adb shell am start -W -n $PKG/.MainActivity >/dev/null </dev/null; sleep 4; shot after-unlock
[ "$(on 1)/$(on 2)" = "False/True" ] && note "unlocked: the alarms are as they were left" || fail "unlocked: $(on 1)/$(on 2)"

adb logcat -d > reliable-log.txt
grep -A 25 "FATAL EXCEPTION" reliable-log.txt | grep -q "Process: $PKG" && { grep -A 25 "FATAL EXCEPTION" reliable-log.txt | head -40; fail "it crashed"; }
grep -q "^::error::" $out && exit 1
[ "$(grep -c '^::notice::' $out)" -ge 20 ] || { echo "::error::only $(grep -c '^::notice::' $out) checks ran"; exit 1; }
