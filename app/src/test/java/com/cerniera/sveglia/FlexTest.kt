package com.cerniera.sveglia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FlexTest {
    @Test fun onlyAPhoneHeldHalfOpenWaits() {
        assertTrue(Flex.waits(was = false, now = true, first = false))
        assertFalse("opened already half-folded", Flex.waits(was = false, now = true, first = true))
        assertFalse("leaving is at once", Flex.waits(was = true, now = false, first = false))
        assertFalse("the crease moved", Flex.waits(was = true, now = true, first = false))
    }

    @Test fun eachHalfNeedsRoom() {
        assertTrue("the Fold's main screen, turned", Flex.fits(896f, 429f, 429f))
        assertFalse("the cover, turned", Flex.fits(960f, 205f, 205f))
        assertFalse("a narrow window", Flex.fits(430f, 429f, 429f))
        assertFalse("a split window", Flex.fits(896f, 429f, 0f))
    }

    @Test fun aHoldOutlastsATap() = assertTrue(Slab.HOLD >= 800L)

    @Test fun gatheringStartsWhereThePageWas() {
        assertEquals(10f, Flex.between(10f, 30f, 0f), 0f)
        assertEquals(30f, Flex.between(10f, 30f, 1f), 0f)
    }
}
