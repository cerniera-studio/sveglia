package com.cerniera.sveglia

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Deroga: one day's exemption, and the ordinary time back by itself. */
class DerogaTest {
    private val z = ZoneId.of("Europe/London")
    private val thu = LocalDate.of(2027, 1, 7)
    private val fri = thu.plusDays(1)
    private val mon = thu.plusDays(4)
    private fun on(d: LocalDate, h: Int, m: Int = 0) = ZonedDateTime.of(d, LocalTime.of(h, m), z)
    private val weekdays = Alarm(1, 7, 0, setOf(1, 2, 3, 4, 5))
    private fun rolled(h: Int, m: Int = 0, a: Alarm = weekdays) = a.copy(deroga = Deroga(fri, LocalTime.of(h, m)))
    private val off = weekdays.copy(deroga = Deroga(fri, null))

    @Test fun laterForThatDayAlone() {
        val a = rolled(8, 30)
        assertEquals(on(fri, 8, 30), a.next(on(thu, 21)))
        // The usual time passes in silence on the day itself
        assertEquals(on(fri, 8, 30), a.next(on(fri, 6, 59)))
        assertEquals(on(fri, 8, 30), a.next(on(fri, 7, 30)))
        // And the ordinary time is back by itself
        assertEquals(on(mon, 7), a.next(on(fri, 8, 30)))
        assertEquals(LocalTime.of(7, 0), a.time)
    }

    @Test fun earlierDoesNotRingAgainAtTheUsualTime() {
        val a = rolled(5, 45)
        assertEquals(on(fri, 5, 45), a.next(on(thu, 21)))
        assertEquals(on(mon, 7), a.next(on(fri, 5, 45)))
        assertEquals(on(mon, 7), a.next(on(fri, 6, 30)))
    }

    @Test fun notAtAll() {
        assertEquals(on(mon, 7), off.next(on(thu, 21)))
        assertEquals(on(mon, 7), off.next(on(fri, 6)))
    }

    @Test fun onceAWeekLetOffComesBackTheWeekAfter() {
        val a = Alarm(2, 7, 0, setOf(5), deroga = Deroga(fri, null))
        assertEquals(on(fri.plusDays(7), 7), a.next(on(thu, 21)))
    }

    @Test fun aSpentExemptionChangesNothing() {
        val a = weekdays.copy(deroga = Deroga(thu.minusDays(1), null))
        assertEquals(on(fri, 7), a.next(on(thu, 21)))
        assertNull(a.standing(on(thu, 21)))
    }

    @Test fun theDawnMovesWithIt() = assertEquals(on(fri, 8, 10), rolled(8, 30).nextDawn(on(thu, 21)))

    @Test fun standsUntilItHasGoneBy() {
        assertNotNull(rolled(8, 30).standing(on(fri, 8, 29)))
        assertNull(rolled(8, 30).standing(on(fri, 8, 30)))
        assertNotNull(off.standing(on(fri, 6, 59)))
        assertNull(off.standing(on(fri, 7)))
        assertNull(off.copy(enabled = false).standing(on(thu, 21)))
    }

    @Test fun aOneOffRollsToo() {
        val a = rolled(6, 15, Alarm(3, 7, 0))
        assertEquals(on(fri, 6, 15), a.next(on(thu, 21)))
        assertEquals("This once only. The alarm stays set for 07:00, and switches itself off after it rings.", Deroga.after(a, fri, on(thu, 21)))
    }

    @Test fun acrossTheClockChange() {
        // 28 March 2027: 01:30 doesn't exist, and rings at 02:30 as an ordinary alarm would
        val sun = LocalDate.of(2027, 3, 28)
        val a = Alarm(4, 7, 0, setOf(7), deroga = Deroga(sun, LocalTime.of(1, 30)))
        assertEquals(on(sun, 2, 30), a.next(on(sun.minusDays(1), 21)))
    }

    @Test fun theDrumStopsEveryFiveMinutesAndAtTheUsualTime() {
        val a = Alarm(5, 6, 52, setOf(5))
        val s = Deroga.stops(a, fri, on(thu, 21))
        assertEquals(289, s.size)
        assertTrue(LocalTime.of(6, 52) in s && LocalTime.of(6, 50) in s && LocalTime.of(6, 55) in s)
        // On the day itself, only what is still to come
        val now = Deroga.stops(a, fri, on(fri, 6, 51))
        assertEquals(LocalTime.of(6, 52), now.first())
        assertFalse(LocalTime.of(6, 50) in now)
    }

    @Test fun theWords() {
        assertEquals("30 min later than usual", Deroga.shift(LocalTime.of(7, 0), LocalTime.of(7, 30)))
        assertEquals("1 h 15 min earlier than usual", Deroga.shift(LocalTime.of(7, 0), LocalTime.of(5, 45)))
        assertEquals("The usual time", Deroga.shift(LocalTime.of(7, 0), LocalTime.of(7, 0)))
        assertEquals("Tomorrow only. Your usual 07:00 is back on Monday by itself.", Deroga.after(weekdays, fri, on(thu, 21)))
        assertEquals("Today only. Your usual 07:00 is back tomorrow by itself.", Deroga.after(weekdays, thu, on(thu, 5)))
        assertEquals("Monday", Deroga.day(mon, thu))
        assertEquals("Thu 14 Jan", Deroga.day(thu.plusDays(7), thu))
    }
}
