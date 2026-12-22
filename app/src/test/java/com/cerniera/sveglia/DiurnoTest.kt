package com.cerniera.sveglia

import com.cerniera.kit.Departure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class DiurnoTest {
    private val z = ZoneId.of("Europe/London")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 10, h, m, 0, 0, z)  // a Thursday
    private fun ms(t: ZonedDateTime) = t.toInstant().toEpochMilli()
    private val sunset = at(15, 52)

    private fun drive(title: String, start: ZonedDateTime, leaveBy: ZonedDateTime, driveMin: Int = 22, delayMin: Int = 0) =
        Departure(title, ms(start), "Park Square, Leeds", ms(leaveBy), driveMin * 60, delayMin * 60, 9000, 10, ms(leaveBy.minusMinutes(30)), "here")

    @Test fun dayIsSevenUntilTen() {
        assertFalse(Diurno.isDay(at(6, 59)))
        assertTrue(Diurno.isDay(at(7)))
        assertTrue(Diurno.isDay(at(21, 59)))
        assertFalse(Diurno.isDay(at(22)))
    }

    @Test fun nextCallCountsDown() {
        val e = listOf(Morning.Event("Weekly KYC review", at(14), "Microsoft Teams Meeting"))
        val s = Diurno.scene(at(13, 20), e, null, null, null, sunset)
        assertEquals("Weekly KYC review at 14:00: 40 minutes to go.", s.line)
        assertEquals(1, s.posts.size)
        assertEquals("14:00 · in 40 min", s.posts[0].sub)
    }

    @Test fun aboutToStart() {
        val e = listOf(Morning.Event("Stand-up", at(14), "Teams"))
        assertEquals("Stand-up at 14:00, in 6 minutes.", Diurno.line(at(13, 54), e, null, null, null, sunset))
    }

    @Test fun onlyTheNextThreeHoursStand() {
        val e = listOf(Morning.Event("Soon", at(13)), Morning.Event("Later", at(16, 30)))
        val posts = Diurno.posts(at(12), e, null, null, null)
        assertEquals(listOf("Soon"), posts.map { it.title })
    }

    @Test fun leaveByIsRossoAndWins() {
        val start = at(15); val by = at(14, 28)
        val e = listOf(Morning.Event("Dentist", start, "Park Square, Leeds"))
        val s = Diurno.scene(at(13, 30), e, drive("Dentist", start, by, delayMin = 6), null, null, sunset)
        assertEquals("Leave at 14:28 for Dentist: a 22 minute drive.", s.line)
        val leave = s.posts.first { it.kind == Diurno.Kind.LEAVE }
        assertEquals("Leave for Dentist", leave.title)
        assertEquals("14:28 · 22 min drive · 6 min traffic", leave.sub)
        assertEquals(listOf(Diurno.Kind.LEAVE, Diurno.Kind.EVENT), s.posts.map { it.kind })
    }

    @Test fun leaveNow() {
        val start = at(15); val by = at(14, 28)
        assertEquals("Leave now for Dentist: a 22 minute drive.", Diurno.line(at(14, 30), emptyList(), drive("Dentist", start, by), null, null, sunset))
        assertEquals("Time to go soon: leave at 14:28 for Dentist.", Diurno.line(at(14, 18), emptyList(), drive("Dentist", start, by), null, null, sunset))
    }

    @Test fun rainBeforeGoingOut() {
        val e = listOf(Morning.Event("Arsenal Women", at(16, 30), "Emirates Stadium"))
        val rain = Accordo.Wet(at(15), Accordo.Sure.FROM)
        assertEquals("Rain from 15:00, so take a brolly to Arsenal Women.", Diurno.line(at(14), e, null, rain, null, sunset))
    }

    @Test fun aCallInTheRainNeedsNoBrolly() {
        val e = listOf(Morning.Event("Client call", at(15, 30), "Teams"))
        val rain = Accordo.Wet(at(15), Accordo.Sure.FROM)
        assertEquals("Client call at 15:30: an hour and a half to go.", Diurno.line(at(14), e, null, rain, null, sunset))
    }

    @Test fun lateKnotStandsAtTheSun() {
        val k = Diurno.Knot("Post the contract", at(11), late = true)
        val s = Diurno.scene(at(14), emptyList(), null, null, k, sunset)
        assertEquals("Still waiting: Post the contract.", s.line)
        assertTrue(s.posts.single().late)
        assertEquals(at(14), s.posts.single().at)
    }

    @Test fun quietAfternoon() {
        assertEquals("Nothing until sunset at 15:52.", Diurno.line(at(13), emptyList(), null, null, null, sunset))
        assertEquals("Nothing for the next three hours.", Diurno.line(at(17), emptyList(), null, null, null, sunset))
        assertEquals("Raining now.", Diurno.line(at(17), emptyList(), null, Accordo.Wet(at(16), Accordo.Sure.NOW), null, sunset))
    }

    @Test fun atMostFourPostsKeepingTheLeaveBy() {
        val e = (1..6).map { Morning.Event("E$it", at(12).plusMinutes(it * 10L)) }
        val start = at(14, 30)
        val posts = Diurno.posts(at(12), e, drive("Far", start, at(14)), null, null)
        assertEquals(4, posts.size)
        assertTrue(posts.any { it.kind == Diurno.Kind.LEAVE })
        assertEquals(listOf("E1", "E2", "E3", "Leave for Far"), posts.map { it.title })
    }

    @Test fun demoHasSomethingInIt() {
        val s = Diurno.demo(at(13))
        assertEquals(4, s.posts.size)
        assertEquals("Rain from 14:35, so take a brolly to Dentist.", s.line)
        assertTrue(s.line.isNotEmpty())
    }

    /** Accordo: the post says how sure and how soon in words; the percentage and Cielo's name are in settings. */
    @Test fun theRainPostHasNoPercentageOrSource() {
        val post = Diurno.posts(at(14), emptyList(), null, Accordo.Wet(at(15), Accordo.Sure.LIKELY), null).single()
        assertEquals("Rain likely", post.title)
        assertEquals("15:00 · in 1 h", post.sub)
    }
}
