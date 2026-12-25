package com.cerniera.sveglia

import android.app.Activity
import android.content.Intent
import android.content.res.Configuration
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Bundle
import android.provider.AlarmClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import com.cerniera.kit.Card
import com.cerniera.kit.Chips
import com.cerniera.kit.Crash
import com.cerniera.kit.Kit
import com.cerniera.kit.Row
import com.cerniera.kit.SECONDARY
import com.cerniera.kit.Screen
import com.cerniera.kit.Segmented
import com.cerniera.kit.Sheet
import com.cerniera.kit.endValue
import com.cerniera.kit.eyebrow
import com.cerniera.kit.field
import com.cerniera.kit.primary
import com.cerniera.kit.px
import com.cerniera.kit.text

/**
 * Cronografo: Sveglia's second face, timers and a stopwatch as a chronograph (23 Nov 2026).
 *
 * Every shape: upright on the cover, one column with the dial at the top and the pushers in the
 * right-hand edge at 2 and 4 o'clock; anywhere wider (the cover turned, the main screen either way),
 * the dial in one pane and the laps or timers in the other. Half-folded on a worktop (the hinge
 * half open, the crease across; see [Flex]), the dial stands on the upper half, readable across a kitchen, and the
 * pushers, the lengths, the timers and the laps lie below the crease.
 *
 * Other apps and assistants can hand a timer over with android.intent.action.SET_TIMER.
 */
class CronografoActivity : Activity() {
    private enum class Face { STOPWATCH, TIMER }
    private var face = Face.TIMER
    private var sheet: Sheet? = null
    /** What that sheet holds, so a fold, a turn or a return keeps it: a new timer, or the one held. */
    private var adding: TimerDraft? = null
    private var holding: Int? = null
    private var drawnFor: Configuration? = null
    private var dial: ChronoDial? = null
    private val pushers = mutableListOf<Pusher>()
    /** Flex mode (25 Dec 2026): where the crease lies in the window while the phone stands half-folded. */
    private var posture: Posture? = null
    private val crease get() = posture?.crease
    private var gathering = false
    /** A report from the last run is on screen, and nothing is drawn over it. */
    private var reporting = false
    private var lengthChosen = 0L
    private val redraw: () -> Unit = { if (sheet == null) render() }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (Crash.show(this, "Sveglia")) { reporting = true; return }
        Kit.follow(this)
        setShowWhenLocked(true)
        Flex.forTests(this)
        posture = Posture(this, window.decorView) { if (sheet == null) { gathering = true; render() } }
        lengthChosen = Chrono.lastLength(this)
        face = if (Chrono.timers(this).isEmpty() && Chrono.watch(this).let { it.running || it.banked > 0 }) Face.STOPWATCH else Face.TIMER
        drawnFor = Configuration(resources.configuration)
        // Back after Android cleared Sveglia from memory: put back what was open, and don't start a
        // timer that was asked for once a second time
        if (saved != null) {
            saved.getString("face")?.let { f -> face = Face.valueOf(f) }
            render()
            saved.getBundle("adding")?.let { addSheet(TimerDraft.from(it)) }
            return
        }
        seedForTests()
        if (!handle(intent)) return
        render()
    }

    override fun onSaveInstanceState(out: Bundle) {
        super.onSaveInstanceState(out)
        out.putString("face", face.name)
        val open = sheet?.takeIf { !it.closing } ?: return
        adding?.let { it.place.note(this, open); out.putBundle("adding", it.save()) }
    }

    override fun onNewIntent(i: Intent) { super.onNewIntent(i); setIntent(i); if (handle(i)) render() }

    /** SET_TIMER and SHOW_TIMERS from other apps; "face" from Sveglia and the notification. False when there is nothing to show. */
    private fun handle(i: Intent?): Boolean {
        if (i == null) return true
        when (i.action) {
            AlarmClock.ACTION_SET_TIMER -> {
                face = Face.TIMER
                val secs = i.getIntExtra(AlarmClock.EXTRA_LENGTH, 0)
                if (secs in 1..86_399) {
                    val t = Chrono.begin(this, secs * 1000L, i.getStringExtra(AlarmClock.EXTRA_MESSAGE) ?: "")
                    if (i.getBooleanExtra(AlarmClock.EXTRA_SKIP_UI, false)) {
                        Toast.makeText(this, "Timer set: ${t.label.ifBlank { Chrono.words(t.length) }}", Toast.LENGTH_SHORT).show()
                        finish(); return false
                    }
                }
            }
            AlarmClock.ACTION_SHOW_TIMERS -> face = Face.TIMER
        }
        when (i.getStringExtra("face")) { "timer" -> face = Face.TIMER; "stopwatch" -> face = Face.STOPWATCH }
        return true
    }

    /** Debug builds only, for the emulator's walk: --es demo running seeds two timers and a stopwatch with laps. */
    private fun seedForTests() {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        when (intent?.getStringExtra("demo")) {
            "running" -> {
                val now = System.currentTimeMillis()
                Chrono.saveTimers(this, listOf(
                    Chrono.Timer(1, "Pasta", 10 * 60_000L, now + 7 * 60_000L + 12_000, 0),
                    Chrono.Timer(2, "", 25 * 60_000L, now + 18 * 60_000L, 0)))
                Chrono.saveWatch(this, Chrono.Watch(true, now - 83_400, 0, listOf(31_200, 58_900)))
            }
            "one" -> {
                val now = System.currentTimeMillis()
                Chrono.saveTimers(this, listOf(Chrono.Timer(1, "Eggs", 7 * 60_000L, now + 4 * 60_000L + 30_000, 0)))
                Chrono.saveWatch(this, Chrono.Watch())
            }
            "empty" -> { Chrono.saveTimers(this, emptyList()); Chrono.saveWatch(this, Chrono.Watch()) }
            // A timer that runs out six seconds from now, to hear it ring
            "ending" -> { Chrono.saveTimers(this, listOf(Chrono.Timer(1, "Test", 6_000L, System.currentTimeMillis() + 6_000, 0))); Chrono.saveWatch(this, Chrono.Watch()) }
        }
    }

    override fun onStart() { super.onStart(); posture?.start() }
    override fun onStop() { posture?.stop(); super.onStop() }

    override fun onResume() {
        super.onResume()
        // The bedside clock keeps to the dark; back here the phone's own light or dark setting holds
        Kit.follow(this)
        Chrono.listen(redraw); Chrono.watched = true
        tick.run()
    }

    override fun onPause() {
        super.onPause()
        Chrono.unlisten(redraw); Chrono.watched = false
        dial?.removeCallbacks(tick)
    }

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c); Kit.follow(this)
        val was = drawnFor; drawnFor = Configuration(c)
        val open = sheet?.takeIf { !it.closing }
        // Only a taskbar came or went: the page follows that by itself, and isn't drawn again
        if (sameWindow(was, c) && (open != null || crease != null || wide(c) == drawnWide)) return
        val add = adding.takeIf { open != null }?.also { it.place.note(this, open!!) }
        val held = holding.takeIf { open != null }
        sheet = null; adding = null; holding = null
        render()
        add?.let { addSheet(it) }
        held?.let { id -> Chrono.timers(this).firstOrNull { it.id == id }?.let { timerSheet(it) } }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (e.actionMasked == MotionEvent.ACTION_DOWN) { pushers.forEach { it.wake() }; dial?.touched() }
        return super.dispatchTouchEvent(e)
    }

    // ---- The live parts, a few times a second -------------------------------------------------------

    private val listLines = mutableListOf<Pair<Row, () -> String>>()

    private val tick = object : Runnable {
        override fun run() {
            val now = System.currentTimeMillis()
            dial?.let { d -> fill(d, now) }
            listLines.forEach { (row, line) -> row.setSub(line()) }
            sides()
            dial?.postDelayed(this, 250)
        }
    }

    private fun fill(d: ChronoDial, now: Long) {
        if (face == Face.STOPWATCH) {
            val w = Chrono.watch(this)
            d.main = w.elapsed(now); d.length = 0; d.second = null; d.running = w.running; d.ringing = false; d.scale = Chrono.scale(this)
        } else {
            val list = Chrono.timers(this).sortedWith(compareBy<Chrono.Timer> { !it.ringing }.thenBy { if (it.running) 0 else 1 }.thenBy { it.remaining(now) })
            val first = list.firstOrNull()
            d.main = first?.remaining(now) ?: lengthChosen
            d.length = first?.length ?: lengthChosen.coerceAtLeast(1)
            d.second = list.getOrNull(1)?.takeIf { it.running }?.remaining(now)
            d.running = first?.running == true; d.ringing = first?.ringing == true
        }
        d.invalidate()
    }

    // ---- Pages ------------------------------------------------------------------------------------

    private var drawnWide = false
    private var drawnFace: Face? = null
    private fun wide(c: Configuration) = c.screenWidthDp > c.screenHeightDp || c.smallestScreenWidthDp >= 600

    private fun render() {
        if (reporting) return
        val at = findViewById<View>(com.cerniera.kit.R.id.kit_screen)?.scrollY ?: 0
        val was = drawnFace; drawnFace = face
        window.statusBarColor = Kit.GROUND; window.navigationBarColor = Kit.GROUND; Legible.bars(this, Kit.dark)
        pushers.clear(); listLines.clear(); sideLines.clear(); bench = null; keys = null
        val now = System.currentTimeMillis()
        val d = ChronoDial(this).also { dial = it; fill(it, now) }
        val wide = wide(resources.configuration).also { drawnWide = it }
        val root: View = when {
            crease != null -> worktop(d, crease!!)
            wide -> twoPanes(d)
            else -> column(d)
        }
        // Half-folded, the page is laid against the glass itself, so the crease falls where it really is
        window.setDecorFitsSystemWindows(crease == null)
        setContentView(if (crease != null) root else insetFrame(root))
        if (was == face) keepPlace(at)
        record(root)
        dial?.removeCallbacks(tick); dial?.post(tick)
    }

    private fun insetFrame(content: View) = FrameLayout(this).apply {
        setBackgroundColor(Kit.GROUND)
        addView(content, FrameLayout.LayoutParams(-1, -1))
        setOnApplyWindowInsetsListener { v, i ->
            val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
            v.setPadding(b.left, b.top, b.right, b.bottom); WindowInsets.CONSUMED
        }
    }

    /** The dial with its two pushers in the right-hand edge at 2 and 4 o'clock. */
    private fun dialBlock(d: ChronoDial, maxDp: Int): View {
        val (top, bottom) = pusherPair()
        val block = object : ViewGroup(this) {
            override fun onMeasure(w: Int, h: Int) {
                val width = MeasureSpec.getSize(w)
                val limitH = if (MeasureSpec.getMode(h) == MeasureSpec.UNSPECIFIED) Int.MAX_VALUE else MeasureSpec.getSize(h)
                val side = minOf(width - px(30), px(maxDp), limitH).coerceAtLeast(px(120))
                d.measure(MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY), MeasureSpec.makeMeasureSpec(side, MeasureSpec.EXACTLY))
                val pw = MeasureSpec.makeMeasureSpec(px(18), MeasureSpec.EXACTLY); val ph = MeasureSpec.makeMeasureSpec(px(68), MeasureSpec.EXACTLY)
                top.measure(pw, ph); bottom.measure(pw, ph)
                setMeasuredDimension(width, side)
            }
            override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
                val side = d.measuredWidth
                val x = ((r - l) - px(26) - side) / 2
                d.layout(x, 0, x + side, side)
                // 2 and 4 o'clock on the dial, carried out to the block's right-hand edge
                val cy = side / 2f; val rad = side / 2f
                for ((p, sgn) in listOf(top to -1, bottom to 1)) {
                    val y = (cy + sgn * rad * 0.5f).toInt()
                    p.layout((r - l) - px(20), y - px(34), (r - l) - px(2), y + px(34))
                }
            }
        }
        block.addView(d); block.addView(top); block.addView(bottom)
        return block
    }

    /** Start/Stop above, Lap/Reset below; for a timer, Start/Pause above and +1 min/Reset below. */
    private fun pusherPair(): Pair<Pusher, Pusher> {
        val now = System.currentTimeMillis()
        val top: Pusher; val bottom: Pusher
        if (face == Face.STOPWATCH) {
            val w = Chrono.watch(this)
            top = Pusher(this, if (w.running) "Stop" else "Start") { Chrono.saveWatch(this, Chrono.toggle(Chrono.watch(this), System.currentTimeMillis())); render() }
            bottom = Pusher(this, if (w.running) "Lap" else "Reset") {
                val cur = Chrono.watch(this)
                Chrono.saveWatch(this, if (cur.running) Chrono.lap(cur, System.currentTimeMillis()) else Chrono.Watch()); render()
            }
        } else {
            val first = Chrono.timers(this).sortedWith(compareBy<Chrono.Timer> { !it.ringing }.thenBy { if (it.running) 0 else 1 }.thenBy { it.remaining(now) }).firstOrNull()
            top = Pusher(this, when { first == null -> "Start"; first.ringing -> "Stop"; first.running -> "Pause"; else -> "Start" }) {
                val f = first
                when {
                    f == null -> if (lengthChosen >= 1000) Chrono.begin(this, lengthChosen)
                    f.ringing -> TimerRing.send(this, TimerRing.STOP)
                    f.running -> Chrono.put(this, Chrono.pause(f, System.currentTimeMillis()))
                    else -> Chrono.put(this, Chrono.start(f, System.currentTimeMillis()))
                }
                render()
            }
            bottom = Pusher(this, when { first == null -> "Reset"; first.ringing || first.running -> "+1 min"; else -> "Reset" }) {
                val f = first ?: return@Pusher
                when {
                    f.ringing -> TimerRing.send(this, TimerRing.MORE)
                    f.running -> Chrono.put(this, Chrono.addMinute(f, System.currentTimeMillis()))
                    else -> Chrono.remove(this, f.id)
                }
                render()
            }
        }
        pushers += top; pushers += bottom
        return top to bottom
    }

    private fun faces() = Segmented(this, listOf("Timer", "Stopwatch"), if (face == Face.TIMER) 0 else 1) { i ->
        face = if (i == 0) Face.TIMER else Face.STOPWATCH; render()
    }

    private fun column(d: ChronoDial): View {
        val s = Screen(this, "Cronografo", "Sveglia · Timers and stopwatch")
        s.add(faces(), px(14))
        s.add(dialBlock(d, 420), px(14))
        notes(s)
        details(s)
        return s.root
    }

    private fun twoPanes(d: ChronoDial): View {
        val s = Screen(this, "Cronografo", "Sveglia · Timers and stopwatch")
        s.add(faces(), px(14))
        notes(s)
        details(s)
        val lead = FrameLayout(this).apply { setPadding(px(20), px(16), px(8), px(16)) }
        lead.addView(dialBlock(d, 560), FrameLayout.LayoutParams(-1, -2, Gravity.CENTER))
        return LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; setBackgroundColor(Kit.GROUND)
            addView(lead, LinearLayout.LayoutParams(0, -1, 1f))
            addView(View(context).apply { setBackgroundColor(Kit.HAIRLINE) }, LinearLayout.LayoutParams(px(1), -1))
            addView(s.root, LinearLayout.LayoutParams(0, -1, 1f))
        }
    }

    private var bench: View? = null
    private var keys: Pair<Slab, Slab>? = null

    /**
     * Half-folded on a worktop: the dial above the crease with what it can't say itself on either side,
     * and on the flat half the two pushers, large, beside the lengths, the timers or the laps.
     */
    private fun worktop(d: ChronoDial, at: Rect): View {
        val (top, bottom) = pusherPair()
        // The same two pushers, cut as keys: found without looking, one bright and one dark
        val go = Slab(this, top.label, "", bright = true, hold = false) { top.onPush() }
        val then = Slab(this, bottom.label, "", bright = false, hold = false) { bottom.onPush() }
        keys = go to then
        val upper = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        val (l, r) = beside()
        upper.addView(l, LinearLayout.LayoutParams(0, -2, 1f))
        upper.addView(d, LinearLayout.LayoutParams(-2, -1))
        upper.addView(r, LinearLayout.LayoutParams(0, -2, 1f))

        val hand = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(faces())
            addView(LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(go, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = px(14) })
                addView(then, LinearLayout.LayoutParams(0, -1, 1f))
            }, LinearLayout.LayoutParams(-1, 0, 1f).apply { topMargin = px(16) })
        }
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        if (face == Face.TIMER) timerBench(list) else watchBench(list)
        val scroll = ScrollView(this).apply { isVerticalScrollBarEnabled = false; addView(list, FrameLayout.LayoutParams(-1, -2)) }.also { bench = it }
        val lower = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(hand, LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = px(24) })
            addView(scroll, LinearLayout.LayoutParams(0, -1, 1f))
        }
        // A shade below the dial's ground by day as by night, so the cards and keys stand up from it
        val ground = if (Kit.dark) 0xFF080B0A.toInt() else 0xFFE2DBCD.toInt()
        val root = object : FrameLayout(this) {
            private val p = Paint()
            init { setWillNotDraw(false) }
            /** The flat half is the bench: a shade apart from the dial's ground, meeting it in one line at the crease. */
            override fun onDraw(c: Canvas) {
                p.color = ground; c.drawRect(0f, at.bottom.toFloat(), width.toFloat(), height.toFloat(), p)
                p.color = Kit.HAIRLINE; c.drawRect(0f, at.bottom.toFloat(), width.toFloat(), at.bottom + px(1).toFloat(), p)
            }
        }.apply {
            setBackgroundColor(Kit.GROUND)
            addView(upper, FrameLayout.LayoutParams(-1, at.top))
            addView(lower, FrameLayout.LayoutParams(-1, -1).apply { topMargin = at.bottom })
            setOnApplyWindowInsetsListener { _, i ->
                val b = i.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                upper.setPadding(b.left + px(28), b.top + px(14), b.right + px(28), px(24))
                lower.setPadding(b.left + px(28), px(28), b.right + px(28), maxOf(b.bottom, px(12)) + px(14))
                WindowInsets.CONSUMED
            }
        }
        window.navigationBarColor = ground
        if (gathering) {
            gathering = false
            // The page gathers either side of the crease
            for ((v, from) in listOf(upper to px(40), lower to -px(28))) {
                v.alpha = 0f; v.translationY = from.toFloat()
                v.animate().alpha(1f).translationY(0f).setDuration(Flex.GATHER).setInterpolator(Kit.ease).start()
            }
        }
        return root
    }

    /** Either side of the dial: what the hands can't say. A name and an hour for a timer, laps for the watch. */
    private fun beside(): Pair<View, View> {
        fun word(small: String, big: () -> String): View = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            val v = text(big(), 30f, Kit.INK, displayFace = true).apply { gravity = Gravity.CENTER; maxLines = 2; ellipsize = android.text.TextUtils.TruncateAt.END }
            addView(text(small.uppercase(), 11.5f, Kit.CHAMPAGNE, 500).apply { letterSpacing = 0.2f; gravity = Gravity.CENTER })
            addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
            setPadding(px(8), 0, px(8), 0)
            sideLines += v to big
        }
        val now = System.currentTimeMillis()
        if (face == Face.STOPWATCH) {
            val w = Chrono.watch(this)
            val lens = Chrono.lapLengths(w.laps)
            if (lens.isEmpty()) return word("Lap") { if (w.running) "1" else "None" } to word("Bezel") { Chrono.scale(this).name.lowercase().replaceFirstChar { it.uppercase() } }
            return word("Lap ${w.laps.size + if (w.running) 1 else 0}") { Chrono.clock(if (w.running) Chrono.watch(this).elapsed(System.currentTimeMillis()) - w.laps.last() else lens.last(), tenths = true) } to
                word("Best lap") { Chrono.clock(lens.min(), tenths = true) }
        }
        val t = Chrono.timers(this).sortedWith(compareBy<Chrono.Timer> { !it.ringing }.thenBy { if (it.running) 0 else 1 }.thenBy { it.remaining(now) }).firstOrNull()
            ?: return word("Length") { Chrono.words(lengthChosen) } to word("Would ring at") { hour(System.currentTimeMillis() + lengthChosen) }
        return word("Timer") { t.label.ifBlank { Chrono.words(t.length) } } to
            word(if (t.ringing) "Time is up" else if (t.running) "Rings at" else "Paused at") { if (t.ringing) "Now" else if (t.running) hour(t.endsAt!!) else Chrono.clock(t.left) }
    }

    private fun hour(at: Long) = java.time.Instant.ofEpochMilli(at).atZone(java.time.ZoneId.systemDefault()).toLocalTime().let { "%02d:%02d".format(it.hour, it.minute) }

    private val lengths = listOf(1, 3, 5, 10, 15, 30, 60)

    /** The common lengths in one row, all of them in sight: no scrolling with a floury hand. */
    private fun minuteKeys(pick: (Int) -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        lengths.forEachIndexed { i, m ->
            addView(text("$m", 15f, Kit.INK, 500).apply {
                gravity = Gravity.CENTER; contentDescription = if (m == 60) "1 hour" else "$m min"
                background = com.cerniera.kit.rounded(Kit.RAISED, px(22).toFloat(), Kit.HAIRLINE, px(1))
                setOnClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM); pick(m) }
            }, LinearLayout.LayoutParams(0, px(48), 1f).apply { if (i > 0) marginStart = px(5) })
        }
    }

    private fun timerBench(b: LinearLayout) {
        fun add(v: View, top: Int = 0) = b.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(top) })
        val list = Chrono.timers(this)
        if (list.isEmpty()) {
            val drums = LengthDial(this, lengthChosen) { lengthChosen = it; dial?.let { d -> fill(d, System.currentTimeMillis()) }; sides() }
            add(minuteKeys { m -> lengthChosen = m * 60_000L; drums.set(lengthChosen); dial?.let { d -> fill(d, System.currentTimeMillis()) }; sides() })
            add(drums, 14)
            add(text("Minutes above, or roll the drums, then Start.", 12.5f, Kit.MUTED).apply { setPadding(px(4), 0, 0, 0) }, 12)
            return
        }
        add(timersCard(list))
        add(eyebrow("Start another · minutes"))
        add(minuteKeys { m -> Chrono.begin(this, m * 60_000L); render() })
        add(text("Hold a timer for +1 min, reset or remove.", 12.5f, Kit.MUTED).apply { setPadding(px(4), 0, 0, 0) }, 12)
    }

    private fun watchBench(b: LinearLayout) {
        fun add(v: View, top: Int = 0) = b.addView(v, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(top) })
        val scale = Chrono.scale(this)
        add(lapsCard(Chrono.watch(this)))
        add(eyebrow("The bezel"))
        add(Segmented(this, listOf("Tachymeter", "Pulsometer", "Plain"), scale.ordinal) { i -> Chrono.setScale(this, Chrono.Scale.values()[i]); render() })
        bezelWords(scale)?.let { add(text(it, 13.5f, Kit.MUTED).apply { setPadding(px(4), 0, 0, 0) }, 10) }
    }

    private val sideLines = mutableListOf<Pair<TextView, () -> String>>()
    private fun sides() = sideLines.forEach { (v, words) -> words().let { if (v.text.toString() != it) v.text = it } }

    // ---- What sits beside the dial --------------------------------------------------------------

    private fun details(s: Screen) { if (face == Face.TIMER) timerDetails(s) else watchDetails(s) }

    private fun timerDetails(s: Screen) {
        val list = Chrono.timers(this)
        val ringing = list.filter { it.ringing }
        if (ringing.isNotEmpty()) {
            s.add(Card(this).apply {
                ringing.forEach { t -> row(Row(this@CronografoActivity, "Time is up", t.label.ifBlank { Chrono.words(t.length) }, endValue("0:00", Kit.INK))) }
            }, px(16))
            s.add(primary("Stop") { TimerRing.send(this, TimerRing.STOP) }, px(10))
            s.add(primary("One more minute", filled = false) { TimerRing.send(this, TimerRing.MORE) }, px(10))
        }
        if (list.isEmpty()) {
            // Nothing set: the drums, a few common lengths, and Start
            s.section("Set a timer")
            val drums = LengthDial(this, lengthChosen) { lengthChosen = it; dial?.let { d -> fill(d, System.currentTimeMillis()) } }
            s.add(drums)
            val presets = listOf(1, 3, 5, 10, 15, 30, 60)
            s.add(Chips(this, presets.map { if (it == 60) "1 h" else "$it min" }, presets.indexOf((lengthChosen / 60_000).toInt()).coerceAtLeast(-1)) { i ->
                lengthChosen = presets[i] * 60_000L; drums.set(lengthChosen); dial?.let { d -> fill(d, System.currentTimeMillis()) }
            }, px(10))
            val label = field("Label (optional)")
            s.add(label, px(10))
            s.add(primary("Start") { if (lengthChosen >= 1000) { Chrono.begin(this, lengthChosen, label.text.toString().trim()); render() } }, px(14))
        } else {
            s.section("Timers")
            s.add(timersCard(list))
            s.add(text("Hold a timer for +1 min, reset or remove. Two running: the second shows in the register at 9.", 12.5f, Kit.MUTED).apply { tag = SECONDARY; setPadding(px(4), px(8), 0, 0) }, 0)
            s.add(primary("Add a timer", filled = false) { addSheet() }, px(14))
        }
    }

    private fun timerSheet(t: Chrono.Timer) {
        holding = t.id
        sheet = Sheet.show(this, t.label.ifBlank { Chrono.words(t.length) }, onClose = { sheet = null; holding = null; render() }) { sh ->
            // As it stands when it is touched, not as it stood when the sheet opened: it may have rung since
            fun live() = Chrono.timers(this).firstOrNull { it.id == t.id }
            sh.body.addView(primary("+1 min") {
                live()?.let { if (it.ringing) TimerRing.send(this, TimerRing.MORE) else Chrono.put(this, Chrono.addMinute(it, System.currentTimeMillis())) }; sh.dismiss()
            })
            sh.body.addView(primary("Reset to ${Chrono.words(t.length)}", filled = false) {
                live()?.let { if (it.ringing) TimerRing.send(this, TimerRing.STOP) else Chrono.put(this, Chrono.reset(it)) }; sh.dismiss()
            },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
            sh.body.addView(primary("Remove", filled = false) {
                if (live()?.ringing == true) TimerRing.send(this, TimerRing.STOP)
                Chrono.remove(this, t.id); sh.dismiss()
            },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10); bottomMargin = px(16) })
        }
    }

    private fun addSheet(d: TimerDraft = TimerDraft(lengthChosen)) {
        adding = d
        lateinit var label: android.widget.EditText
        sheet = Sheet.show(this, "New timer", onClose = { sheet = null; adding = null; render() }, action = "Start" to { sh ->
            if (d.length >= 1000) Chrono.begin(this, d.length, d.label.trim()); sh.dismiss()
        }) { sh ->
            val ld = LengthDial(this, d.length) { d.length = it }
            sh.body.addView(ld)
            val presets = listOf(1, 3, 5, 10, 15, 30, 60)
            sh.body.addView(Chips(this, presets.map { if (it == 60) "1 h" else "$it min" }, -1) { i -> d.length = presets[i] * 60_000L; ld.set(d.length) },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10) })
            label = field("Label (optional)", d.label).apply { onWords { d.label = it } }
            sh.body.addView(label, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(10); bottomMargin = px(16) })
            d.place.restore(this, sh, label)
        }
    }

    private fun watchDetails(s: Screen) {
        val w = Chrono.watch(this)
        val scale = Chrono.scale(this)
        s.section("The bezel")
        s.add(Segmented(this, listOf("Tachymeter", "Pulsometer", "Plain"), scale.ordinal) { i -> Chrono.setScale(this, Chrono.Scale.values()[i]); render() })
        val words = bezelWords(scale)
        if (words != null) s.add(text(words, 13.5f, Kit.MUTED).apply { setPadding(px(4), px(10), 0, 0) })

        s.section("Laps")
        s.add(lapsCard(w))
    }

    private fun timersCard(list: List<Chrono.Timer>): Card {
        val c = Card(this)
        list.sortedWith(compareBy<Chrono.Timer> { !it.ringing }.thenBy { if (it.running) 0 else 1 }.thenBy { it.id }).forEach { t ->
            val line = {
                val n = System.currentTimeMillis()
                when {
                    t.ringing -> "Time is up"
                    t.running -> "${Chrono.clock(t.remaining(n))} left · rings at " + java.time.Instant.ofEpochMilli(t.endsAt!!).atZone(java.time.ZoneId.systemDefault()).toLocalTime().let { "%02d:%02d".format(it.hour, it.minute) }
                    else -> "Paused at ${Chrono.clock(t.remaining(n))} of ${Chrono.words(t.length)}"
                }
            }
            val row = Row(this, t.label.ifBlank { Chrono.words(t.length) }, line(), endValue(if (t.running) "Pause" else if (t.ringing) "Stop" else "Start", Kit.CHAMPAGNE)) {
                val n = System.currentTimeMillis()
                when { t.ringing -> TimerRing.send(this, TimerRing.STOP); t.running -> Chrono.put(this, Chrono.pause(t, n)); else -> Chrono.put(this, Chrono.start(t, n)) }
                render()
            }
            row.setOnLongClickListener { timerSheet(t); true }
            listLines += row to line
            c.row(row)
        }
        return c
    }

    private fun lapsCard(w: Chrono.Watch): Card {
        val now = System.currentTimeMillis()
        val c = Card(this)
        if (w.laps.isEmpty()) c.row(Row(this, if (w.running) "Lap 1" else "No laps", if (w.running) "The lower pusher marks a lap" else "Start with the upper pusher, lap with the lower"))
        else {
            val lens = Chrono.lapLengths(w.laps)
            val best = lens.minOrNull()
            if (w.running) {
                val cur = Row(this, "Lap ${w.laps.size + 1}", Chrono.clock(w.elapsed(now) - w.laps.last(), tenths = true))
                listLines += cur to { Chrono.clock(Chrono.watch(this).elapsed(System.currentTimeMillis()) - w.laps.last(), tenths = true) }
                c.row(cur)
            }
            lens.withIndex().reversed().forEach { (i, len) ->
                c.row(Row(this, "Lap ${i + 1}", "${Chrono.clock(len, tenths = true)} · split ${Chrono.clock(w.laps[i], tenths = true)}",
                    if (lens.size > 1 && len == best) endValue("Best", Kit.CHAMPAGNE) else null))
            }
        }
        return c
    }

    /** What the bezel reads, in words, once the hand has stopped (or at the last lap). */
    private fun bezelWords(scale: Chrono.Scale): String? {
        val w = Chrono.watch(this); val now = System.currentTimeMillis()
        val read = if (w.laps.isNotEmpty()) Chrono.lapLengths(w.laps).last() else w.elapsed(now)
        return when (scale) {
            Chrono.Scale.TACHYMETER -> Chrono.tachymeter(read)?.let { "$it an hour over a measured mile or kilometre" } ?: "Time a measured mile or kilometre (7 to 60 seconds) and the bezel gives the speed"
            Chrono.Scale.PULSOMETER -> Chrono.pulsometer(read)?.let { "$it beats a minute, from 15 beats" } ?: "Start, count 15 beats, stop: the bezel gives the heart rate"
            Chrono.Scale.PLAIN -> null
        }
    }

    /** How it works (30 Nov 2026): folded under the dial, in place of the doctrine card at the foot. */
    private fun notes(s: Screen) {
        s.add(howItWorks("The registers, the pushers and the fold", listOf(
            "One dial" to "Start a second timer and a register swells out of the face at 9 o'clock while the first moves aside, as a mono-compax becomes a bi-compax.",
            "Left alone" to "Once running, the bezel's numerals and the minute track fall back, leaving the hands and the register. A touch brings them back.",
            "The pushers" to "They sit low in the screen's edge at 2 and 4 o'clock and rise when your hand comes to the glass, receding 3.2 seconds after.",
            "The fold" to "Half-folded on a worktop, the dial stands above the crease; the pushers, the lengths and the laps lie below it. Folding or unfolding stops a timer that has run out.",
        )), px(18))
    }

    /** Where the dial and pushers landed, for the four-shape check (files/chrono-layout.json). */
    private fun record(root: View) {
        // On the page itself, so it goes when the page goes (see Panes.record)
        root.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (root.height <= 0) return@addOnLayoutChangeListener
            fun box(v: View?): String? { if (v == null || v.height <= 0 || !v.isShown) return null; val p = IntArray(2); v.getLocationInWindow(p); return "[${p[0]}, ${p[1]}, ${p[0] + v.width}, ${p[1] + v.height}]" }
            val o = IntArray(2).also { root.getLocationInWindow(it) }
            val parts = listOf("dial" to dial, "pusher-top" to pushers.getOrNull(0), "pusher-bottom" to pushers.getOrNull(1))
                .mapNotNull { (k, v) -> box(v)?.let { "\"$k\": $it" } }.joinToString(", ")
            val json = "{\"face\": \"${face.name}\", \"half\": ${crease != null}, \"rotation\": ${display?.rotation ?: 0}, \"origin\": [${o[0]}, ${o[1]}], \"view\": [${root.width}, ${root.height}], \"parts\": {$parts}}"
            runCatching { java.io.File(filesDir, "chrono-layout.json").writeText(json) }
            if (crease != null) root.postDelayed({ if (root.isAttachedToWindow) Flex.record(this@CronografoActivity, "cronografo", crease, root, mapOf("high dial" to dial, "low top" to keys?.first, "low bottom" to keys?.second, "low bench" to bench)) }, 600)
            else Flex.record(this@CronografoActivity, "cronografo", null, root, emptyMap())
        }
    }
}
