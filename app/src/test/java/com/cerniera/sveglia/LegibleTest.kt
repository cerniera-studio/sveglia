package com.cerniera.sveglia

import com.cerniera.kit.Kit
import com.cerniera.kit.blend
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LegibleTest {
    /** [c] as it lands on [under]. */
    private fun lands(c: Int, under: Int) = Legible.over(c, (c ushr 24) / 255f, under)

    @Test fun everyMomentOfTheDawnCanBeRead() {
        for (i in 0..100) for (j in 0..10) {
            val p = i / 100f
            val sky = blend(Dawn.topAt(p), Dawn.horizonAt(p), j / 10f)
            for (a in listOf(0.6f, 0.82f, 0.95f)) {
                val got = Legible.contrast(lands(Legible.on(sky, Legible.ink(sky), a, Legible.PRINT), sky), sky)
                assertTrue("dawn $p, height $j, strength $a: $got", got >= 4.4)
            }
        }
    }

    @Test fun quietPrintStaysQuietWhereItReads() {
        val dark = 0xFF0B0F0D.toInt()
        assertEquals(0.8f, (Legible.on(dark, Legible.IVORY, 0.8f, Legible.PRINT) ushr 24) / 255f, 0.01f)
        assertTrue("no stronger than it must be", (Legible.on(dark, Legible.IVORY, 0.1f, Legible.PRINT) ushr 24) / 255f < 0.6f)
    }

    @Test fun theDaysChampagneAndGreyReadAsSmallPrint() {
        val was = Kit.dark; val deep = Kit.deepDay
        try {
            Kit.deepDay = true
            for (night in listOf(true, false)) {
                Kit.dark = night
                val bench = if (night) 0xFF080B0A.toInt() else 0xFFE2DBCD.toInt()
                for (g in listOf(Kit.GROUND, Kit.SURFACE, Kit.RAISED, bench)) for (c in listOf(Kit.INK, Kit.MUTED, Kit.CHAMPAGNE, Kit.WARN))
                    assertTrue("${Integer.toHexString(c)} on ${Integer.toHexString(g)}: ${Legible.contrast(c, g)}", Legible.contrast(c, g) >= 4.5)
            }
        } finally { Kit.dark = was; Kit.deepDay = deep }
    }

    @Test fun leavingHalfFoldedIsAFold() {
        LeftHalf().apply { assertFalse(at(90f)); assertFalse(at(120f)); assertTrue("opened flat", at(170f)); assertFalse("once", at(180f)) }
        LeftHalf().apply { assertFalse(at(100f)); assertTrue("shut", at(5f)) }
        LeftHalf().apply { assertFalse("began flat: the Kit's own hinge tells it", at(180f)); assertFalse(at(90f)); assertFalse(at(180f)) }
    }
}
