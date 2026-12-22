package com.cerniera.sveglia

import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

/** Accordo: the ringing line and Mattina speak from one forecast, in the same words. */
class AccordoTest {
    private val z = ZoneId.of("Europe/London")
    private fun at(h: Int, m: Int = 0) = ZonedDateTime.of(2026, 12, 22, h, m, 0, 0, z)
    private val taken = at(6, 40).toInstant().toEpochMilli()

    /** Cielo's JSON: yesterday first, then today and tomorrow, 5% and overcast but for [wet] (today's hour to its chance). */
    private fun json(wet: Map<Int, Int> = emptyMap(), code: Int = 61, zone: String = "Europe/London", now: Int = 3): String {
        val hours = listOf("2026-12-21", "2026-12-22", "2026-12-23").flatMap { d -> (0 until 24).map { "%sT%02d:00".format(d, it) } }
        fun <T> each(f: (Int) -> T) = JSONArray(hours.indices.map { f(it - 24) })
        return JSONObject().put("timezone", zone)
            .put("current", JSONObject().put("time", "2026-12-22T06:30").put("weather_code", now))
            .put("hourly", JSONObject().put("time", JSONArray(hours))
                .put("precipitation_probability", each { wet[it] ?: 5 }).put("precipitation", each { if (it in wet) 0.4 else 0.0 })
                .put("temperature_2m", each { 9.2 }).put("weather_code", each { if (it in wet) code else 3 }))
            .toString()
    }
    private fun f(wet: Map<Int, Int> = emptyMap(), code: Int = 61, now: Int = 3) = Accordo.parse(json(wet, code, now = now), "Leeds", true, taken)

    @Test fun theLineAndThePageSayTheSame() {
        // 45% was the disagreement: dry to the old line, rain to the old Mattina
        for (wet in listOf(emptyMap(), mapOf(10 to 45), mapOf(10 to 55), mapOf(10 to 80), mapOf(7 to 90), mapOf(20 to 60))) {
            val sky = f(wet).sky(at(7))!!
            val row = Mattina.compose(at(7), null, sky, null).rows.single()
            assertEquals("${row.main}, 9°", sky.short)
            assertEquals("9° now", row.sub)
            assertFalse("%" in sky.short + row.main + row.sub || "Cielo" in sky.short + row.main + row.sub)
        }
    }

    @Test fun theWordsCarryHowSureItIs() {
        assertEquals("Dry today", f().sky(at(7))!!.words)
        assertEquals("Dry today", f(mapOf(10 to 29)).sky(at(7))!!.words)
        assertEquals("A chance of showers around 10:00", f(mapOf(10 to 30)).sky(at(7))!!.words)
        assertEquals("Rain likely from 10:00", f(mapOf(10 to 50)).sky(at(7))!!.words)
        assertEquals("Rain from 10:00", f(mapOf(10 to 70)).sky(at(7))!!.words)
        assertEquals("Snow from 10:00", f(mapOf(10 to 70), code = 73).sky(at(7))!!.words)
    }

    @Test fun surerRainSpeaksBeforeAnEarlierChance() {
        val wet = f(mapOf(9 to 35, 14 to 80)).sky(at(7))!!.wet!!
        assertEquals("Rain from 14:00", wet.words)
        assertFalse(wet.clearBefore)
        // ... so the page doesn't promise a dry morning
        assertEquals("Rain from 14:00, and a clear diary.", Mattina.line(at(7), null, Accordo.Sky(wet, 9), null))
    }

    @Test fun aShortenedNameEndsTheSentenceItself() {
        val wet = Accordo.Wet(at(10), Accordo.Sure.FROM)
        assertEquals("Rain from 10:00, so take a brolly to Dentist.", wet.goingOut("Dentist"))
        assertEquals("Rain from 10:00, so take a brolly to Arsenal Women v…", wet.goingOut("Arsenal Women v…"))
    }

    @Test fun rainFallingNow() {
        assertEquals("Raining now", f(mapOf(7 to 80)).sky(at(7, 20))!!.words)
        // The sky as observed wins in its own hour: forecast wet, seen dry
        assertEquals("Dry today", f(mapOf(6 to 80)).sky(at(6, 50))!!.words)
        assertEquals("Raining now", f(mapOf(6 to 80), now = 61).sky(at(6, 50))!!.words)
    }

    @Test fun tomorrowsRainIsNotTodays() = assertEquals("Dry today", f(mapOf(26 to 90)).sky(at(7))!!.words)

    @Test fun anOldForecastSaysNothing() {
        assertNull(f().sky(at(13)))
        assertTrue(f().sky(at(12, 30)) != null)
    }

    @Test fun anotherZonesHoursReadInTheAlarmsTime() {
        // Cielo's place in Paris: its 11:00 is the alarm's 10:00
        val paris = Accordo.parse(json(mapOf(11 to 80), zone = "Europe/Paris"), "Paris", true, taken)
        assertEquals("Rain from 10:00", paris.sky(at(7))!!.words)
    }

    @Test fun settingsHoldThePercentagesAndTheSource() {
        assertEquals("Leeds, from Cielo at 06:40", Accordo.source(f(), z))
        assertEquals("10:00 · 70% · 0.4 mm", Accordo.chances(f(mapOf(10 to 70)), at(7)))
        assertEquals("No hour reaches 30% today. The highest is 20%, at 10:00.", Accordo.chances(f(mapOf(10 to 20)), at(7)))
    }
}
