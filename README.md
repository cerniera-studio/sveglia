# Sveglia

An alarm clock and bedside clock for the Galaxy Z Fold 8 Ultra, built on Cerniera's
[Kit](https://github.com/cerniera-studio/kit) to the Bellezza Necessaria mandate.

- **Dawn first, sound second.** Up to 30 minutes before the alarm, the wake screen rises like a sunrise:
  the sky warms from the horizon and the sun climbs out of the hinge (from the foot of the cover screen,
  or up the crease when open), the screen brightening with it. The sound starts at the alarm's time,
  almost inaudible, and swells over a minute, with a soft vibration after thirty seconds.
- **Fold to stop.** Folding or unfolding the phone stops the alarm. A tap anywhere snoozes for nine minutes.
  During the dawn, a touch offers to skip the alarm if you're already up.
- **One day only (Deroga).** Tap the next alarm to roll it for that day alone: a drum turned left for earlier and
  right for later, or not at all. The dawn, the lock screen and the bedside clock follow it. The repeating alarm is
  never changed, so its usual time is back the next time it is due.
- **Bedside clock.** The time over the night sky, dimmed to the room by the light sensor, drifting a few
  pixels each minute against burn-in. Also available as Android's screen saver while charging.
- **Half-folded (flex mode).** Stood like a small laptop, each screen keeps to the upright half and the flat half is
  for the hand. The bedside clock rests dark until touched, when the next alarm and a timer rise there; a ringing
  alarm lays two large keys there, Snooze at a touch and Stop pressed and held; Cronografo's dial stands above its
  keys, lengths and laps; the screen saver gathers above the crease. In every other posture nothing changes.
- **One forecast for the morning (Accordo).** The line at the ring, Mattina after it and Diurno by day all read
  Cielo's forecast for Cielo's place, in the words of Cielo's glance. Percentages and the source are in settings,
  under Diagnostics. Without Cielo, Sveglia fetches its own from Open-Meteo, and all three read that.
- Alarms survive restarts and clock changes. A one-off alarm switches itself off after it rings.

GitHub Actions builds the APK on every push, runs it on an emulator (a full preview dawn, the ring and a
snooze, on both screen shapes), and publishes each `main` build as a release with `Sveglia.apk`.
