package com.cerniera.sveglia

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.LinearLayout
import com.cerniera.kit.Hinge
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * The wake screen, over the lock screen. During the dawn it is only sky, sun and time, the screen
 * brightening with it. Once it rings: tap anywhere to snooze for nine minutes; fold or unfold the
 * phone to stop, because the hand that moves the hinge is awake.
 *
 * Half-folded (flex mode, 25 Dec 2026) the sky and the time keep to the upright half, and two large
 * keys lie on the flat one: Snooze at a touch, Stop only when it is pressed and held.
 */
class WakeActivity : Activity(), Hinge.Listener {
    private lateinit var clock: ClockView
    private lateinit var mattina: MattinaView
    private lateinit var controls: LinearLayout
    private lateinit var snoozeBtn: View
    private lateinit var stopBtn: android.widget.TextView
    private lateinit var hinge: Hinge
    private val h = Handler(Looper.getMainLooper())
    private var wide = false
    private var shared = false
    private lateinit var keys: LinearLayout
    private lateinit var snoozeKey: Slab
    private lateinit var stopKey: Slab
    private lateinit var posture: Posture
    private val flexed get() = posture.crease != null
    /** Dawn, half-folded: when the one key was last asked for. */
    private var askedAt = 0L
    private val onLive: () -> Unit = { h.post { update() } }

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        setShowWhenLocked(true)
        setTurnScreenOn(true)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        wide = Hinge.unfolded(this)
        hinge = Hinge(this, this)

        clock = ClockView(this)
        // One sky with Solco: over Solco the screen is see-through and Solco draws the dawn behind the time
        shared = SharedDawn.active(this)
        if (shared) {
            window.addFlags(WindowManager.LayoutParams.FLAG_SHOW_WALLPAPER)
            window.setBackgroundDrawable(android.graphics.drawable.ColorDrawable(0))
            clock.seeThrough = true
        }
        controls = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER; alpha = 0f }
        fun pill(label: String, filled: Boolean, onTap: () -> Unit) = text(label, 16f, if (filled) 0xFF0E1311.toInt() else 0xFFF6F1E6.toInt(), 500).apply {
            setPadding(px(26), px(16), px(26), px(16))
            background = rounded(if (filled) 0xFFD9BB86.toInt() else 0xE6141B17.toInt(), px(28).toFloat(), 0x40F6F1E6, px(1))
            setOnClickListener { onTap() }
        }
        snoozeBtn = pill("Snooze 9 min", false) { RingService.send(this, RingService.SNOOZE) }
        stopBtn = pill("Stop", true) { RingService.send(this, RingService.STOP) }
        controls.addView(snoozeBtn, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = px(12) })
        controls.addView(stopBtn)

        snoozeKey = Slab(this, "Snooze", "Nine minutes", bright = true, hold = false) { RingService.send(this, RingService.SNOOZE) }
        stopKey = Slab(this, "Stop", "Press and hold", bright = false, hold = true) { RingService.send(this, RingService.STOP) }
        keys = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL; visibility = View.GONE
            // Snooze is the larger and the nearer to a left hand or a right: it is what a half-asleep hand wants
            addView(snoozeKey, LinearLayout.LayoutParams(0, -1, 1.5f).apply { marginEnd = px(18) })
            addView(stopKey, LinearLayout.LayoutParams(0, -1, 1f))
        }
        Flex.forTests(this)
        posture = Posture(this, clock) { crease ->
            clock.fold = crease?.top?.toFloat() ?: 0f; mattina.fold = clock.fold
            if (crease != null) {
                val foot = maxOf(clock.rootWindowInsets?.getInsets(WindowInsets.Type.systemBars())?.bottom ?: 0, px(12))
                keys.layoutParams = FrameLayout.LayoutParams(-1, clock.height - crease.bottom - px(36) - foot - px(20)).apply {
                    topMargin = crease.bottom + px(36); marginStart = px(28); marginEnd = px(28)
                }
            }
            update()
        }

        mattina = MattinaView(this).apply { alpha = 0f }
        setContentView(FrameLayout(this).apply {
            addView(clock, FrameLayout.LayoutParams(-1, -1))
            addView(mattina, FrameLayout.LayoutParams(-1, -1))
            setOnApplyWindowInsetsListener { v, insets ->
                val bar = insets.getInsets(WindowInsets.Type.systemBars()).bottom
                mattina.bottomInset = bar
                // Clear of a taskbar as well as the foot of the glass
                (controls.layoutParams as FrameLayout.LayoutParams).let { lp -> val m = maxOf(px(56), bar + px(24)); if (lp.bottomMargin != m) { lp.bottomMargin = m; controls.requestLayout() } }
                v.onApplyWindowInsets(insets)
            }
            addView(keys, FrameLayout.LayoutParams(-1, -2))
            addView(controls, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(56) })
        })
        // The sky runs behind transparent bars. Hiding them would make Android's one-time
        // "viewing full screen" hint swallow the first tap, which here is the snooze.
        window.setDecorFitsSystemWindows(false)
        window.statusBarColor = 0; window.navigationBarColor = 0
        clock.setOnTouchListener { _, e -> if (e.actionMasked == MotionEvent.ACTION_UP) tapped(); true }
    }

    override fun onStart() { super.onStart(); posture.start() }
    override fun onStop() { posture.stop(); super.onStop() }

    override fun onResume() {
        super.onResume()
        Live.listen(onLive)
        // On screen: the notification steps back, so its card doesn't lie over the time
        Live.watched = true; if (ringing()) RingService.send(this, RingService.SEEN)
        hinge.start()
        tick.run()
    }

    override fun onPause() {
        Live.unlisten(onLive); Live.watched = false
        // Left while it still rings: the notification comes forward again, so Stop is never far away
        if (ringing()) RingService.send(this, RingService.SEEN)
        hinge.stop()
        h.removeCallbacks(tick)
        super.onPause()
    }

    override fun onDestroy() {
        if (shared) SharedDawn.send(this, -1f)
        super.onDestroy()
    }

    private val tick = object : Runnable {
        override fun run() { update(); h.postDelayed(this, 1000) }
    }

    private fun update() {
        if (Live.phase == Live.Phase.IDLE) { if (shared) SharedDawn.send(this, -1f); finish(); return }
        if (Live.phase == Live.Phase.MORNING) { morning(); return }
        val p = Live.progress()
        if (shared) SharedDawn.send(this, p)
        clock.skyAt = Live.skyAt()
        clock.dawn = p
        clock.breathing = Live.phase == Live.Phase.RING
        clock.caption = when (Live.phase) {
            Live.Phase.RING -> Live.morning.ifEmpty { "Tap to snooze · fold to stop" }
            else -> Alarms.get(this, Live.id)?.label?.takeIf { it.isNotBlank() }
                ?: "Alarm at " + DateTimeFormatter.ofPattern("HH:mm").format(Instant.ofEpochMilli(Live.ringAt).atZone(ZoneId.systemDefault()))
        }
        val ringing = Live.phase == Live.Phase.RING
        snoozeBtn.visibility = if (ringing) View.VISIBLE else View.GONE
        stopBtn.text = if (ringing) "Stop" else "I'm awake: skip the alarm"
        window.attributes = window.attributes.apply { screenBrightness = Dawn.brightness(p) }
        Legible.bars(this, clock.inkNow != Legible.IRON)
        lay(ringing)
        // Giulietta: once ringing, the controls are part of the screen; during the dawn they wait for a touch
        if (Live.phase == Live.Phase.RING && controls.alpha < 1f) controls.animate().alpha(1f).setDuration(Kit.SETTLE).start()
    }

    /** Which controls are out: the pills as they always were, or half-folded the keys on the flat half. */
    private fun lay(ringing: Boolean) {
        val asked = System.currentTimeMillis() - askedAt < if (flexed) DAWN_KEY_MS else Kit.RECEDE_MS + 2 * Kit.SETTLE
        // During the dawn a control that can't be seen can't be pressed either: a blind touch low on the
        // glass only brings it up, and the alarm still rings
        controls.visibility = if (flexed) View.GONE else if (ringing || asked) View.VISIBLE else View.INVISIBLE
        if (controls.visibility != View.VISIBLE) { controls.animate().cancel(); controls.alpha = 0f }
        val out = flexed && (ringing || asked)
        snoozeKey.visibility = if (ringing) View.VISIBLE else View.GONE
        if (ringing) stopKey.say("Stop", "Press and hold") else stopKey.say("I'm awake", "Hold to skip the alarm")
        if (out && keys.visibility != View.VISIBLE) {
            keys.visibility = View.VISIBLE; keys.alpha = 0f; keys.translationY = -px(18).toFloat()
            keys.animate().alpha(1f).translationY(0f).setDuration(Flex.GATHER).setInterpolator(Kit.ease).withEndAction(null).start()
            keys.postDelayed({ Flex.record(this, if (ringing) "ringing" else "dawn", posture.crease, clock, mapOf("low snooze" to snoozeKey, "low stop" to stopKey)) }, 700)
        } else if (!out && keys.visibility == View.VISIBLE) { keys.animate().cancel(); keys.visibility = View.GONE }
    }

    /** Mattina: the morning under the time, until a touch, Back, or three quiet minutes. */
    private fun morning() {
        if (System.currentTimeMillis() > Live.morningUntil) { Live.end(snoozed = false); return }
        if (shared) SharedDawn.send(this, 1f)
        clock.skyAt = 0L
        clock.dawn = 1f
        clock.breathing = false
        clock.caption = java.time.LocalDate.now().format(DateTimeFormatter.ofPattern("EEEE d MMMM", java.util.Locale.UK))
        controls.visibility = View.GONE; keys.visibility = View.GONE
        window.attributes = window.attributes.apply { screenBrightness = Dawn.brightness(1f) }
        mattina.ink = clock.inkNow; mattina.sky = clock.skyNow
        Legible.bars(this, clock.inkNow != Legible.IRON)
        val p = Live.page
        if (p != null && mattina.page !== p) {
            mattina.page = p
            mattina.animate().alpha(1f).setDuration(Kit.SETTLE).start()
            Flex.record(this, "mattina", posture.crease, clock, emptyMap())
        }
    }

    @Deprecated("Back closes Mattina")
    override fun onBackPressed() {
        if (Live.phase == Live.Phase.MORNING) { Live.end(snoozed = false); return }
        @Suppress("DEPRECATION") super.onBackPressed()
    }

    private val recede = Runnable { if (Live.phase == Live.Phase.DAWN) controls.animate().alpha(0f).setDuration(Kit.SETTLE).start() }

    private fun tapped() {
        when (Live.phase) {
            Live.Phase.MORNING -> Live.end(snoozed = false)
            Live.Phase.RING -> RingService.send(this, RingService.SNOOZE)
            else -> { askedAt = System.currentTimeMillis(); update(); if (flexed) return
                controls.animate().alpha(1f).setDuration(Kit.QUICK).start()
                h.removeCallbacks(recede); h.postDelayed(recede, Kit.RECEDE_MS)
            }
        }
    }

    /** Folding or unfolding stops it: from the hinge sensor, or from the screen changing. */
    override fun onAngle(angle: Float) { if (left.at(angle) && ringing()) RingService.send(this, RingService.STOP) }
    private val left = LeftHalf()

    override fun onFold(opened: Boolean, fast: Boolean) { if (ringing()) RingService.send(this, RingService.STOP) }

    /** The fold stops the dawn or the ring; once Mattina is showing it only moves the page to the other screen. */
    private fun ringing() = Live.phase == Live.Phase.DAWN || Live.phase == Live.Phase.RING

    override fun onConfigurationChanged(c: Configuration) {
        super.onConfigurationChanged(c)
        val nowWide = Hinge.unfolded(this)
        if (nowWide != wide && ringing()) RingService.send(this, RingService.STOP)
        wide = nowWide
        clock.invalidate(); mattina.invalidate()
    }

    private companion object {
        /** Long enough to find the key and hold it. */
        const val DAWN_KEY_MS = 7000L
    }
}
