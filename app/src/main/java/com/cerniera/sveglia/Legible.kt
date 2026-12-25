package com.cerniera.sveglia

import android.app.Activity
import android.view.WindowInsetsController
import com.cerniera.kit.blend
import com.cerniera.kit.withAlpha
import kotlin.math.pow

/**
 * Whatever is drawn over a sky must be read over it (25 Dec 2026). The skies move from night to full
 * day, so no fixed ink or fade holds: each word is measured against what lies under it, and keeps the
 * quiet it was given only as far as it still reads. Small print is held to 4.5:1 and figures to 3:1,
 * the accessibility standard's own numbers.
 */
object Legible {
    const val PRINT = 4.5
    const val FIGURE = 3.0
    const val IVORY = 0xFFF6F1E6.toInt()
    const val IRON = 0xFF1D1B19.toInt()

    private fun light(c: Int): Double {
        fun ch(s: Int): Double { val v = ((c shr s) and 0xFF) / 255.0; return if (v <= 0.04045) v / 12.92 else ((v + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * ch(16) + 0.7152 * ch(8) + 0.0722 * ch(0)
    }

    /** WCAG contrast between two opaque colours. */
    fun contrast(a: Int, b: Int): Double { val x = light(a); val y = light(b); return (maxOf(x, y) + 0.05) / (minOf(x, y) + 0.05) }

    private fun opaque(c: Int) = c or 0xFF000000.toInt()
    /** [ink] at [alpha] as it lands on [under]. */
    fun over(ink: Int, alpha: Float, under: Int) = blend(opaque(under), opaque(ink), alpha)

    /** Ivory or iron, whichever reads better on [under]. */
    fun ink(under: Int) = if (contrast(IVORY, opaque(under)) >= contrast(IRON, opaque(under))) IVORY else IRON

    /** [ink] at [alpha] where that reads on [under]; else as much stronger as it must be, and no more. */
    fun on(under: Int, ink: Int, alpha: Float, ratio: Double): Int {
        var a = alpha.coerceIn(0f, 1f)
        while (a < 1f && contrast(over(ink, a, under), opaque(under)) < ratio) a = (a + 0.02f).coerceAtMost(1f)
        if (contrast(over(ink, a, under), opaque(under)) >= ratio) return withAlpha(ink, a)
        // Even at full strength it falls short (a middling sky): carry it on towards white or black
        val far = if (contrast(-1, opaque(under)) >= contrast(0xFF000000.toInt(), opaque(under))) -1 else 0xFF000000.toInt()
        for (i in 1..20) { val c = blend(opaque(ink), far, i / 20f); if (contrast(c, opaque(under)) >= ratio) return c }
        return far
    }

    /** The status bar's own clock and icons, dark on a light page and light on a dark one. */
    fun bars(a: Activity, darkPage: Boolean) {
        val light = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
        a.window.decorView   // makes the window's own view, without which it has no bars to speak to
        a.window.insetsController?.setSystemBarsAppearance(if (darkPage) 0 else light, light)
    }
}
