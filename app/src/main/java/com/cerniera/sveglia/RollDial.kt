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
import android.view.HapticFeedbackConstants
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.VelocityTracker
import android.view.View
import android.view.ViewConfiguration
import android.view.accessibility.AccessibilityNodeInfo
import com.cerniera.kit.Kit
import com.cerniera.kit.blend
import com.cerniera.kit.px
import com.cerniera.kit.withAlpha
import java.time.LocalTime
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deroga's drum: one engraved cylinder lying on its side, the day's hours cut round it, turned under a
 * fixed needle. Time runs as it does on the family's skies, earlier to the left and later to the right,
 * and the drum follows the finger exactly at the needle, its engraving closing up as it turns away.
 *
 * The usual time is a champagne ring cut into the drum. Roll away from it and a champagne thread pays
 * out from the ring to the needle, thinner the further it is drawn: the exemption, at its true length.
 *
 * It turns sideways for a second reason: the sheet it lives in takes every downward drag as a pull to
 * close, so a drum rolled down for an earlier time would shut the sheet instead.
 *
 * Drag, flick, tap either side for one step, the arrow keys, a mouse wheel, or TalkBack's own gestures.
 */
@SuppressLint("ViewConstructor")
class RollDial(ctx: Context, private val stops: List<LocalTime>, private val usual: LocalTime, start: LocalTime, private val changed: (LocalTime) -> Unit) : View(ctx) {
    private fun min(t: LocalTime) = t.hour * 60 + t.minute
    private val at = stops.map { min(it) }
    private val home = min(usual)
    /** Minutes of the day under the needle. */
    private var pos = min(start).toFloat()
    private var index = nearest(pos)
    val time get() = stops[index]

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val slop = ViewConfiguration.get(ctx).scaledTouchSlop
    private var downX = 0f
    private var lastX = 0f
    private var dragging = false
    private var tracker: VelocityTracker? = null
    private var roll: ValueAnimator? = null
    /** Concentrato: 0 at rest, 1 at speed, when the finer engraving and the hours fall away. */
    private var haste = 0f

    private val body = RectF()
    private val clip = Path()
    private var metal: Shader? = null
    private var lid: Shader? = null
    private var sill: Shader? = null
    private var metalFor = 0 to false

    init {
        isFocusable = true; isClickable = true
        defaultFocusHighlightEnabled = false
        describe()
    }

    /** One minute's width at the needle. */
    private fun perMinute() = context.px(17) / 5f

    private fun nearest(m: Float) = at.indices.minByOrNull { abs(at[it] - m) } ?: 0

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(MeasureSpec.getSize(w), context.px(168))

    // ---- Turning it --------------------------------------------------------------------------

    private fun moveTo(m: Float) {
        pos = m
        val i = nearest(m)
        if (i != index) {
            index = i
            // The usual time is felt as well as seen: a firmer click as it passes the needle
            performHapticFeedback(if (at[i] == home) HapticFeedbackConstants.CONTEXT_CLICK else HapticFeedbackConstants.CLOCK_TICK)
            describe(); changed(time)
        }
        invalidate()
    }

    private fun glide(target: Float, ms: Long) {
        roll?.cancel()
        var last = pos
        roll = ValueAnimator.ofFloat(pos, target).apply {
            duration = ms; interpolator = Kit.ease
            addUpdateListener {
                val v = it.animatedValue as Float
                haste = maxOf(haste * 0.86f, (abs(v - last) / 12f).coerceAtMost(1f)); last = v
                if (it.animatedFraction >= 1f) haste = 0f
                moveTo(v)
            }
            start()
        }
    }

    private fun step(by: Int) {
        val i = (index + by).coerceIn(0, stops.size - 1)
        glide(at[i].toFloat(), Kit.QUICK)
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                roll?.cancel(); haste = 0f
                downX = e.x; lastX = e.x; dragging = false
                tracker?.recycle(); tracker = VelocityTracker.obtain().also { it.addMovement(e) }
            }
            MotionEvent.ACTION_MOVE -> {
                tracker?.addMovement(e)
                if (!dragging && abs(e.x - downX) > slop) {
                    dragging = true; lastX = e.x
                    // Sideways is the drum's; up and down stays the sheet's
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) {
                    var d = -(e.x - lastX) / perMinute()
                    lastX = e.x
                    // Past either end of the day it resists rather than stops dead
                    if ((pos < at.first() && d < 0) || (pos > at.last() && d > 0)) d *= 0.25f
                    haste = haste * 0.8f + (abs(d) / 14f).coerceAtMost(1f) * 0.2f
                    moveTo(pos + d)
                }
            }
            MotionEvent.ACTION_UP -> {
                if (dragging) {
                    tracker?.computeCurrentVelocity(1000)
                    val v = -(tracker?.xVelocity ?: 0f) / perMinute()
                    val carry = if (abs(v) > 60f) (v * 0.22f).coerceIn(-180f, 180f) else 0f
                    val to = at[nearest(pos + carry)].toFloat()
                    glide(to, (Kit.GLIDE + abs(to - pos) * 4).toLong().coerceAtMost(900))
                } else if (e.eventTime - e.downTime < ViewConfiguration.getLongPressTimeout()) {
                    // A tap to one side is one step that way
                    if (abs(e.x - width / 2f) > context.px(24)) step(if (e.x > width / 2f) 1 else -1)
                }
                release()
            }
            MotionEvent.ACTION_CANCEL -> { glide(at[nearest(pos)].toFloat(), Kit.SETTLE); release() }
        }
        return true
    }

    private fun release() { tracker?.recycle(); tracker = null; dragging = false }

    override fun onKeyDown(code: Int, e: KeyEvent?): Boolean = when (code) {
        KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_MINUS -> { step(-1); true }
        KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS -> { step(1); true }
        else -> super.onKeyDown(code, e)
    }

    override fun onGenericMotionEvent(e: MotionEvent): Boolean {
        if (e.isFromSource(InputDevice.SOURCE_CLASS_POINTER) && e.action == MotionEvent.ACTION_SCROLL) {
            val d = e.getAxisValue(MotionEvent.AXIS_VSCROLL).let { if (it != 0f) it else e.getAxisValue(MotionEvent.AXIS_HSCROLL) }
            if (d != 0f) { step(if (d > 0) 1 else -1); return true }
        }
        return super.onGenericMotionEvent(e)
    }

    private fun describe() {
        contentDescription = "Alarm time, " + Deroga.clock(time) + ", " + Deroga.shift(usual, time)
    }

    override fun onInitializeAccessibilityNodeInfo(n: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(n)
        n.className = "android.widget.SeekBar"
        if (index < stops.size - 1) n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_FORWARD)
        if (index > 0) n.addAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_SCROLL_BACKWARD)
    }

    override fun performAccessibilityAction(action: Int, args: Bundle?): Boolean = when (action) {
        AccessibilityNodeInfo.ACTION_SCROLL_FORWARD -> { step(1); true }
        AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD -> { step(-1); true }
        else -> super.performAccessibilityAction(action, args)
    }

    override fun onFocusChanged(gain: Boolean, direction: Int, previous: android.graphics.Rect?) { super.onFocusChanged(gain, direction, previous); invalidate() }

    override fun onDetachedFromWindow() { roll?.cancel(); super.onDetachedFromWindow() }

    // ---- Drawing it --------------------------------------------------------------------------

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val cx = w / 2f
        val hair = context.px(1).toFloat()
        val away = time != usual

        // The time under the needle, champagne once it is no longer the usual one
        p.shader = null; p.style = Paint.Style.FILL; p.textAlign = Paint.Align.CENTER
        p.typeface = Kit.display(context); p.textSize = context.px(68).toFloat()
        p.color = if (away) Kit.CHAMPAGNE else Kit.INK
        c.drawText(Deroga.clock(time), cx, context.px(62).toFloat(), p)

        // The drum: turned metal, its light a little left of the needle, falling into shade as it curves away
        val dark = Kit.dark
        body.set(hair, context.px(84).toFloat(), w - hair, context.px(160).toFloat())
        if (metal == null || metalFor != (width to dark)) { forge(w, dark); metalFor = width to dark }
        val corner = context.px(14).toFloat()
        c.save()
        clip.rewind(); clip.addRoundRect(body, corner, corner, Path.Direction.CW); c.clipPath(clip)
        p.shader = metal; c.drawRect(body, p)
        // The lathe's fine lines, along the way it turns
        p.shader = null
        val pitch = hair * 2f
        var y = body.top + pitch; var light = true
        while (y < body.bottom) {
            p.color = withAlpha(if (light) 0xFFFFFF else 0x000000, if (dark) 0.022f else 0.03f)
            c.drawRect(body.left, y, body.right, y + hair, p)
            y += pitch; light = !light
        }
        // It sits in the sheet, not on it: the case's shadow above, a softer one at the foot
        p.shader = lid; c.drawRect(body.left, body.top, body.right, body.top + context.px(12), p)
        p.shader = sill; c.drawRect(body.left, body.bottom - context.px(10), body.right, body.bottom, p)
        p.shader = null

        // The engraving, wrapped round the cylinder: true to the finger at the needle, closing up at the ends
        val r = body.width() / 2f - context.px(6)
        val per = perMinute()
        val quarter = PI.toFloat() / 2f
        val reach = r * quarter / per
        fun turn(m: Float) = (m - pos) * per / r
        val calm = 1f - haste
        val foot = body.bottom - context.px(9)
        val ink = if (dark) Kit.Fixed.IVORY else 0xFF1D1B19.toInt()
        val first = (((pos - reach) / 5f).toInt() - 1).coerceAtLeast(0); val last = (((pos + reach) / 5f).toInt() + 1).coerceAtMost(288)
        p.typeface = Kit.sans(context, 600); p.textSize = context.px(14).toFloat()
        for (k in first..last) {
            val m = k * 5f
            val a = turn(m); if (abs(a) >= quarter) continue
            val x = cx + r * sin(a); val face = cos(a)
            val hour = k % 12 == 0; val half = k % 6 == 0
            // Time already gone by today can't be chosen, and is cut fainter
            val open = if (m >= at.first() && m <= at.last()) 1f else 0.35f
            val depth = face * open * (if (hour) 0.95f else if (half) 0.75f * (0.4f + 0.6f * calm) else 0.5f * calm)
            val tall = context.px(if (hour) 20 else if (half) 15 else 10)
            // Each cut has a lit lip on its far side
            p.color = withAlpha(0xFFFFFF, (if (dark) 0.16f else 0.75f) * face * calm)
            c.drawRect(x + hair * 0.6f, foot - tall, x + hair * 1.5f, foot, p)
            p.color = withAlpha(ink, depth)
            c.drawRect(x - hair * 0.65f, foot - tall, x + hair * 0.65f, foot, p)
            if (hour && k < 288) {
                val n = "%02d".format(k / 12); val base = foot - tall - context.px(7)
                p.textScaleX = 0.35f + 0.65f * face
                if (!dark) { p.color = withAlpha(0xFFFFFF, 0.7f * face); c.drawText(n, x, base + hair, p) }
                p.color = withAlpha(ink, (0.15f + 0.8f * face * face) * open * (0.35f + 0.65f * calm))
                c.drawText(n, x, base, p)
                p.textScaleX = 1f
            }
        }

        // The usual time's ring, and the thread drawn out from it to the needle
        val ha = turn(home.toFloat()).coerceIn(-quarter, quarter)
        val hx = cx + r * sin(ha)
        val ty = body.top + context.px(15)
        val far = (abs(home - pos) / 180f).coerceAtMost(1f)
        if (abs(hx - cx) > hair) {
            p.style = Paint.Style.STROKE; p.strokeCap = Paint.Cap.ROUND; p.strokeWidth = hair * (2.6f - 1.5f * far)
            p.color = withAlpha(0x000000, if (dark) 0.45f else 0.22f)
            c.drawLine(hx, ty + hair * 1.6f, cx, ty + hair * 1.6f, p)
            p.color = Kit.CHAMPAGNE; c.drawLine(hx, ty, cx, ty, p)
            p.style = Paint.Style.FILL
        }
        val seen = cos(ha).coerceAtLeast(0f)
        if (seen > 0.02f) {
            // Cut above and below, so the hour it falls on stays clear
            val half = hair * 1.2f * seen; val low = foot - context.px(20)
            p.color = withAlpha(Kit.CHAMPAGNE, 0.4f + 0.6f * seen)
            c.drawRect(hx - half, body.top, hx + half, ty, p)
            c.drawRect(hx - half, low, hx + half, body.bottom, p)
            val ring = context.px(1) * 4.6f * (0.4f + 0.6f * seen); val wide = ring * (0.35f + 0.65f * seen)
            c.drawOval(hx - wide, ty - ring, hx + wide, ty + ring, p)
            p.color = if (dark) 0xFF29332D.toInt() else 0xFFDDD3BF.toInt()
            c.drawOval(hx - wide * 0.45f, ty - ring * 0.45f, hx + wide * 0.45f, ty + ring * 0.45f, p)
        }
        c.restore()

        // The needle, fixed to the case: a pointer above and a hair at the scale, clear of the hour between
        p.color = ink
        val u = context.px(1).toFloat()
        clip.rewind(); clip.moveTo(cx - 6 * u, body.top - 6 * u); clip.lineTo(cx + 6 * u, body.top - 6 * u)
        clip.lineTo(cx + u, body.top + 9 * u); clip.lineTo(cx - u, body.top + 9 * u); clip.close()
        c.drawPath(clip, p)
        c.drawRect(cx - u, foot - 20 * u, cx + u, body.bottom, p)

        p.style = Paint.Style.STROKE; p.strokeWidth = if (isFocused) hair * 2 else hair
        p.color = if (isFocused) Kit.CHAMPAGNE else withAlpha(ink, 0.2f)
        c.drawRoundRect(body, corner, corner, p)
        p.style = Paint.Style.FILL
    }

    /** The metal for this width and light: a true cylinder's shading, sampled across it. */
    private fun forge(w: Float, dark: Boolean) {
        val lit = if (dark) 0xFF4A554D.toInt() else 0xFFFBF6EA.toInt()
        val mid = if (dark) 0xFF29332D.toInt() else 0xFFDDD3BF.toInt()
        val shade = if (dark) 0xFF070A08.toInt() else 0xFF8F836D.toInt()
        val n = 24
        val colours = IntArray(n + 1) { i ->
            val l = cos(asin(i * 2f / n - 1f) + 0.28f).coerceAtLeast(0f)
            if (l > 0.8f) blend(mid, lit, (l - 0.8f) / 0.2f) else blend(shade, mid, l / 0.8f)
        }
        metal = LinearGradient(body.left, 0f, body.right, 0f, colours, null, Shader.TileMode.CLAMP)
        lid = LinearGradient(0f, body.top, 0f, body.top + context.px(12), withAlpha(0x000000, if (dark) 0.55f else 0.26f), 0, Shader.TileMode.CLAMP)
        sill = LinearGradient(0f, body.bottom - context.px(10), 0f, body.bottom, 0, withAlpha(0x000000, if (dark) 0.4f else 0.16f), Shader.TileMode.CLAMP)
    }
}
