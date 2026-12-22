package com.cerniera.sveglia

import android.content.Context
import java.time.DayOfWeek
import java.time.Duration
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import com.cerniera.kit.Sky as Heavens

/**
 * Mattina (Fluido, 18 Nov 2026): once the alarm is stopped, the wake screen stays a little longer
 * and puts the morning together under the time. Up to four rows (last night's sleep, the first
 * event, the sky, the light) and one line written for this morning. Sleep (3 Dec 2026) comes from
 * Samsung Health through Health Connect, see [Sleep].
 *
 * Rules only for now: [compose] is pure, so every morning it writes can be tested. The line is the
 * place a model (Gemini Nano on the phone) can take over later, with these rules as the fallback.
 * The sky comes from the very forecast the ringing line spoke from ([Accordo], 22 Dec 2026), in the
 * same words. Percentages and sources are in settings, not here.
 */
object Mattina {

    /** One row: a small label, the main words, and a quieter second line. */
    data class Row(val label: String, val main: String, val sub: String? = null)

    data class Page(val rows: List<Row>, val line: String)

    /** The first event still to come today. [where] is the place as written in the calendar. */
    data class First(val title: String, val start: ZonedDateTime, val where: String?)

    /** The day's light. */
    data class Light(val sunrise: ZonedDateTime?, val sunset: ZonedDateTime?, val golden: ZonedDateTime?)

    private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
    private val ONLINE = listOf("http", "teams", "zoom", "meet.google", "google meet", "webex", "skype", "facetime", "online", "call", "virtual")

    /** A place you would have to go to, not a link or a call (the same reading as Senso's). */
    fun physical(where: String?) = where?.trim()?.lowercase()?.let { w -> w.isNotEmpty() && ONLINE.none { it in w } } ?: false

    private fun short(s: String, n: Int = 30) = if (s.length <= n) s else s.take(n - 1).trimEnd() + "…"

    /** "in 40 min", "in 2 h", "in 2 h 15 min". */
    fun inWords(d: Duration): String {
        val m = d.toMinutes().coerceAtLeast(0)
        return when {
            m < 60 -> "in $m min"
            m % 60 == 0L -> "in ${m / 60} h"
            else -> "in ${m / 60} h ${m % 60} min"
        }
    }

    /** "an hour", "an hour and a half", "40 minutes", "three hours". For the line, in words. */
    fun spoken(d: Duration): String {
        val m = d.toMinutes().coerceAtLeast(0)
        val words = listOf("no", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine", "ten", "eleven", "twelve")
        return when {
            m < 50 -> "$m minutes"
            m < 75 -> "an hour"
            m < 105 -> "an hour and a half"
            else -> ((m + 30) / 60).toInt().let { h -> "${words.getOrElse(h) { "$h" }} hours" }
        }
    }

    /** The page for [now]. [sky] is the rest of today, or null when no forecast is fresh enough to speak. */
    fun compose(now: ZonedDateTime, first: First?, sky: Accordo.Sky?, light: Light?, sleep: Sleep.Night? = null): Page {
        val rows = mutableListOf<Row>()
        // Last night first, then the day in order
        sleep?.let { rows += Sleep.row(it) }
        first?.let { e ->
            val sub = listOfNotNull(inWords(Duration.between(now, e.start)), e.where?.trim()?.takeIf { it.isNotEmpty() }?.let { short(it, 28) })
            rows += Row("FIRST", "${short(e.title)} · ${e.start.format(HHMM)}", sub.joinToString(" · "))
        }
        sky?.let { rows += Row("SKY", it.words, it.temp?.let { t -> "$t° now" }) }
        light?.let { l ->
            val rise = l.sunrise; val set = l.sunset
            when {
                rise != null && rise.isAfter(now) && set != null -> rows += Row("LIGHT", "Sunrise ${rise.format(HHMM)}", "Light until ${set.format(HHMM)}")
                set != null && set.isAfter(now) -> rows += Row("LIGHT", "Light until ${set.format(HHMM)}", l.golden?.let { "Golden hour from ${it.format(HHMM)}" })
                else -> {}
            }
        }
        return Page(rows, line(now, first, sky, light))
    }

    /** One sentence for this morning, from the rules. The first that applies wins. */
    fun line(now: ZonedDateTime, first: First?, sky: Accordo.Sky?, light: Light?): String {
        val day = now.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)
        val weekend = now.dayOfWeek == DayOfWeek.SATURDAY || now.dayOfWeek == DayOfWeek.SUNDAY
        val wet = sky?.wet
        // No forecast is not a dry one: only say dry when the sky has been read
        val dry = sky != null && wet == null
        if (first != null) {
            val until = Duration.between(now, first.start)
            val name = short(first.title, 26)
            // Going out into the rain
            if (wet != null && physical(first.where) && wet.at.isBefore(first.start.plusHours(2))) return wet.goingOut(name)
            // Soon: how long to get ready
            if (until.toMinutes() <= 105) return "$name at ${first.start.format(HHMM)}: ${spoken(until)} to get ready."
            if (dry) return "A dry $day, and nothing until $name at ${first.start.format(HHMM)}."
            return "${spoken(until).replaceFirstChar { it.uppercase() }} before $name."
        }
        if (wet != null) return when {
            wet.sure == Accordo.Sure.NOW -> if (wet.snow) "A snowy start, and a clear diary." else "A wet start, and a clear diary."
            wet.sure != Accordo.Sure.CHANCE && wet.clearBefore && now.hour < 12 && wet.at.hour >= 12 ->
                "Dry this morning, with ${wet.words.replaceFirstChar { it.lowercase() }}."
            else -> "${wet.words}, and a clear diary."
        }
        val rise = light?.sunrise
        if (rise != null && rise.isAfter(now)) return "Up before the sun: it rises at ${rise.format(HHMM)}."
        return if (weekend) "$day, and nothing in the diary." else "A clear diary for $day."
    }

    // ---- Gathering, on the phone (off the main thread) ------------------------------------

    fun light(now: ZonedDateTime): Light? = runCatching {
        val d = Heavens.day(Daylight.place, now.toLocalDate(), now.zone)
        Light(d.sunrise?.atZone(now.zone), d.sunset?.atZone(now.zone), d.goldenEveningStart?.atZone(now.zone))
    }.getOrNull()

    private fun prefs(c: Context) = c.getSharedPreferences("morning", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("mattina", true)
    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("mattina", on).apply()

    /**
     * Everything for the page, as the phone knows it now, with the sky from [forecast]: the one the
     * ringing line spoke from. Call off the main thread.
     */
    fun gather(c: Context, forecast: Accordo.Forecast?, now: ZonedDateTime = Alarm.now()): Page {
        val first = if (Morning.showEvent(c)) Morning.todayFirst(c, now)?.let { First(it.title, it.start, it.where) } else null
        return compose(now, first, if (Morning.showWeather(c)) forecast?.sky(now) else null, light(now), sleep(c, now))
    }

    /** Last night's sleep when it is wanted and allowed; null until Health Connect has it. Off the main thread. */
    fun sleep(c: Context, now: ZonedDateTime = Alarm.now()) = if (Sleep.wanted(c)) Sleep.lastNight(c, now) else null
}
