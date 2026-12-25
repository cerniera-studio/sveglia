package com.cerniera.sveglia

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.media.RingtoneManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.cerniera.kit.Card
import com.cerniera.kit.ChoiceList
import com.cerniera.kit.Crash
import com.cerniera.kit.Kit
import com.cerniera.kit.Row
import com.cerniera.kit.SECONDARY
import com.cerniera.kit.Screen
import com.cerniera.kit.Segmented
import com.cerniera.kit.Sheet
import com.cerniera.kit.Toggle
import com.cerniera.kit.Tier
import com.cerniera.kit.endValue
import com.cerniera.kit.field
import com.cerniera.kit.pressable
import com.cerniera.kit.primary
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text

/**
 * Sveglia: alarms that wake you with light first. The list of alarms, the next one large at the
 * top, the bedside clock, and only the permissions that still need granting.
 */
private const val ASK_PLACE = 31
private const val ASK_CALENDAR = 32
private const val ASK_SLEEP = 33

class MainActivity : Activity() {
    private var editing: Sheet? = null
    /** The alarm in that sheet while it is added or edited, so a fold, a turn or a return keeps it. */
    private var drafting: Draft? = null
    /** The Deroga sheet while it is open (alarm, and the time under the needle), so a fold or a turn keeps it. */
    private var rolling: Pair<Int, java.time.LocalTime?>? = null
    private lateinit var panes: Panes
    /** The window the page was last drawn for, to tell a fold or a turn from a taskbar's few dp. */
    private var drawnFor: Configuration? = null
    /** A report from the last run is on screen, and nothing is drawn over it until it has been read. */
    private var reporting = false
    /** The line that counts down to the next alarm, and the alarm it counts to, kept true while the page is open. */
    private var counting: android.widget.TextView? = null
    private var countingTo: Any? = null
    private val minute = object : Runnable {
        override fun run() {
            if (editing == null && !reporting) {
                val now = Alarm.now(); val next = Alarms.next(this@MainActivity, now)
                if (key(next, now) != countingTo) render() else counting?.text = countdown(next, now)
            }
            window.decorView.postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 50)
        }
    }
    private fun key(n: Alarms.Next?, now: java.time.ZonedDateTime) = listOf(n?.id, n?.ring, n?.snooze, now.toLocalDate())
    private fun countdown(n: Alarms.Next?, now: java.time.ZonedDateTime) =
        n?.let { Alarm.until(now, it.ring) + (it.dawnStart?.let { d -> " · dawn from %02d:%02d".format(d.hour, d.minute) } ?: "") } ?: "No alarms set"
    private var pickedSound: ((String?) -> Unit)? = null
    /** Last night as a line for the Morning settings, read in the background on each return. */
    private var lastNight: String? = null
    /** The forecast the morning would speak from now (Accordo), read in the background on each return. */
    private var forecast: Accordo.Forecast? = null

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (Crash.show(this, "Sveglia")) { reporting = true; return }
        Kit.follow(this)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        drawnFor = Configuration(resources.configuration)
        Flex.forTests(this)
        render()
        // Back after Android cleared Sveglia from memory: the open sheet first, and nothing opened twice
        if (saved != null) {
            saved.getBundle("draft")?.let { Draft.from(this, it) }?.let { edit(it) }
            saved.getInt("roll", -1).takeIf { it >= 0 }?.let { derogate(it, java.time.LocalTime.of(saved.getInt("rollAt") / 60, saved.getInt("rollAt") % 60)) }
            return
        }
        // For the emulator walk-through: open straight into the dawn preview or the bedside clock
        when (intent?.getStringExtra("open")) {
            "preview" -> {
                // Tests only, debug builds: --es bounds l,t,r,b opens the wake screen in a pop-up window
                if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0)
                    RingService.launchBounds = intent.getStringExtra("bounds")?.split(",")?.mapNotNull { it.trim().toIntOrNull() }
                        ?.takeIf { it.size == 4 }?.let { android.graphics.Rect(it[0], it[1], it[2], it[3]) }
                startForegroundService(Intent(this, RingService::class.java).setAction(RingService.PREVIEW))
            }
            // Tests only, debug builds: the next alarm rings now, by the road a real one takes
            "ring" -> if (Flex.debuggable(this)) Alarms.next(this)?.let { startForegroundService(Intent(this, RingService::class.java).setAction(AlarmReceiver.RING).putExtra("id", it.id)) }
            // Tests only, debug builds: hands every word on the page another face, as the Fold was seen to do,
            // and writes down how many still wear it once the page has been drawn again
            "faces" -> if (Flex.debuggable(this)) window.decorView.postDelayed({
                val words = mutableListOf<android.widget.TextView>()
                fun walk(v: View) { if (v is android.widget.TextView) words += v; if (v is android.view.ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i)) }
                walk(findViewById(android.R.id.content)); words.retainAll { it.isShown }
                words.forEach { it.paint.typeface = android.graphics.Typeface.DEFAULT; it.invalidate() }
                fun wrong() = words.count { it.paint.typeface === android.graphics.Typeface.DEFAULT }
                val before = wrong()
                window.decorView.postDelayed({
                    // Off the glass a word isn't drawn, so it is put right when it next is: scroll it all past
                    words.forEach { it.requestLayout() }
                    window.decorView.postDelayed({ java.io.File(filesDir, "faces.txt").writeText("${words.size} $before ${wrong()}") }, 600)
                }, 600)
            }, 1500)
            // Tests: the next alarm's one-day exemption
            "deroga" -> Alarms.next(this)?.let { derogate(it.id) }
            "bedside" -> {
                // Tests choose the screen saver's style: --es night SKY
                val night = intent.getStringExtra("night")
                night?.let { st -> runCatching { Night.setStyle(this, Night.Style.valueOf(st)) } }
                // --es diurno day|night|demo pins the stand; a night style asked for means the night
                val pin = intent.getStringExtra("diurno") ?: night?.let { "night" }
                startActivity(Intent(this, BedsideActivity::class.java).putExtra(BedsideActivity.EXTRA, pin))
            }
        }
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        val open = editing?.takeIf { !it.closing } ?: return
        drafting?.let { it.place.note(this, open); out.putBundle("draft", it.save()) }
        rolling?.let { (id, at) -> if (at != null) { out.putInt("roll", id); out.putInt("rollAt", at.hour * 60 + at.minute) } }
    }

    /** Coming back from a picker leaves an open sheet as it was. */
    override fun onResume() {
        // The bedside clock keeps to the dark; back here the phone's own light or dark setting holds
        super.onResume(); Kit.follow(this); Alarms.schedule(this)
        if (reporting) return
        if (editing == null) render()
        window.decorView.removeCallbacks(minute); minute.run()
        // While Sveglia is open, the sky follows the phone (never in the background)
        Daylight.follow(this) { moved -> if (moved && editing == null) render() }
        readSleep()
        readForecast()
    }

    override fun onPause() { window.decorView.removeCallbacks(minute); super.onPause() }

    /** Brings the forecast up to date for the settings, and redraws if it moved. */
    private fun readForecast() {
        if (!Morning.showWeather(this)) return
        val app = applicationContext
        fun show(f: Accordo.Forecast?) = runOnUiThread {
            if (isFinishing || (f?.fetched == forecast?.fetched && f?.place == forecast?.place)) return@runOnUiThread
            forecast = f; if (editing == null) render()
        }
        Thread {
            runCatching { show(Accordo.read(app)); Accordo.refresh(app); show(Accordo.read(app)) }
        }.start()
    }

    /** Reads last night off the main thread and redraws if the line changed. */
    private fun readSleep() {
        if (!Sleep.available(this)) return
        val app = applicationContext
        Thread {
            val line = runCatching { Sleep.refresh(app) }.getOrNull()
            runOnUiThread { if (line != lastNight && !isFinishing) { lastNight = line; if (editing == null) render() } }
        }.start()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == ASK_PLACE) Daylight.follow(this) { if (editing == null) render() }
        if (requestCode == ASK_CALENDAR && editing == null) render()
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c); Kit.follow(this)
        if (reporting) return
        val was = drawnFor; drawnFor = Configuration(c)
        val open = editing?.takeIf { !it.closing }
        // Only a taskbar came or went: the page follows that by itself, and isn't drawn again
        if (sameWindow(was, c) && (open != null || panes.wide == (c.screenWidthDp > c.screenHeightDp || c.smallestScreenWidthDp >= 600))) return
        again(open)
    }

    /** Draws the page again. That takes an open sheet with it, so it is put back just as it was. */
    private fun again(open: Sheet?) {
        val alarm = drafting.takeIf { open != null }?.also { it.place.note(this, open!!) }
        val roll = rolling.takeIf { open != null }
        editing = null; drafting = null; rolling = null
        Sounds.stopPreview()
        render()
        alarm?.let { edit(it) }
        roll?.let { (id, at) -> derogate(id, at) }
    }

    private fun render() {
        if (reporting) return
        val at = findViewById<View>(com.cerniera.kit.R.id.kit_screen)?.scrollY ?: 0
        window.statusBarColor = Kit.GROUND; window.navigationBarColor = Kit.GROUND; Legible.bars(this, Kit.dark)
        val s = Screen(this, "Sveglia", "Cerniera · Alarm")
        panes = Panes(this, s)
        val now = Alarm.now()
        val next = Alarms.next(this, now)

        // The next alarm, with its dawn drawn small beside it
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = rounded(Kit.SURFACE, px(26).toFloat(), Kit.HAIRLINE, px(1))
            setPadding(px(22), px(20), px(16), px(14))
        }
        val list = Alarms.all(this)
        // Deroga (24 Dec 2026): the first exemption still to come, and whether it is the next ring
        val exempt = list.mapNotNull { a -> Alarms.standing(this, a, now)?.let { a to it } }.minByOrNull { (a, d) -> d.date.atTime(d.at ?: a.time) }
        val rolled = next != null && !next.snooze && exempt != null && exempt.first.id == next.id && exempt.second.at != null
        val today = now.toLocalDate()
        val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        words.addView(text(when {
            next == null -> "NEXT"
            next.snooze -> "SNOOZED"
            rolled -> "${Deroga.day(next.ring.toLocalDate(), today).uppercase()} ONLY"
            // With a ring let off, say which day the next one is
            exempt != null -> "NEXT · ${Deroga.day(next.ring.toLocalDate(), today).uppercase()}"
            else -> "NEXT"
        }, 11f, Kit.CHAMPAGNE, 500).apply { letterSpacing = 0.22f })
        words.addView(text(next?.let { "%02d:%02d".format(it.ring.hour, it.ring.minute) } ?: "—", 56f, if (rolled) Kit.CHAMPAGNE else Kit.INK, displayFace = true))
        countingTo = key(next, now)
        words.addView(text(countdown(next, now), 14f, Kit.MUTED).apply { tag = SECONDARY }.also { counting = it })
        // The way in: says what it would change, or what is already changed. The whole card opens it too
        var rollBtn: View? = null
        val target = exempt?.first?.id ?: next?.takeIf { !it.snooze }?.id
        if (target != null) {
            val label = when {
                exempt == null -> "Change ${Deroga.day(next!!.ring.toLocalDate(), today)} only"
                rolled -> "Usually ${Deroga.clock(exempt.first.time)}"
                else -> {
                    val (a, d) = exempt; val day = Deroga.onDay(d.date, today)
                    if (d.at == null) "Off $day" else "${Deroga.clock(a.time)} moved to ${Deroga.clock(d.at)} $day"
                }
            }
            rollBtn = text(label, 13.5f, if (exempt != null) Kit.CHAMPAGNE else Kit.INK, 500).apply {
                gravity = Gravity.CENTER; minHeight = px(48)
                // 48 dp to the thumb, 36 to the eye
                background = android.graphics.drawable.InsetDrawable(rounded(if (exempt != null) com.cerniera.kit.withAlpha(Kit.CHAMPAGNE, 0.12f) else 0, px(18).toFloat(),
                    if (exempt != null) com.cerniera.kit.withAlpha(Kit.CHAMPAGNE, 0.5f) else Kit.HAIRLINE, px(1)), 0, px(6), 0, px(6))
                // After the background, which brings its own padding
                setPadding(px(14), px(12), px(14), px(12))
                isClickable = true; pressable()
                setOnClickListener { derogate(target) }
            }
            words.addView(rollBtn, LinearLayout.LayoutParams(-2, -2).apply { topMargin = px(6) })
        }
        next?.takeIf { !it.snooze }?.let { n -> hero.setOnClickListener { derogate(n.id) } }
        hero.addView(words, LinearLayout.LayoutParams(0, -2, 1f))
        hero.addView(ClockView(this).apply { dawn = 0.55f; showTime = false; skyAt = next?.ring?.toInstant()?.toEpochMilli() ?: 0L; background = rounded(0, px(18).toFloat()); clipToOutline = true; outlineProvider = android.view.ViewOutlineProvider.BACKGROUND },
            LinearLayout.LayoutParams(px(if (resources.configuration.screenWidthDp < 360) 64 else 88), px(116)).apply { marginStart = px(8) })
        panes.add(hero, px(22))

        val addBtn = primary("Add an alarm", filled = list.isEmpty()) { edit(null) }
        panes.add(addBtn, px(12))

        // The evening before: tomorrow starts early and nothing covers it, so offer an alarm
        Morning.suggestion(this, now)?.let { sg ->
            val t = "%02d:%02d".format(sg.wake.hour, sg.wake.minute)
            val row = Row(this, "Tomorrow starts at " + sg.event.start.format(java.time.format.DateTimeFormatter.ofPattern("HH:mm")),
                "${sg.event.title} · an alarm at $t?", endValue("Set $t", Kit.CHAMPAGNE)) {
                Alarms.put(this, Alarm(Alarms.newId(this), sg.wake.hour, sg.wake.minute, emptySet(), sg.event.title.take(40), 20, true, Sounds.default(this)))
                Alarms.schedule(this); render()
            }
            panes.add(Card(this).apply { row(row) }, px(12))
        }
        val root = panes.build()

        // How it works (30 Nov 2026): folded, first under the alarm. These notes sat at the foot inside
        // the doctrine card; the doctrine itself now lives on the studio's site only.
        s.add(howItWorks("The drums, the dawn, the sky and the fold", listOf(
            "Setting the time" to "The time drums roll with your finger and settle on the nearest number. The sun is one body with the sky: the whole screen warms as it climbs.",
            "One day only" to "Tap the next alarm to roll it for that day alone: left for earlier, right for later, or not at all. The alarm itself never changes, and its usual time is back the next time it's due, with nothing to undo.",
            "At night and at dawn" to "At night the screen holds only the time and the hours until the alarm. During the dawn nothing else appears until you touch it; at the ring, one line says what the day holds.",
            "The wake screen" to "Its controls wait for a touch during the dawn and recede after 3.2 seconds. Permissions show only when one is missing.",
            "The sky" to "The sun is the real one over the phone, the same as Solco's. The alarm brings the light, but the sun only appears when it is really up: on a winter morning before first light, only the horizon warms.",
            "The rain" to "The line at the ring, Mattina and Diurno read one forecast, Cielo's, for Cielo's place, so they say the same thing. The percentages and the source are under Diagnostics.",
            "Last night's sleep" to "Mattina can show last night from Samsung Health, read through Health Connect on the phone and sent nowhere. Samsung's sleep score isn't shared with Health Connect, so Sveglia shows the hours and the deep sleep. The row appears once your watch has synced; if that happens while Mattina is open, it is added then.",
            "The fold" to "The sun rises out of the hinge: from the foot of the cover screen, or up the crease when open. Folding or unfolding the phone stops the alarm, because the hand that moves the hinge is awake.",
            "Half-folded" to "Stood like a small laptop, the bedside clock keeps to the upright half and the flat half rests dark. Touch it and the next alarm and a timer rise there, then sink away. When the alarm rings, two large keys lie on the flat half: touch Snooze, or press and hold Stop.",
        )), px(22))

        // Permissions, only when something is missing (Giulietta)
        val missing = mutableListOf<Row>()
        if (!Alarms.canExact(this)) missing += Row(this, "Allow alarms", "Without it, Android may not wake the phone on time", endValue("›", Kit.WARN)) {
            startActivity(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:$packageName")))
        }
        val nm = getSystemService(NotificationManager::class.java)
        if (!nm.areNotificationsEnabled()) missing += Row(this, "Allow notifications", "The alarm shows as a notification while it rings", endValue("›", Kit.WARN)) {
            startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
        }
        if (Build.VERSION.SDK_INT >= 34 && !nm.canUseFullScreenIntent()) missing += Row(this, "Allow full-screen alarms", "So the dawn can fill the screen over the lock screen", endValue("›", Kit.WARN)) {
            startActivity(Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:$packageName")))
        }
        if (!Settings.canDrawOverlays(this)) missing += Row(this, "Allow Sveglia to appear on top", "So the alarm screen opens by itself when the time comes, even while you're using the phone", endValue("›", Kit.WARN)) {
            startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
        }
        fun access() {
            if (missing.isEmpty()) return
            s.section("Access", Tier.ACCESS)
            s.add(Card(this).apply { missing.forEach { row(it) } })
        }
        // On the turned cover there is height for one or the other. The alarms are what the page is for, not a
        // setting, so there they come first; the settings keep the family's order, Access before the rest
        val short = panes.wide && resources.configuration.screenHeightDp < 480 && list.isNotEmpty()
        if (!short) access()

        // The alarms
        if (short) s.section("Alarms") else s.section("Alarms", Tier.APP)
        var firstAlarm: Row? = null
        if (list.isNotEmpty()) {
            val c = Card(this)
            list.forEach { a ->
                val one = Alarms.standing(this, a, now)?.let { d ->
                    val day = Deroga.day(d.date, today)
                    if (d.at == null) "off ${Deroga.onDay(d.date, today)}" else "${Deroga.clock(d.at)} $day only"
                }
                val sub = listOfNotNull(one?.replaceFirstChar { it.uppercase() }, a.repeats(), if (a.dawn > 0) "dawn ${a.dawn} min" else "no dawn", a.label.takeIf { it.isNotBlank() }).joinToString(" · ")
                val row = Row(this, "%02d:%02d".format(a.hour, a.minute), sub, Toggle(this, a.enabled) { on -> Alarms.put(this, a.copy(enabled = on)); render() }) { edit(a) }
                row.titleView.apply { typeface = Kit.display(context); textSize = 30f; setTextColor(if (a.enabled) Kit.INK else Kit.MUTED) }
                c.row(row)
                if (firstAlarm == null) firstAlarm = row
            }
            s.add(c)
        }
        if (short) access()

        // Cronografo, Sveglia's second face: timers and the stopwatch (23 Nov 2026)
        s.section("Cronografo", Tier.APP)
        val nowMs = System.currentTimeMillis()
        val timers = Chrono.timers(this)
        val running = timers.filter { it.running || it.ringing }
        val watch = Chrono.watch(this)
        val chronoSub = listOfNotNull(
            when { running.isEmpty() -> null; running.size == 1 -> "${running[0].label.ifBlank { Chrono.words(running[0].length) }} · ${Chrono.clock(running[0].remaining(nowMs))} left"; else -> "${running.size} timers running" },
            if (watch.running) "stopwatch at ${Chrono.clock(watch.elapsed(nowMs))}" else null,
        ).joinToString(" · ").ifBlank { "Timers and a stopwatch as a chronograph, with a tachymeter and pulsometer" }
        s.add(Card(this).apply {
            row(Row(this@MainActivity, "Timers and stopwatch", chronoSub, endValue("›", if (running.isNotEmpty() || watch.running) Kit.CHAMPAGNE else Kit.MUTED)) {
                startActivity(Intent(this@MainActivity, CronografoActivity::class.java))
            })
        })

        // The morning line at the ring
        s.section("Morning", Tier.APP)
        val m = Card(this)
        m.row(if (!Morning.calendarAllowed(this)) Row(this, "Your first event", "Today's first event under the time when the alarm rings, and an alarm offered when tomorrow starts early", endValue("Allow", Kit.CHAMPAGNE)) {
            requestPermissions(arrayOf(android.Manifest.permission.READ_CALENDAR), ASK_CALENDAR)
        } else Row(this, "Your first event", "Today's first event under the time when the alarm rings, and an alarm offered when tomorrow starts early",
            Toggle(this, Morning.showEvent(this)) { on -> Morning.setEvent(this, on); render() }))
        m.row(Row(this, "Rain and temperature", "Beside the event at the ring, and on Mattina, from one forecast: " + forecast.let { f ->
            if (f?.fromCielo == true) "Cielo's, for ${f.place}" else "for ${f?.place ?: Daylight.place.name}, until Cielo has one to share" },
            Toggle(this, Morning.showWeather(this)) { on -> Morning.setWeather(this, on); render(); readForecast() }))
        m.row(Row(this, "Mattina", "Once you stop the alarm, the morning stays under the time for a few minutes: last night's sleep, your first event, the sky, the light, and one line for the day. A tap closes it",
            Toggle(this, Mattina.enabled(this)) { on -> Mattina.setEnabled(this, on) }))
        sleepRow()?.let { m.row(it) }
        s.add(m)

        // The bedside
        s.section("Bedside", Tier.APP)
        val b = Card(this)
        b.row(Row(this, "Bedside clock", "The time over the night sky, dimmed to the room and warming after sunset, with the hours left until your alarm; Diurno by day", endValue("›")) { startActivity(Intent(this, BedsideActivity::class.java)) })
        b.row(Row(this, "As a screen saver", "Shows by itself while charging: choose Sveglia under Screen saver", endValue("›")) {
            runCatching { startActivity(Intent(Settings.ACTION_DREAM_SETTINGS)) }
        })
        // Diurno (10 Dec 2026): the stand by day
        b.row(Row(this, "Diurno by day", "From 07:00 to 22:00 the stand shows the sun at its real height over the crease, and the next three hours rising towards it: your events, the leave-by, the rain and Nodo's knots",
            Toggle(this, Diurno.enabled(this)) { on -> Diurno.setEnabled(this, on) }))
        b.row(Row(this, "Try Diurno", "The stand by day, with your diary as it is now", endValue("›")) {
            startActivity(Intent(this, BedsideActivity::class.java).putExtra(BedsideActivity.EXTRA, "day"))
        })
        b.row(Row(this, "Sky over", Daylight.describe(), endValue(if (Daylight.hasLocation(this)) "›" else "Use my location", if (Daylight.hasLocation(this)) Kit.MUTED else Kit.CHAMPAGNE)) {
            if (Daylight.hasLocation(this)) Daylight.follow(this) { if (editing == null) render() }
            else requestPermissions(arrayOf(android.Manifest.permission.ACCESS_COARSE_LOCATION), ASK_PLACE)
        })
        if (SharedDawn.solcoIsWallpaper(this)) b.row(Row(this, "Solco draws the dawn",
            "Solco is your wallpaper, so the alarm screen goes see-through and Solco warms from the hinge behind the time",
            Toggle(this, SharedDawn.wanted(this)) { on -> SharedDawn.setWanted(this, on) }))
        b.row(Row(this, "Try the dawn", "Thirty seconds of your next alarm's dawn, under its real sky, then ten of the alarm", endValue("›")) {
            startForegroundService(Intent(this, RingService::class.java).setAction(RingService.PREVIEW))
        })
        s.add(b)

        // The bedside clock and screen saver's look (14 Nov 2026)
        s.section("Screen saver", Tier.LOOK)
        val styles = listOf(
            Triple("Quiet", "The time alone over the dark", nightPainter(Night.Style.QUIET)),
            Triple("Sky", "The real sky outside, light drifting from the sun's side while charging", nightPainter(Night.Style.SKY)),
            Triple("Tide", "A horizon at the battery's level, breathing while it charges", nightPainter(Night.Style.TIDE)))
        s.add(ChoiceList(this, styles, Night.style(this).ordinal) { i -> Night.setStyle(this, Night.Style.values()[i]) })
        val n = Card(this)
        n.row(Row(this, "The night counting down", "A hairline arc filling towards your alarm; the foot of the screen warms in the half hour before the dawn",
            Toggle(this, Night.countdown(this)) { on -> Night.setCountdown(this, on) }))
        n.row(Row(this, "The moon", "Tonight's true phase, small and low, while the sun is down",
            Toggle(this, Night.moon(this)) { on -> Night.setMoon(this, on) }))
        s.add(n, px(10))
        s.add(text("NEVER DIMMER THAN", 10.5f, Kit.MUTED, 500).apply { letterSpacing = 0.2f; setPadding(px(4), px(16), 0, px(8)) })
        s.add(Segmented(this, listOf("A whisper", "Soft", "Clear"), Night.floor(this)) { i -> Night.setFloor(this, i) })

        // Accordo (22 Dec 2026): the percentages and the source, which the morning itself leaves out
        forecast?.takeIf { Morning.showWeather(this) }?.let { f ->
            s.section("Diagnostics", Tier.TECHNICAL)
            s.add(folded("The forecast", Accordo.source(f), listOf(
                "Rest of today" to Accordo.chances(f, now),
                "Source" to if (f.fromCielo) "Cielo's own copy for ${f.place}, its home place, which it fetches from Open-Meteo. Sveglia fetches nothing itself."
                    else "Sveglia's own, from Open-Meteo, for where the sky is seen from. With Cielo on the phone, its forecast and place are used instead.",
                "The words" to "From 70%, \"Rain from\". From 50%, \"Rain likely from\". From 30%, \"A chance of showers\". Below that, dry. The same steps as Cielo.",
            )))
        }

        setContentView(root)
        keepPlace(at)
        panes.record(root, mapOf("next" to hero, "add" to addBtn, "first-alarm" to firstAlarm, "roll" to rollBtn))
    }

    // ---- Deroga: one day only ----------------------------------------------------------------

    /**
     * The next ring of alarm [id], rolled for its day alone. [at] is where the drum was when the phone
     * was folded or turned with the sheet open.
     */
    private fun derogate(id: Int, at: java.time.LocalTime? = null) {
        if (editing != null) return
        val a = Alarms.get(this, id) ?: return
        val now = Alarm.now()
        val date = Alarms.derogaDate(this, a, now) ?: return
        val standing = Alarms.standing(this, a, now)
        val stops = Deroga.stops(a, date, now)
        if (stops.isEmpty()) return
        val day = Deroga.day(date, now.toLocalDate()); val on = Deroga.onDay(date, now.toLocalDate())
        var chosen = at ?: standing?.at ?: a.time
        chosen = stops.firstOrNull { it >= chosen } ?: stops.last()
        rolling = id to chosen
        fun apply(d: Deroga?) { Alarms.derogate(this, id, d) }
        editing = Sheet.show(this, day.replaceFirstChar { it.uppercase() } + " only", onClose = { editing = null; rolling = null; render() },
            action = "Set" to { sh -> apply(Deroga(date, chosen)); sh.dismiss() }) { sh ->
            val shift = text("", 16f, Kit.INK, 500)
            val dawn = text("", 13.5f, Kit.MUTED)
            fun describe() {
                val silent = standing != null && standing.at == null && chosen == a.time
                shift.text = if (silent) "Not ringing $on" else Deroga.shift(a.time, chosen)
                val rise = java.time.ZonedDateTime.of(date, chosen, now.zone).minusMinutes(a.dawn.toLong())
                dawn.text = if (silent) "Roll it to a time, or put the usual one back" else if (a.dawn > 0 && rise.isAfter(Alarm.now())) "Dawn from ${Deroga.clock(rise.toLocalTime())}" else "No dawn before it"
            }
            describe()
            val drum = RollDial(this, stops, a.time, chosen) { t -> chosen = t; rolling = id to t; describe() }
            val words = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            words.addView(shift)
            words.addView(dawn, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(2) })
            words.addView(text(Deroga.after(a, date, now), 13.5f, Kit.MUTED), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
            val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            fun button(label: String, onTap: () -> Unit) = primary(label, filled = false) { onTap(); sh.dismiss() }.apply {
                textSize = 15f; setPadding(px(8), px(14), px(8), px(14))
                buttons.addView(this, LinearLayout.LayoutParams(0, -1, 1f).apply { if (buttons.childCount > 0) marginStart = px(10) })
            }
            val skip = if (standing == null || standing.at != null) button("Not at all $on") { apply(Deroga(date, null)) } else null
            val back = if (standing != null && a.time in stops) button("Back to ${Deroga.clock(a.time)}") { apply(null) } else null
            // On the cover turned there is no height to spare: the drum beside its words
            if (resources.configuration.screenHeightDp < 480 && resources.configuration.screenWidthDp >= 560) {
                val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
                val side = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
                side.addView(words); side.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) })
                row.addView(drum, LinearLayout.LayoutParams(0, -2, 1.1f))
                row.addView(side, LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = px(20) })
                sh.body.addView(row)
            } else {
                sh.body.addView(drum)
                sh.body.addView(words, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(16) })
                sh.body.addView(buttons, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
            }
            // For the shapes test: where things came to rest once the sheet has risen
            sh.body.postDelayed({ if (sh.body.isAttachedToWindow) panes.write(findViewById(android.R.id.content), mapOf("drum" to drum, "skip" to skip, "back" to back), "deroga-layout.json") }, 1200)
        }
    }

    // ---- Editing -----------------------------------------------------------------------------

    private fun edit(a: Alarm?) = edit(Draft(a ?: Draft.blank(this), isNew = a == null))

    /** The sheet for one alarm, from [d] on: fresh, or put back after a fold, a turn or a return. */
    private fun edit(d: Draft) {
        val start = d.start
        lateinit var label: android.widget.EditText
        drafting = d
        editing = Sheet.show(this, if (d.isNew) "New alarm" else "Alarm", onClose = { editing = null; drafting = null; Sounds.stopPreview(); render() }, action = "Save" to { sh ->
            Alarms.put(this, d.alarm()); sh.dismiss()
        }) { sh ->
            val days = d.days
            val note = text("", 13f, Kit.MUTED)
            fun describe() { note.text = start.copy(days = days.toSet()).repeats().let { if (it == "Once") "Once, at the next %02d:%02d".format(d.hour, d.minute) else it } }
            sh.body.addView(TimeDial(this, d.hour, d.minute) { h, m -> d.hour = h; d.minute = m; describe() })

            // Days: seven small rounds, champagne when chosen. None chosen means once.
            val row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
            "MTWTFSS".forEachIndexed { i, ch ->
                val day = i + 1
                val v = text(ch.toString(), 14f, Kit.INK, 500).apply { gravity = Gravity.CENTER; isClickable = true; pressable()
                    contentDescription = java.time.DayOfWeek.of(day).getDisplayName(java.time.format.TextStyle.FULL, java.util.Locale.UK) }
                fun paint() { val on = day in days; v.isSelected = on; v.stateDescription = if (on) "Rings" else "Doesn't ring"; v.setTextColor(if (on) Kit.GROUND else Kit.INK); v.background = rounded(if (on) Kit.CHAMPAGNE else Kit.RAISED, 100f) }
                paint()
                v.setOnClickListener { if (day in days) days -= day else days += day; paint(); describe() }
                row.addView(v, LinearLayout.LayoutParams(0, px(48), 1f).apply { if (i > 0) marginStart = px(6) })
            }
            describe()
            sh.body.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(16) })
            sh.body.addView(note, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })

            sh.body.addView(text("DAWN", 10.5f, Kit.MUTED, 500).apply { letterSpacing = 0.2f }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
            val dawns = listOf(0, 10, 20, 30)
            sh.body.addView(Segmented(this, listOf("None", "10 min", "20 min", "30 min"), dawns.indexOf(d.dawn).coerceAtLeast(0)) { d.dawn = dawns[it] },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(6) })

            label = field("Label (optional)", d.label).apply { onWords { d.label = it } }
            sh.body.addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) })

            // Sound: Sveglia's own, made for the dawn, or any of the phone's (tap to hear a few seconds)
            sh.body.addView(text("SOUND", 10.5f, Kit.MUTED, 500).apply { letterSpacing = 0.2f }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(18) })
            val phoneDetail = { s: String? -> if (Sounds.own(this, s) == null && s != null) soundName(s) else "Choose from the phone's sounds" }
            val items = Sounds.OWN.map { Triple(it.name, it.detail, Sounds.painter(it.key)) } +
                Triple("From the phone", phoneDetail(d.sound), Sounds.painter("phone"))
            val chosen = Sounds.OWN.indexOfFirst { Sounds.uri(this, it.key) == d.sound }.let { if (it >= 0 && !d.fromPhone) it else items.size - 1 }
            sh.body.addView(ChoiceList(this, items, chosen) { i ->
                if (i < Sounds.OWN.size) { d.fromPhone = false; d.sound = Sounds.uri(this, Sounds.OWN[i].key); Sounds.preview(this, d.sound) }
                else {
                    d.fromPhone = true
                    Sounds.stopPreview()
                    startActivityForResult(Intent(RingtoneManager.ACTION_RINGTONE_PICKER)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_TYPE, RingtoneManager.TYPE_ALARM)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_SHOW_SILENT, false)
                        .putExtra(RingtoneManager.EXTRA_RINGTONE_EXISTING_URI, d.sound?.takeIf { Sounds.own(this, it) == null }?.let(Uri::parse)), 7)
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
            pickedSound = { picked -> d.sound = picked }

            if (!d.isNew) sh.body.addView(primary("Delete", filled = false) { Alarms.remove(this, start.id); sh.dismiss() },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
            d.place.restore(this, sh, label)
        }
    }

    private fun soundName(uri: String?): String = Sounds.name(this, uri)

    /**
     * Last night's sleep on Mattina (3 Dec 2026), from Samsung Health through Health Connect. Left out
     * when the phone has no Health Connect; asks for access, then a switch with last night beneath it.
     */
    private fun sleepRow(): Row? {
        val what = "How long you slept, from when to when, and your deep sleep, on Mattina once you stop the alarm. From Samsung Health, through Health Connect"
        return when {
            Sleep.status(this) == androidx.health.connect.client.HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
                Row(this, "Last night's sleep", "$what. Health Connect needs installing or updating first", endValue("Update", Kit.CHAMPAGNE)) { Sleep.open(this, Sleep.updateIntent()) }
            !Sleep.available(this) -> null
            !Sleep.allowed(this) -> Row(this, "Last night's sleep", what, endValue("Allow", Kit.CHAMPAGNE)) {
                @Suppress("DEPRECATION") runCatching { startActivityForResult(Sleep.askIntent(this), ASK_SLEEP) }
            }
            else -> Row(this, "Last night's sleep", lastNight?.let { "$what. $it" } ?: "$what. Last night appears once your watch has synced",
                Toggle(this, Sleep.wanted(this)) { on -> Sleep.setWanted(this, on) })
        }
    }

    /** A small drawing of each screen-saver style for its row. */
    private fun nightPainter(st: Night.Style): (android.graphics.Canvas, android.graphics.RectF) -> Unit = { c, r ->
        val pt = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG)
        val box = android.graphics.RectF(r.left + r.width() * 0.22f, r.top + r.height() * 0.1f, r.right - r.width() * 0.22f, r.bottom - r.height() * 0.1f)
        val rr = r.height() * 0.1f
        when (st) {
            Night.Style.SKY -> pt.shader = android.graphics.LinearGradient(0f, box.top, 0f, box.bottom, 0xFF22345A.toInt(), 0xFF7A3A24.toInt(), android.graphics.Shader.TileMode.CLAMP)
            else -> pt.color = 0xFF0B0F0D.toInt()
        }
        c.drawRoundRect(box, rr, rr, pt); pt.shader = null
        if (st == Night.Style.TIDE) {
            val y = box.top + box.height() * 0.45f
            pt.color = 0x336F8E8A; c.drawRect(box.left, y, box.right, box.bottom - rr / 2, pt)
            pt.color = 0x99F6F1E6.toInt(); c.drawRect(box.left, y - 1f, box.right, y + 1f, pt)
        }
        pt.color = 0xCCF6F1E6.toInt(); pt.textAlign = android.graphics.Paint.Align.CENTER
        pt.typeface = Kit.display(this); pt.textSize = box.width() * 0.32f
        c.drawText("06:40", box.centerX(), box.top + box.height() * 0.36f, pt)
    }

    @Deprecated("A one-off pick")
    override fun onActivityResult(req: Int, res: Int, data: Intent?) {
        @Suppress("DEPRECATION") super.onActivityResult(req, res, data)
        if (req == ASK_SLEEP) { lastNight = null; if (editing == null) render(); readSleep(); return }
        if (req != 7) return
        if (res == RESULT_OK) {
            @Suppress("DEPRECATION") val uri = data?.getParcelableExtra<Uri>(RingtoneManager.EXTRA_RINGTONE_PICKED_URI)
            pickedSound?.invoke(uri?.toString())
        }
        // The list names the sound that was picked; nothing picked, it goes back to the one that will ring
        drafting?.fromPhone = false
        editing?.takeIf { !it.closing }?.let { again(it) }
    }
}

/** How it works (30 Nov 2026): a folded card of plain notes, near the top of the page. */
fun android.content.Context.howItWorks(sub: String, notes: List<Pair<String, String>>) = folded("How it works", sub, notes)

/** A folded card of titled notes. */
fun android.content.Context.folded(title: String, sub: String, notes: List<Pair<String, String>>): android.view.View =
    com.cerniera.kit.Fold(this, title, sub).apply {
        val ctx = this@folded
        notes.forEachIndexed { i, (name, words) ->
            body.addView(ctx.text(name, 15f, Kit.INK, 500), android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.px(if (i == 0) 2 else 14) })
            body.addView(ctx.text(words, 13.5f, Kit.MUTED, 400), android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = ctx.px(3) })
        }
    }

/** After a page is drawn again it stands where it was scrolled to, before it is first seen. */
fun Activity.keepPlace(at: Int) {
    val s = findViewById<View>(com.cerniera.kit.R.id.kit_screen) as? android.widget.ScrollView ?: return
    if (at <= 0) return
    s.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
        override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
            s.removeOnLayoutChangeListener(this); s.scrollTo(0, at)
        }
    })
}
