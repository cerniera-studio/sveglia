package com.cerniera.sveglia

import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.TextStyle
import java.util.Locale

/**
 * Deroga (24 Dec 2026): a one-off exemption from a rule. On [date] alone the alarm rings [at] another
 * time, earlier or later, or not at all (null). The alarm's own hour and days are never touched, so
 * the ordinary time is back the day after with nothing to undo.
 *
 * Kept beside the alarm it exempts ([Alarm.deroga]) and read by [Alarm.next], so everything that asks
 * for the next ring (the system's alarm, the dawn, the bedside clock's count) follows it.
 */
data class Deroga(val date: LocalDate, val at: LocalTime?) {
    companion object {
        /** The times the drum can stop at: every five minutes of the day still to come, and the usual time itself. */
        fun stops(a: Alarm, date: LocalDate, now: ZonedDateTime): List<LocalTime> =
            ((0 until 288).map { LocalTime.of(it / 12, it % 12 * 5) } + a.time).distinct().sorted()
                .filter { ZonedDateTime.of(date, it, now.zone).isAfter(now) }

        /** "today", "tomorrow", "Monday", or "Mon 4 Jan" a week or more away. */
        fun day(date: LocalDate, today: LocalDate): String = when {
            date == today -> "today"
            date == today.plusDays(1) -> "tomorrow"
            date.isBefore(today.plusDays(7)) -> date.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.UK)
            else -> date.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.UK) + " ${date.dayOfMonth} " + date.month.getDisplayName(TextStyle.SHORT, Locale.UK)
        }

        /** The same for the middle of a sentence: "today", "tomorrow", "on Monday". */
        fun onDay(date: LocalDate, today: LocalDate) = day(date, today).let { if (it == "today" || it == "tomorrow") it else "on $it" }

        fun clock(t: LocalTime) = "%02d:%02d".format(t.hour, t.minute)

        /** "30 min later than usual", "1 h 15 min earlier than usual", "The usual time". */
        fun shift(usual: LocalTime, at: LocalTime): String {
            val m = Duration.between(usual, at).toMinutes()
            if (m == 0L) return "The usual time"
            val n = kotlin.math.abs(m); val h = n / 60; val r = n % 60
            val size = listOfNotNull(if (h > 0) "$h h" else null, if (r > 0) "$r min" else null).joinToString(" ")
            return "$size ${if (m > 0) "later" else "earlier"} than usual"
        }

        /** What happens after the day: the promise that the alarm itself hasn't changed. */
        fun after(a: Alarm, date: LocalDate, now: ZonedDateTime): String {
            val t = clock(a.time)
            if (a.days.isEmpty()) return "This once only. The alarm stays set for $t, and switches itself off after it rings."
            val back = a.copy(enabled = true, deroga = null).next(date.plusDays(1).atStartOfDay(now.zone).minusSeconds(1)) ?: return ""
            val only = day(date, now.toLocalDate()).replaceFirstChar { it.uppercase() }
            return "$only only. Your usual $t is back ${onDay(back.toLocalDate(), now.toLocalDate())} by itself."
        }
    }
}
