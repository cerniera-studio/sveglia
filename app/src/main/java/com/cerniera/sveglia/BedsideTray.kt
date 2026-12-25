package com.cerniera.sveglia

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.cerniera.kit.Kit
import com.cerniera.kit.eyebrow
import com.cerniera.kit.pressable
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import com.cerniera.kit.withAlpha
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId

/**
 * What lies on the flat half of a half-folded bedside clock (flex mode, 25 Dec 2026). Dark until a hand
 * comes to it; then it rises out of the crease with the two things a bedside is asked for last: the
 * next alarm, for that one day (Deroga's drum), and a timer. Left alone it sinks away again.
 *
 * Nothing here changes an alarm by accident. Rolling the drum only offers a time, which is set by its
 * own key; letting the day off is pressed and held; and if the tray sinks first, nothing has changed.
 */
@SuppressLint("ViewConstructor")
class BedsideTray(ctx: Context, private val changed: () -> Unit, private val moved: () -> Unit, private val close: () -> Unit) : FrameLayout(ctx) {
    var up = false
        private set
    private var crease: Rect? = null
    private var held = false
    private var night: LinearLayout? = null
    private var clockwork: LinearLayout? = null
    private val named = linkedMapOf<String, View?>()
    private val pane = object : LinearLayout(ctx) {
        private val p = Paint(Paint.ANTI_ALIAS_FLAG)
        init { setWillNotDraw(false) }
        /** The tray's own surface: lit faintly along the crease it rose from, one hairline between its halves. */
        override fun onDraw(c: Canvas) {
            val w = width.toFloat(); val h = height.toFloat(); val hair = context.px(1).toFloat()
            p.shader = LinearGradient(0f, 0f, 0f, h, 0xFF121916.toInt(), 0xFF080B0A.toInt(), Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, h, p)
            p.shader = LinearGradient(0f, 0f, w, 0f, intArrayOf(withAlpha(Kit.Fixed.CHAMPAGNE, 0f), withAlpha(Kit.Fixed.CHAMPAGNE, 0.55f), withAlpha(Kit.Fixed.CHAMPAGNE, 0f)), null, Shader.TileMode.CLAMP)
            c.drawRect(0f, 0f, w, hair, p)
            val x = (night?.parent as? View)?.right?.toFloat() ?: return
            p.shader = LinearGradient(0f, 0f, 0f, h, intArrayOf(withAlpha(Kit.Fixed.IVORY, 0f), withAlpha(Kit.Fixed.IVORY, 0.16f), withAlpha(Kit.Fixed.IVORY, 0f)), null, Shader.TileMode.CLAMP)
            c.drawRect(x, 0f, x + hair, h, p); p.shader = null
        }
    }

    private val sink = Runnable { lower() }
    private val tick = object : Runnable { override fun run() { count(); postDelayed(this, 500) } }
    private var counting: Pair<TextView, Int>? = null
    private val onChrono: () -> Unit = { if (up) { timer(); note() } }

    init { visibility = View.GONE }

    /** The posture changed: [at] is the crease, or null when the phone no longer stands half-folded. */
    fun stand(at: Rect?) {
        crease = at
        if (at == null) { lower(now = true); return }
        if (up) place()
    }

    private fun place() {
        val at = crease ?: return
        if (pane.parent == null) addView(pane)
        pane.layoutParams = LayoutParams(-1, -1).apply { topMargin = at.bottom }
    }

    fun raise() {
        if (crease == null) return
        rest()
        if (up) return
        up = true
        build(); place()
        visibility = View.VISIBLE
        pane.animate().cancel()
        pane.alpha = 0f; pane.translationY = -px(26).toFloat()
        pane.animate().alpha(1f).translationY(0f).setDuration(Flex.GATHER).setInterpolator(Kit.ease).withEndAction(null).start()
        Chrono.listen(onChrono); post(tick)
        moved()
        note()
    }

    private fun lower(now: Boolean = false) {
        removeCallbacks(sink); removeCallbacks(tick); Chrono.unlisten(onChrono)
        if (!up && visibility == View.GONE) return
        up = false
        pane.animate().cancel()
        val gone = Runnable { if (!up) { visibility = View.GONE; pane.removeAllViews(); night = null; clockwork = null; counting = null; named.clear() } }
        if (now) gone.run()
        else pane.animate().alpha(0f).translationY(-px(14).toFloat()).setDuration(Kit.GLIDE).setInterpolator(Kit.ease).withEndAction(gone).start()
        moved()
        note()
    }

    /** A finger on the glass holds the tray up; it sinks [REST] after the last one lifts. */
    fun held(on: Boolean) { held = on; rest() }

    private fun rest() {
        removeCallbacks(sink)
        if (held) return
        // Longer for anyone who has asked Android for more time to act
        val ms = context.getSystemService(AccessibilityManager::class.java)
            ?.getRecommendedTimeoutMillis(REST, AccessibilityManager.FLAG_CONTENT_CONTROLS or AccessibilityManager.FLAG_CONTENT_TEXT) ?: REST
        postDelayed(sink, ms.toLong())
    }

    override fun onDetachedFromWindow() { removeCallbacks(sink); removeCallbacks(tick); Chrono.unlisten(onChrono); super.onDetachedFromWindow() }

    fun parts(): Map<String, View?> = if (!up) emptyMap() else named.mapKeys { "low " + it.key }

    private fun note() { postDelayed({ Flex.record(context, "bedside", crease, this@BedsideTray, parts()) }, 700) }

    // ---- What it holds -----------------------------------------------------------------------

    private fun build() {
        pane.removeAllViews(); named.clear()
        fun half(weight: Float, inner: Int, outer: Int): LinearLayout {
            val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(px(outer), px(20), px(inner), px(20)) }
            // Everything fits as it stands; large print scrolls rather than being cut
            val s = ScrollView(context).apply { isVerticalScrollBarEnabled = false; isFillViewport = true; addView(col, LayoutParams(-1, -2)) }
            pane.addView(s, LinearLayout.LayoutParams(0, -1, weight))
            return col
        }
        night = half(1.35f, 28, 32)
        clockwork = half(1f, 32, 28).also { it.setPadding(px(28), px(20), px(32), px(20)) }
        alarm(); timer()
    }

    private fun quiet(label: String, onTap: () -> Unit) = text(label, 15f, Kit.Fixed.IVORY, 500).apply {
        gravity = Gravity.CENTER; minHeight = px(48); minWidth = px(48)
        setPadding(px(18), px(8), px(18), px(8))
        background = rounded(0, px(24).toFloat(), withAlpha(Kit.Fixed.IVORY, 0.18f), px(1))
        setOnClickListener { onTap() }; pressable()
    }

    /** The next alarm, for its one day. */
    private fun alarm() {
        val col = night ?: return
        col.removeAllViews()
        listOf("drum", "set", "skip", "back").forEach { named.remove(it) }
        val now = Alarm.now()
        val id = Alarms.next(context)?.id
        val a = id?.let { Alarms.get(context, it) }
        val date = a?.let { Alarms.derogaDate(context, it, now) }
        val stops = if (a != null && date != null) Deroga.stops(a, date, now) else emptyList()
        if (a == null || date == null || stops.isEmpty()) {
            col.gravity = Gravity.CENTER
            col.addView(text("No alarm set", 30f, Kit.Fixed.IVORY, displayFace = true).apply { gravity = Gravity.CENTER })
            col.addView(text("Add one in Sveglia and it can be rolled from here", 14f, Kit.MUTED).apply { gravity = Gravity.CENTER; setPadding(0, px(10), 0, 0) })
            return
        }
        col.gravity = Gravity.TOP
        val today = now.toLocalDate()
        val on = Deroga.onDay(date, today)
        val standing = Alarms.standing(context, a, now)
        val silent = standing != null && standing.at == null
        val stood = if (silent) null else standing?.at ?: a.time
        var chosen = stops.firstOrNull { it >= (stood ?: a.time) } ?: stops.last()
        val offered = chosen

        val head = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(48) }
        head.addView(caps(Deroga.day(date, today) + " only"), LinearLayout.LayoutParams(0, -2, 1f))
        val shift = text("", 14f, Kit.Fixed.IVORY, 450)
        head.addView(shift)
        col.addView(head)

        val keys = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        fun apply(d: Deroga?) { Alarms.derogate(context, a.id, d); changed(); alarm(); note() }
        lateinit var set: Slab
        lateinit var drum: RollDial
        fun describe() {
            val asIs = chosen == offered
            shift.text = if (silent && asIs) "Not ringing $on" else Deroga.shift(a.time, chosen)
            set.say(if (!asIs) "Ring at ${Deroga.clock(chosen)}" else if (silent) "Not ringing" else "Rings at ${Deroga.clock(chosen)}", "")
            // Nothing to set until the drum has moved: the key says what stands, and waits
            set.isEnabled = !asIs
            set.alpha = if (asIs) 0.5f else 1f
            // Let off, the hour under the needle isn't one that will ring: it stands back until it is rolled
            drum.alpha = if (silent && asIs) 0.4f else 1f
        }
        set = Slab(context, "Ring", "", bright = true, hold = false, small = true) { if (chosen != offered) apply(Deroga(date, chosen)) }
        drum = RollDial(context, stops, a.time, chosen) { t: LocalTime -> chosen = t; describe() }
        col.addView(drum, LinearLayout.LayoutParams(-1, -2))
        describe()
        keys.addView(set, LinearLayout.LayoutParams(0, px(56), 1.15f))
        val back = standing != null && a.time in stops
        val other = if (back) Slab(context, "Back to ${Deroga.clock(a.time)}", "", bright = false, hold = false, small = true) { apply(null) }
            else Slab(context, "Hold: not at all $on", "", bright = false, hold = true, small = true) { apply(Deroga(date, null)) }
        keys.addView(other, LinearLayout.LayoutParams(0, px(56), 1f).apply { marginStart = px(12) })
        col.addView(keys, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(16) })
        col.addView(text(Deroga.after(a, date, now), 13f, Kit.MUTED), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(12) })
        named["drum"] = drum; named["set"] = set; named[if (back) "back" else "skip"] = other
    }

    /** A timer: common lengths at a touch, or the one that is running. */
    private fun timer() {
        val col = clockwork ?: return
        col.removeAllViews(); counting = null
        named.keys.filter { it.startsWith("timer") || it == "done" }.forEach { named.remove(it) }
        val now = System.currentTimeMillis()
        val list = Chrono.timers(context)
        val t = list.sortedWith(compareBy<Chrono.Timer> { !it.ringing }.thenBy { !it.running }.thenBy { it.remaining(now) }).firstOrNull()

        val head = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL; minimumHeight = px(48) }
        head.addView(caps(if (list.size > 1) "Timer · 1 of ${list.size}" else "Timer"), LinearLayout.LayoutParams(0, -2, 1f))
        val done = quiet("Done") { close() }
        head.addView(done); named["done"] = done
        col.addView(head)

        if (t == null) {
            val lengths = listOf(5, 10, 15, 20, 30, 45)
            lengths.chunked(3).forEachIndexed { r, trio ->
                val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
                trio.forEachIndexed { i, m ->
                    val key = minutes(m) { Chrono.begin(context, m * 60_000L); timer(); note() }
                    row.addView(key, LinearLayout.LayoutParams(0, px(96), 1f).apply { if (i > 0) marginStart = px(10) })
                    named["timer $m"] = key
                }
                col.addView(row, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(if (r == 0) 16 else 10) })
            }
            col.addView(text("A touch starts it", 13f, Kit.MUTED), LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(14) })
            return
        }
        val clock = text("", 68f, if (t.ringing) Kit.ROSSO else Kit.Fixed.IVORY, displayFace = true).apply { gravity = Gravity.CENTER; maxLines = 1 }
        col.addView(clock, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(34) })
        counting = clock to t.id; count()
        val at = t.endsAt?.let { Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).toLocalTime() }
        val under = listOf(t.label.ifBlank { Chrono.words(t.length) }, if (t.ringing) "time is up" else if (at != null) "rings at ${Deroga.clock(at)}" else "paused").joinToString(" · ")
        col.addView(text(under, 14f, Kit.MUTED).apply { gravity = Gravity.CENTER }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(8) })
        val keys = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL }
        val more = Slab(context, "+1 min", "", bright = true, hold = false, small = true) {
            if (t.ringing) TimerRing.send(context, TimerRing.MORE) else Chrono.put(context, Chrono.addMinute(Chrono.timers(context).firstOrNull { it.id == t.id } ?: t, System.currentTimeMillis()))
            timer(); note()
        }
        val end = Slab(context, if (t.ringing) "Stop" else "Cancel", "", bright = false, hold = false, small = true) {
            if (t.ringing) TimerRing.send(context, TimerRing.STOP) else Chrono.remove(context, t.id)
            timer(); note()
        }
        keys.addView(more, LinearLayout.LayoutParams(0, px(56), 1f))
        keys.addView(end, LinearLayout.LayoutParams(0, px(56), 1f).apply { marginStart = px(12) })
        col.addView(keys, LinearLayout.LayoutParams(-1, -2).apply { topMargin = px(34) })
        named["timer clock"] = clock; named["timer more"] = more; named["timer end"] = end
    }

    private fun caps(s: String) = context.eyebrow(s).apply { setPadding(0, 0, 0, 0); setTextColor(Kit.Fixed.CHAMPAGNE) }

    private fun minutes(m: Int, onTap: () -> Unit) = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
        background = rounded(0xFF161E1A.toInt(), px(22).toFloat(), withAlpha(Kit.Fixed.IVORY, 0.12f), px(1))
        contentDescription = "$m minute timer"
        addView(text("$m", 34f, Kit.Fixed.IVORY, displayFace = true).apply { gravity = Gravity.CENTER })
        addView(text("MIN", 10.5f, Kit.Fixed.CHAMPAGNE, 600).apply { letterSpacing = 0.18f; gravity = Gravity.CENTER; setPadding(px(2), px(4), 0, 0) })
        isClickable = true
        setOnClickListener { it.performHapticFeedback(android.view.HapticFeedbackConstants.CONFIRM); onTap() }
        pressable()
    }

    private fun count() {
        val (v, id) = counting ?: return
        val t = Chrono.timers(context).firstOrNull { it.id == id } ?: return
        v.text = if (t.ringing) "0:00" else Chrono.clock(t.remaining(System.currentTimeMillis()))
    }

    private fun px(v: Int) = context.px(v)
    private fun text(s: CharSequence, size: Float, color: Int, weight: Int = 400, displayFace: Boolean = false) = context.text(s, size, color, weight, displayFace)

    private companion object {
        /** Twice the family's 3.2 seconds: there is a time to choose here, not one button to find. */
        const val REST = 6400
    }
}
