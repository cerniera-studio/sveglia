package com.cerniera.sveglia

import androidx.health.connect.client.records.SleepSessionRecord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Duration
import java.time.ZoneId
import java.time.ZonedDateTime

class SleepTest {
    private val z = ZoneId.of("Europe/London")
    private fun at(d: Int, h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, d, h, m, 0, 0, z)
    private fun i(d: Int, h: Int, m: Int = 0) = at(d, h, m).toInstant()

    /** Shaped on the night of 2 to 3 Dec: 23:45 to 05:52, 5 h 20 min asleep, 1 h 7 min deep, 1 h 18 min REM. */
    private val night = Sleep.Session(i(2, 23, 45), i(3, 5, 52), listOf(
        Triple(i(2, 23, 45), i(3, 0, 50), SleepSessionRecord.STAGE_TYPE_LIGHT),
        Triple(i(3, 0, 50), i(3, 1, 57), SleepSessionRecord.STAGE_TYPE_DEEP),
        Triple(i(3, 1, 57), i(3, 2, 15), SleepSessionRecord.STAGE_TYPE_AWAKE),
        Triple(i(3, 2, 15), i(3, 3, 33), SleepSessionRecord.STAGE_TYPE_REM),
        Triple(i(3, 3, 33), i(3, 5, 23), SleepSessionRecord.STAGE_TYPE_LIGHT),
        Triple(i(3, 5, 23), i(3, 5, 52), SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED),
    ))

    @Test fun lastNightAsSamsungTellsIt() {
        val now = at(3, 6, 0)
        val n = Sleep.summarise(Sleep.pick(listOf(night), now), now)!!
        assertEquals(Duration.ofMinutes(5 * 60 + 20), n.asleep)
        assertEquals(Duration.ofMinutes(67), n.deep)
        val row = Sleep.row(n)
        assertEquals("SLEEP", row.label)
        assertEquals("5 h 20 min asleep", row.main)
        assertEquals("23:45 to 05:52 · 1 h 7 min deep", row.sub)
    }

    @Test fun yesterdaysNightIsNotToday() {
        // At 14:00 the night that ended at 05:52 is more than six hours old
        assertTrue(Sleep.pick(listOf(night), at(3, 14)).isEmpty())
    }

    @Test fun aNapIsNotTheNight() {
        val nap = Sleep.Session(i(3, 13), i(3, 13, 40), emptyList())
        val picked = Sleep.pick(listOf(night, nap), at(3, 6, 30))
        assertEquals(listOf(night), picked)
    }

    @Test fun aBrokenNightIsOneNight() {
        val first = Sleep.Session(i(2, 23), i(3, 2), emptyList())
        val second = Sleep.Session(i(3, 2, 30), i(3, 6, 30), emptyList())
        val n = Sleep.summarise(Sleep.pick(listOf(first, second), at(3, 7)), at(3, 7))!!
        assertEquals(at(2, 23), n.start)
        assertEquals(Duration.ofHours(7), n.asleep)
        assertNull(n.deep)
        assertEquals("23:00 to 06:30", Sleep.row(n).sub)
    }

    @Test fun mattinaPutsLastNightFirst() {
        val now = at(3, 6)
        val n = Sleep.summarise(Sleep.pick(listOf(night), now), now)
        val p = Mattina.compose(now, null, null, "Dry today, 4°", null, n)
        assertEquals(listOf("SLEEP", "SKY"), p.rows.map { it.label })
    }
}
