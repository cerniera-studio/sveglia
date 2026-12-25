package com.cerniera.sveglia

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.content.pm.ApplicationInfo
import android.graphics.Rect
import android.os.Handler
import android.os.Looper
import android.view.View
import androidx.core.util.Consumer
import androidx.window.java.layout.WindowInfoTrackerCallbackAdapter
import androidx.window.layout.FoldingFeature
import androidx.window.layout.WindowInfoTracker
import androidx.window.layout.WindowLayoutInfo
import com.cerniera.kit.Kit

/**
 * Flex mode (25 Dec 2026): the phone half open like a small laptop, the crease running across. The
 * upright half is for reading, the flat half for the hand, and nothing sits on the crease. Read from
 * the real fold, as Cielo's is, never from the window's shape: flat, folded, turned, or half open like
 * a book, every screen is as it always was.
 */
object Flex {
    /** Every opening and closing passes through half open: only a phone held there this long is in flex. */
    const val SETTLE = 450L
    /** How long a page takes to gather either side of the crease. */
    const val GATHER = 440L

    /** Tests only (debuggable builds, --es flex half): a crease across the middle of any wide window. */
    @Volatile var pretend = false
        private set

    fun forTests(a: Activity) {
        if (debuggable(a)) a.intent?.getStringExtra("flex")?.let { pretend = it == "half" }
    }

    fun debuggable(c: Context) = (c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0

    /** Where the crease runs, in the window, when the phone stands half open across it; else null. */
    fun crease(info: WindowLayoutInfo): Rect? = info.displayFeatures.filterIsInstance<FoldingFeature>()
        .firstOrNull { it.state == FoldingFeature.State.HALF_OPENED && it.orientation == FoldingFeature.Orientation.HORIZONTAL }
        ?.let { Rect(it.bounds) }

    /** Each half needs room for what it holds (dp). The turned cover never has it. */
    fun fits(width: Float, above: Float, below: Float) = width >= 600f && above >= 320f && below >= 320f

    /** Opening flat or closing takes effect at once; standing it half open waits, unless it opened that way. */
    fun waits(was: Boolean, now: Boolean, first: Boolean) = now && !was && !first

    fun between(a: Float, b: Float, k: Float) = a + (b - a) * k

    /** Tests only: what stands where on the glass, for .github/flex.sh. */
    fun record(c: Context, screen: String, crease: Rect?, over: View, parts: Map<String, View?>) {
        if (!debuggable(c)) return
        val o = IntArray(2).also { over.getLocationInWindow(it) }
        val boxes = parts.mapNotNull { (k, v) ->
            if (v == null || !v.isShown || v.height <= 0) null
            else { val at = IntArray(2).also { v.getLocationInWindow(it) }; "\"$k\": [${at[0]}, ${at[1]}, ${at[0] + v.width}, ${at[1] + v.height}]" }
        }.joinToString(", ")
        val fold = crease?.let { "[${it.top + o[1]}, ${it.bottom + o[1]}]" } ?: "null"
        runCatching {
            java.io.File(c.filesDir, "flex-layout.json").writeText(
                "{\"screen\": \"$screen\", \"flex\": ${crease != null}, \"crease\": $fold, \"view\": [${over.rootView.width}, ${over.rootView.height}], \"density\": ${c.resources.displayMetrics.density}, \"parts\": {$boxes}}")
        }
    }
}

/**
 * Tells one screen when the phone comes to stand half open, and when it leaves. [changed] is given the
 * crease in [view]'s own measure, or null for every other posture.
 */
class Posture(private val host: Activity, private val view: View, private val changed: (Rect?) -> Unit) {
    private val main = Handler(Looper.getMainLooper())
    private var tracker: WindowInfoTrackerCallbackAdapter? = null
    private val heard = Consumer<WindowLayoutInfo> { read(Flex.crease(it)) }
    private var first = true
    private var on = false
    private var waiting: Runnable? = null
    var crease: Rect? = null
        private set

    private val laid = View.OnLayoutChangeListener { _, l, t, r, b, ol, ot, or, ob ->
        if (r - l != or - ol || b - t != ob - ot) main.post { read(middle()) }
    }

    private fun middle() = host.windowManager.currentWindowMetrics.bounds.let { Rect(0, it.height() / 2, it.width(), it.height() / 2) }

    fun start() {
        first = true; on = true
        if (Flex.pretend) { view.addOnLayoutChangeListener(laid); view.post { read(middle()) }; return }
        // A phone whose system can't say how it is folded simply never enters flex mode
        tracker = runCatching {
            WindowInfoTrackerCallbackAdapter(WindowInfoTracker.getOrCreate(host)).also { it.addWindowLayoutInfoListener(host, host.mainExecutor, heard) }
        }.getOrNull()
    }

    fun stop() {
        on = false
        view.removeOnLayoutChangeListener(laid)
        tracker?.let { t -> runCatching { t.removeWindowLayoutInfoListener(heard) } }; tracker = null
        waiting?.let { main.removeCallbacks(it) }; waiting = null
        main.removeCallbacksAndMessages(null)
    }

    private fun read(at: Rect?) {
        if (!on) return
        if (!view.isLaidOut) { view.post { read(at) }; return }
        val w = host.windowManager.currentWindowMetrics.bounds
        val d = host.resources.displayMetrics.density
        val o = IntArray(2).also { view.getLocationInWindow(it) }
        val next = at?.takeIf { !host.isInMultiWindowMode && Flex.fits(w.width() / d, it.top / d, (w.height() - it.bottom) / d) }
            ?.let { Rect(it).apply { offset(-o[0], -o[1]) } }
        waiting?.let { main.removeCallbacks(it) }; waiting = null
        val wait = Flex.waits(crease != null, next != null, first)
        first = false
        if (next == crease) return
        val go = Runnable { waiting = null; crease = next; changed(next) }
        if (wait) { waiting = go; main.postDelayed(go, Flex.SETTLE) } else go.run()
    }
}

/**
 * A phone that was standing half-folded when it began to ring, then opened flat or shut: the hinge has
 * moved, though it never passed from one end to the other, which is all the Kit's hinge calls a fold.
 */
class LeftHalf {
    private var half: Boolean? = null
    /** True once, at the reading that leaves half-folded for flat or shut. */
    fun at(angle: Float): Boolean {
        if (half == null) half = angle in 40f..140f
        if (half != true || (angle < 150f && angle > 20f)) return false
        half = false
        return true
    }
}

/**
 * How far a drawn page has gathered above the crease: [k] is 0 as it always was, 1 standing half open.
 * The view reads [height] and [between] as it draws, and is asked to draw again until it settles.
 */
class Gather(private val view: View) {
    var k = 0f
        private set
    private var fold = 0f
    private var run: ValueAnimator? = null

    /** [top] is the crease's upper edge in the view, or 0 to leave. [now] skips the movement. */
    fun to(top: Float, now: Boolean) {
        if (top > 0f) fold = top
        val end = if (top > 0f) 1f else 0f
        run?.cancel(); run = null
        if (now || !view.isLaidOut) { k = end; view.invalidate(); return }
        run = ValueAnimator.ofFloat(k, end).apply {
            duration = Flex.GATHER; interpolator = Kit.ease
            addUpdateListener { k = it.animatedValue as Float; view.invalidate() }
            start()
        }
    }

    /** The height the page is drawn in: the whole view, closing up to the crease. */
    fun height(full: Float) = if (k == 0f) full else Flex.between(full, fold, k)
    fun between(flat: Float, half: Float) = if (k == 0f) flat else Flex.between(flat, half, k)
    /** The crease itself, for what is measured from it. */
    fun foldOr(full: Float) = if (fold > 0f) fold else full
}
