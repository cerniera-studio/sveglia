#!/usr/bin/env bash
# Accordo (22 Dec 2026): the real Cielo installed beside Sveglia, holding an invented wet day for a
# place that isn't Sveglia's own, and one long-named event in the diary. Then the ringing line and
# Mattina must say the same thing about the sky, from Cielo, for Cielo's place.
#
#   accordo.sh install      Cielo's newest main build, and the diary's event (once)
#   accordo.sh seed         Cielo's place and forecast, fetched "now" (before each preview)
#   accordo.sh check NAME   after Mattina: compares what each said (files/accordo.json)
PKG=com.cerniera.sveglia
CIELO=com.fergusonconsultancy.cielo

case "$1" in
install)
  curl -sfL -o Cielo.apk https://github.com/cerniera-studio/cielo/releases/latest/download/Cielo.apk || { echo "::error::Accordo: Cielo's build didn't download" | tee -a shapes.txt; exit 0; }
  adb install -r Cielo.apk
  # Four hours ahead, or late this evening (the line only names today's first event)
  now=$(adb shell date +%s | tr -d '\r'); late=$(( now - now % 86400 + 86400 - 600 )); start=$(( now + 4 * 3600 ))
  [ "$start" -gt "$late" ] && start=$late; start=$(( start * 1000 ))
  adb shell "content insert --uri 'content://com.android.calendar/calendars?caller_is_syncadapter=true&account_name=test&account_type=LOCAL' --bind account_name:s:test --bind account_type:s:LOCAL --bind name:s:test --bind calendar_displayName:s:test --bind calendar_color:i:255 --bind calendar_access_level:i:700 --bind ownerAccount:s:test --bind visible:i:1 --bind sync_events:i:1" || true
  id=$(adb shell "content query --uri content://com.android.calendar/calendars --projection _id" | grep -o '_id=[0-9]*' | tail -1 | cut -d= -f2)
  adb shell "content insert --uri content://com.android.calendar/events --bind calendar_id:i:${id:-1} --bind title:s:'Arsenal Women v Manchester City' --bind dtstart:l:$start --bind dtend:l:$((start + 7200000)) --bind eventTimezone:s:UTC --bind eventLocation:s:'Emirates Stadium'" || true
  ;;
seed)
  adb shell am force-stop $CIELO
  now=$(adb shell date +%s | tr -d '\r')
  python3 - "$now" > cielo-prefs.xml <<'PY'
import sys, json, datetime as d
from xml.sax.saxutils import escape
now = int(sys.argv[1]); t = d.datetime.fromtimestamp(now, d.timezone.utc)
day = t.replace(hour=0, minute=0, second=0, microsecond=0)
hours = [day + d.timedelta(hours=h - 24) for h in range(24 * 9)]
# A chance of showers in two hours: the longest words there are
wet = (t + d.timedelta(hours=2)).replace(minute=0, second=0, microsecond=0)
f = {"timezone": "UTC", "utc_offset_seconds": 0, "fetched": now * 1000,
     "current": {"time": t.strftime("%Y-%m-%dT%H:%M"), "temperature_2m": 9.0, "weather_code": 3, "is_day": 1},
     "hourly": {"time": [h.strftime("%Y-%m-%dT%H:%M") for h in hours], "temperature_2m": [9.0] * len(hours),
                "weather_code": [61 if h == wet else 3 for h in hours], "is_day": [1] * len(hours),
                "precipitation_probability": [45 if h == wet else 5 for h in hours], "precipitation": [0.4 if h == wet else 0.0 for h in hours]},
     "daily": {"time": [(day + d.timedelta(days=i - 1)).strftime("%Y-%m-%d") for i in range(9)],
               "temperature_2m_max": [11.0] * 9, "temperature_2m_min": [4.0] * 9, "weather_code": [3] * 9}}
place = {"id": "54.000,-1.540", "name": "Harrogate", "detail": "England", "lat": 54.0, "lon": -1.54, "here": False}
q = {'"': "&quot;"}
print("<?xml version='1.0' encoding='utf-8' standalone='yes' ?>\n<map>"
      f"<string name=\"places\">{escape(json.dumps([place]), q)}</string>"
      f"<string name=\"f_54.000,-1.540\">{escape(json.dumps(f), q)}</string>"
      "<boolean name=\"share_rain\" value=\"false\" /></map>")
PY
  adb push cielo-prefs.xml /data/local/tmp/cielo-prefs.xml >/dev/null
  adb shell "run-as $CIELO mkdir -p shared_prefs; cat /data/local/tmp/cielo-prefs.xml | run-as $CIELO sh -c 'cat > shared_prefs/cielo.xml'"
  adb shell run-as $PKG rm -f files/accordo.json
  ;;
check)
  json=$(adb shell run-as $PKG cat files/accordo.json 2>/dev/null)
  python3 - "$2" "$json" <<'PY' | tee -a shapes.txt
import sys, json
name = sys.argv[1]
try: d = json.loads(sys.argv[2])
except Exception: print(f"::error::Accordo, {name}: Mattina recorded nothing"); sys.exit(0)
bad = []
if not d["sky"]: bad.append("Mattina has no sky")
if not d["line"].endswith(f"{d['sky']}, 9°"): bad.append("the two disagree")
if not d["cielo"] or d["place"] != "Harrogate": bad.append(f"the forecast isn't Cielo's for Harrogate ({d['place']}, cielo={d['cielo']})")
if "%" in d["line"] + d["sky"] + d["sub"] or "Cielo" in d["line"] + d["sky"] + d["sub"]: bad.append("a percentage or source is on the morning")
print(("::error::" if bad else "::notice::") + f"Accordo, {name}: ring \"{d['line']}\", Mattina \"{d['sky']}\" / \"{d['sub']}\"" + ("; " + "; ".join(bad) if bad else ""))
PY
  ;;
esac
