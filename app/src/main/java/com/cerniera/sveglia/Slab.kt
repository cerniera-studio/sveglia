package com.cerniera.sveglia

import android.animation.ValueAnimator
import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.os.Bundle
import android.os.SystemClock
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.withAlpha
import kotlin.math.min

/**
 * A key cut for a hand that isn't looking (flex mode, 25 Dec 2026): polished at its upper edge, sinking
 * a little under the finger. With [hold] it must be pressed and held for [HOLD] while rosso fills it
 * from the left, so a hand feeling across the table can't silence an alarm; let go early and it drains.
 * Anything that silences an alarm in flex mode is held; everything else is a touch.
 *
 * TalkBack's double tap is already a deliberate act, so it answers to that at once.
 */
@SuppressLint("ViewConstructor")
class Slab(ctx: Context, private var title: String, private var sub: String, private val bright: Boolean, private val hold: Boolean,
           private val small: Boolean = false, private val act: () -> Unit) : View(ctx) {
    private val p = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    private val r = RectF()
    private val clip = Path()
    private var sink = 0f
    private var fill = 0f
    private var draining: ValueAnimator? = null
    private var down = false
    private var since = 0L
    private var sinking: ValueAnimator? = null
    private var early = 0L
    private var quarter = 0

    init { isClickable = true; isFocusable = true; describe() }

    private fun describe() { contentDescription = if (sub.isEmpty()) title else "$title, ${sub.lowercase()}" }

    fun say(t: String, s: String) { if (t == title && s == sub) return; title = t; sub = s; describe(); invalidate() }

    private fun press(on: Boolean) {
        sinking?.cancel()
        sinking = ValueAnimator.ofFloat(sink, if (on) 1f else 0f).apply {
            duration = if (on) 70L else Kit.QUICK; addUpdateListener { sink = it.animatedValue as Float; invalidate() }; start()
        }
    }

    /** Timed by the clock, never by an animation: with animations turned off, a hold must still be held. */
    private val pour = object : Runnable {
        override fun run() {
            if (!down) return
            fill = ((SystemClock.uptimeMillis() - since) / HOLD.toFloat()).coerceIn(0f, 1f)
            // Felt as it fills, for an eye still shut
            val q = (fill * 4).toInt()
            if (q in 1..3 && q > quarter) performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            quarter = q
            invalidate()
            if (fill < 1f) { postOnAnimation(this); return }
            down = false; press(false); drain(Kit.GLIDE)
            performHapticFeedback(HapticFeedbackConstants.CONFIRM); act()
        }
    }

    private fun drain(ms: Long) {
        draining?.cancel()
        draining = ValueAnimator.ofFloat(fill, 0f).apply { duration = ms; interpolator = Kit.ease; addUpdateListener { fill = it.animatedValue as Float; invalidate() }; start() }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!isEnabled) return true
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                down = true; quarter = 0; press(true)
                performHapticFeedback(HapticFeedbackConstants.VIRTUAL_KEY)
                if (hold) { draining?.cancel(); since = SystemClock.uptimeMillis(); fill = 0f; early = 0L; postOnAnimation(pour) }
            }
            MotionEvent.ACTION_MOVE -> if (e.x < 0 || e.y < 0 || e.x > width || e.y > height) letGo(false)
            MotionEvent.ACTION_UP -> letGo(true)
            MotionEvent.ACTION_CANCEL -> letGo(false)
        }
        return true
    }

    private fun letGo(inside: Boolean) {
        if (!down) return
        down = false; press(false)
        if (hold) { early = System.currentTimeMillis(); removeCallbacks(pour); drain(Kit.QUICK); postInvalidateDelayed(HINT + 20) }
        else if (inside) { performHapticFeedback(HapticFeedbackConstants.CONFIRM); act() }
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean {
        if (action == AccessibilityNodeInfo.ACTION_CLICK && isEnabled) { act(); return true }
        return super.performAccessibilityAction(action, args)
    }

    /** A keyboard's Enter, a switch or a mouse's click by way of the system: deliberate, so it acts. */
    override fun performClick(): Boolean { super.performClick(); act(); return true }

    override fun onDetachedFromWindow() { down = false; removeCallbacks(pour); draining?.cancel(); sinking?.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val hair = context.px(1).toFloat()
        val inset = hair + context.px(2) * sink
        r.set(inset, inset, width - inset, height - inset)
        val rad = min(r.height() / 2f, context.px(if (small) 26 else 30).toFloat())
        clip.reset(); clip.addRoundRect(r, rad, rad, Path.Direction.CW)
        c.save(); c.clipPath(clip)
        p.style = Paint.Style.FILL
        // Nothing to press: no metal, only its words in a hairline
        val bright = this.bright && isEnabled
        val top = if (!isEnabled) 0 else if (bright) 0xFFE6CD9E.toInt() else 0xFF222C27.toInt()
        val foot = if (!isEnabled) 0 else if (bright) 0xFFC2A268.toInt() else 0xFF141B17.toInt()
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, if (sink > 0.5f) foot else top, foot, Shader.TileMode.CLAMP)
        c.drawRect(r, p); p.shader = null
        if (fill > 0f) {
            val x = r.left + r.width() * fill
            p.shader = LinearGradient(0f, r.top, 0f, r.bottom, Kit.Fixed.ROSSO, Kit.Fixed.LACQUER, Shader.TileMode.CLAMP)
            c.drawRect(r.left, r.top, x, r.bottom, p); p.shader = null
            p.color = withAlpha(Kit.Fixed.IVORY, 0.7f); c.drawRect(x - hair, r.top, x, r.bottom, p)
        }
        c.restore()
        // The polished edge: light along the top, falling away down the sides
        p.style = Paint.Style.STROKE; p.strokeWidth = hair
        p.shader = LinearGradient(0f, r.top, 0f, r.bottom, withAlpha(if (bright) 0xFFFFF6E2.toInt() else Kit.Fixed.IVORY, if (bright) 0.95f else 0.34f),
            withAlpha(if (bright) 0xFF7A6238.toInt() else Kit.Fixed.IVORY, if (bright) 0.8f else 0.06f), Shader.TileMode.CLAMP)
        c.drawRoundRect(r, rad, rad, p); p.shader = null; p.style = Paint.Style.FILL

        val ink = if (bright) 0xFF14100A.toInt() else Kit.Fixed.IVORY
        val line = if (hold && System.currentTimeMillis() - early < HINT) "Keep holding" else sub
        val room = width - context.px(if (small) 24 else 40)
        p.letterSpacing = 0f
        if (small) {
            p.typeface = Kit.sans(context, 500); p.textSize = context.px(15).toFloat()
            val t = if (line != sub) line else title
            while (p.measureText(t) > room && p.textSize > context.px(11)) p.textSize -= 0.5f
            p.color = ink; c.drawText(t, r.centerX(), r.centerY() + p.textSize * 0.35f, p)
            return
        }
        p.typeface = Kit.display(context); p.textSize = min(context.px(54).toFloat(), height * 0.34f)
        while (p.measureText(title) > room && p.textSize > context.px(22)) p.textSize -= 1f
        val big = p.textSize
        val gap = context.px(30).toFloat()
        val y = r.centerY() + big * 0.35f - (if (line.isEmpty()) 0f else gap * 0.45f)
        p.color = ink; c.drawText(title, r.centerX(), y, p)
        if (line.isEmpty()) return
        p.typeface = Kit.sans(context, 600); p.textSize = context.px(12).toFloat(); p.letterSpacing = 0.18f
        val caps = line.uppercase()
        while (p.measureText(caps) > room && p.textSize > context.px(10)) p.textSize -= 0.5f
        p.color = if (bright) withAlpha(ink, 0.8f) else if (fill > 0.5f) Kit.Fixed.IVORY else Kit.Fixed.CHAMPAGNE
        c.drawText(caps, r.centerX(), y + gap, p)
        p.letterSpacing = 0f
    }

    companion object {
        /** Long enough that a hand brushing past never fills it; short enough to do half awake. */
        const val HOLD = 900L
        private const val HINT = 1600L
    }
}
