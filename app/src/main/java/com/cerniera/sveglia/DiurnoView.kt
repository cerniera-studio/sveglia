package com.cerniera.sveglia

import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.view.View
import com.cerniera.kit.Hinge
import com.cerniera.kit.Kit
import com.cerniera.kit.blend
import com.cerniera.kit.px
import com.cerniera.kit.withAlpha
import java.time.Duration
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/**
 * Diurno's stand (10 Dec 2026). Every element has a cause:
 *
 * - **The horizon** is the crease when the phone stands half-folded and turned, as at night; on any
 *   other shape it sits two thirds of the way down.
 * - **The sun** stands at its real height over the sky's place (the Kit's sun, as Solco's and the
 *   dawn's), scaled so this latitude's midsummer noon reaches the top of the sky. It keeps to the left;
 *   below the horizon only its glow shows, as at dawn.
 * - **Posts** stand to the sun's right, three hours of the afternoon across the sky. Each slides
 *   towards the sun as its time nears and rises as it goes, so the next thing is the tallest and the
 *   nearest; when its time comes it stands at the sun. Leave-by and anything late are rosso.
 * - **The line** under the horizon says the one thing that matters now.
 * - The time glides against burn-in, as the night's does. Nothing else moves but time itself.
 */
class DiurnoView(ctx: Context) : View(ctx) {
    var scene = Diurno.Scene(emptyList(), "")
        set(v) { field = v; contentDescription = v.line.ifEmpty { "Clock" }; invalidate() }
    /** By day the room is lit: never dimmer than about half. */
    var dim = 1f
        set(v) { field = v.coerceIn(0.5f, 1f); invalidate() }

    private val p = Paint(Paint.ANTI_ALIAS_FLAG)
    private val fmt = DateTimeFormatter.ofPattern("HH:mm")
    private val born = System.currentTimeMillis()
    private val ivory = Kit.Fixed.IVORY
    private val champagne = Kit.Fixed.CHAMPAGNE
    private val rosso = Kit.Fixed.ROSSO

    /** Flex mode: the day stands on a horizon just above the crease, and the flat half rests dark. */
    private val gather = Gather(this)
    fun fold(top: Float, now: Boolean) = gather.to(top, now)

    init { contentDescription = "Clock" }

    private val tick = object : Runnable {
        override fun run() { invalidate(); postDelayed(this, 20_000) }   // the glide, and posts sliding with the minutes
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); post(tick) }
    override fun onDetachedFromWindow() { removeCallbacks(tick); super.onDetachedFromWindow() }

    private fun crease(w: Float, h: Float) =
        Hinge.unfolded(context) && w > h && (context as? android.app.Activity)?.isInMultiWindowMode != true

    override fun onDraw(c: Canvas) {
        val w = width.toFloat(); val whole = height.toFloat()
        if (w <= 0f || whole <= 0f) return
        val h = gather.height(whole)
        val now = System.currentTimeMillis()
        val zNow = Alarm.now()
        val folded = crease(w, whole)
        val up = gather.foldOr(whole)
        val horizon = gather.between(if (folded) whole / 2f else whole * 0.66f, up * 0.79f)
        val timeSize = gather.between(if (folded) min(w * 0.16f, whole * 0.11f) else min(w * 0.24f, whole * 0.12f), min(w * 0.16f, up * 0.23f))
        val timeY = gather.between(if (folded) whole * 0.13f else whole * 0.16f, up * 0.25f)
        val skyTop = timeY + timeSize * 0.45f
        val skyH = horizon - skyTop

        // Burn-in: the whole stand glides a few pixels over many minutes, never a step
        val m = (now - born) / 60_000f
        val dx = context.px(7) * sin(m / 11f * 2f * PI.toFloat())
        val dy = context.px(5) * sin(m / 7.3f * 2f * PI.toFloat() + 1f)

        val alt = Daylight.altitude(now)
        val light = ((alt + 6.0) / 12.0).toFloat().coerceIn(0f, 1f)   // 0 at the end of twilight, 1 from 6° up

        // The sky and the ground
        val ground = 0xFF0B0F0D.toInt()
        val top = 0xFF0E1311.toInt()
        val low = blend(top, blend(0xFF2E4A6E.toInt(), champagne, 0.35f), 0.10f + 0.22f * light * dim)
        // Opaque first: a shader is drawn at its paint's own strength, and the last word drawn left it faint
        p.color = 0xFF000000.toInt()
        fun sky(y: Float) = blend(top, low, (y / horizon).coerceIn(0f, 1f))
        p.shader = LinearGradient(0f, 0f, 0f, horizon, top, low, Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w, horizon, p)
        p.shader = null
        p.color = ground; c.drawRect(0f, horizon, w, h, p)
        if (h < whole) { p.color = 0xFF050706.toInt(); c.drawRect(0f, h, w, whole, p) }

        c.save(); c.translate(dx, dy)

        // The horizon
        p.color = withAlpha(ivory, 0.22f * dim)
        c.drawRect(0f, horizon - context.px(1) / 2f, w, horizon + context.px(1) / 2f, p)

        // The sun at its real height
        val lat = abs(Daylight.place.lat)
        val noonHigh = max(20.0, 90.0 - lat + 23.44)
        val sunX = w * 0.18f
        val rise = (alt / noonHigh).toFloat().coerceIn(-0.2f, 1f)
        val sunY = horizon - skyH * 0.92f * rise
        val r = min(w, h) * 0.032f
        if (alt > com.cerniera.kit.Sky.HORIZON) {
            p.color = 0xFF000000.toInt()
            p.shader = RadialGradient(sunX, sunY, r * 5f, withAlpha(champagne, 0.22f * dim), withAlpha(champagne, 0f), Shader.TileMode.CLAMP)
            c.drawCircle(sunX, sunY, r * 5f, p)
            p.shader = RadialGradient(sunX - r * 0.3f, sunY - r * 0.3f, r * 1.3f, 0xFFF7E6C2.toInt(), 0xFFB8995F.toInt(), Shader.TileMode.CLAMP)
            p.alpha = (255 * (0.55f + 0.45f * dim)).toInt()
            c.drawCircle(sunX, sunY, r, p)
            p.shader = null; p.alpha = 255
        } else {
            // Below the horizon: only its glow, rising from where it is, as at dawn
            val glow = Daylight.twilight(alt)
            if (glow > 0f) {
                p.color = 0xFF000000.toInt()
                c.save(); c.clipRect(-dx, -dy, w - dx, horizon)
                p.shader = RadialGradient(sunX, horizon, skyH * 0.6f, withAlpha(champagne, 0.28f * glow * dim), withAlpha(champagne, 0f), Shader.TileMode.CLAMP)
                c.drawCircle(sunX, horizon, skyH * 0.6f, p); p.shader = null
                c.restore()
            }
        }

        // The posts: three hours across the sky, rising towards the sun as they near
        val farX = w * 0.90f
        val reach = max(rise, 0.34f)   // when the sun is low or down, they rise to a third of the sky, where its glow is
        val placed = mutableListOf<RectF>()
        // Every post first, every word after, so no post is ever drawn through another's words
        val words = mutableListOf<() -> Unit>()
        val titleSize = context.px(13).toFloat() * (if (min(w, h) < context.px(420)) 0.92f else 1f)
        val subSize = titleSize * 0.82f
        for (post in scene.posts.sortedByDescending { it.at }) {
            val mins = Duration.between(zNow, post.at).toMinutes().coerceIn(0L, Diurno.WINDOW_MIN).toFloat()
            val near = 1f - mins / Diurno.WINDOW_MIN
            val x = sunX + r * 2.2f + (farX - sunX - r * 2.2f) * (1f - near)
            val topY = horizon - skyH * 0.92f * (0.14f + (reach - 0.14f) * near)
            val col = if (post.late || post.kind == Diurno.Kind.LEAVE) rosso else champagne
            p.color = withAlpha(ivory, (0.30f + 0.35f * near) * dim)
            c.drawRect(x - context.px(1) / 2f, topY, x + context.px(1) / 2f, horizon, p)
            p.color = withAlpha(col, (0.7f + 0.3f * near) * dim)
            c.drawCircle(x, topY, context.px(1) * 2.6f, p)
            p.color = withAlpha(ivory, 0.35f * dim)
            c.drawCircle(x, horizon, context.px(1) * 1.6f, p)

            // Its words, above its head; to its left if it would run off the edge, higher if they'd overlap
            p.typeface = Kit.sans(context, 500); p.textSize = titleSize
            val tw = p.measureText(post.title)
            p.typeface = Kit.sans(context, 400); p.textSize = subSize
            val sw = p.measureText(post.sub)
            val bw = max(tw, sw); val bh = titleSize + subSize + context.px(4)
            // Beside its head, moved left only as far as the edge needs, so its post stays under its words
            val left = min(x + context.px(6), w - context.px(12) - bw).coerceAtLeast(context.px(12).toFloat())
            var box = RectF(left, topY - bh - context.px(4), left + bw, topY - context.px(4))
            var guard = 0
            while (placed.any { RectF.intersects(it, box) } && guard++ < 4) box = RectF(box.left, box.top - bh - context.px(4), box.right, box.bottom - bh - context.px(4))
            if (box.top < skyTop * 0.9f) box.offsetTo(box.left, max(box.top, skyTop * 0.9f))
            placed += box
            // Pushed up to keep clear of another's words: its post carries on, faintly, up to its own
            if (box.bottom < topY - context.px(8)) {
                p.color = withAlpha(ivory, 0.16f * dim)
                c.drawRect(x - context.px(1) / 4f, box.bottom + context.px(5), x + context.px(1) / 4f, topY - context.px(4), p)
            }
            val words0 = RectF(box)
            words += {
                // A breath of clear sky behind the words, where a farther post would cross them
                p.color = withAlpha(sky(words0.centerY()), 0.9f)
                c.drawRoundRect(words0.left - context.px(3), words0.top - context.px(1), words0.right + context.px(3), words0.bottom + context.px(3), context.px(4).toFloat(), context.px(4).toFloat(), p)
                p.textAlign = Paint.Align.LEFT
                p.typeface = Kit.sans(context, 500); p.textSize = titleSize
                p.color = Legible.on(sky(words0.centerY()), ivory, (0.62f + 0.33f * near) * dim, Legible.PRINT)
                c.drawText(post.title, words0.left, words0.top + titleSize, p)
                p.typeface = Kit.sans(context, 400); p.textSize = subSize
                val urgent = post.late || post.kind == Diurno.Kind.LEAVE
                p.color = Legible.on(sky(words0.centerY()), if (urgent) blend(ivory, rosso, 0.45f) else ivory, (if (urgent) 0.9f else 0.62f) * dim, Legible.PRINT)
                c.drawText(post.sub, words0.left, words0.bottom, p)
            }
        }
        words.forEach { it() }

        // The time
        val dusk = Daylight.dusk(now)
        val ink = blend(ivory, 0xFFE3A05E.toInt(), 0.5f * dusk)
        p.color = Legible.on(sky(timeY), ink, 0.82f * dim, Legible.PRINT)
        p.typeface = Kit.display(context)
        p.textAlign = Paint.Align.CENTER
        p.textSize = timeSize
        c.drawText(LocalTime.now().format(fmt), w / 2f, timeY, p)

        // The line, under the horizon
        if (scene.line.isNotEmpty()) {
            p.typeface = Kit.sans(context, 450)
            p.letterSpacing = 0.03f
            var size = context.px(16).toFloat()
            p.textSize = size
            // A little smaller first, then in two lines, so a long one stays readable from the desk
            while (p.measureText(scene.line) > w * 0.88f && size > context.px(14)) { size -= 0.5f; p.textSize = size }
            val lines = inTwo(scene.line, p, w * 0.88f)
            while (lines.any { p.measureText(it) > w * 0.88f } && size > context.px(10)) { size -= 0.5f; p.textSize = size }
            p.color = Legible.on(ground, ivory, 0.78f * dim, Legible.PRINT)
            val ly = horizon + min((h - horizon) * 0.38f, context.px(64).toFloat()) + size * 0.35f
            lines.forEachIndexed { i, t -> c.drawText(t, w / 2f, ly + i * size * 1.4f, p) }
            p.letterSpacing = 0f
        }
        c.restore()
    }
}
