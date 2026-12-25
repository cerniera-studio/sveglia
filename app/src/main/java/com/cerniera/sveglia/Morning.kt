package com.cerniera.sveglia

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.provider.CalendarContract
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * The morning line (14 Nov 2026): at the ring, one line under the time with the day's first thing,
 * "Arsenal Women at 16:30 · Rain from 10:00, 9°". The first event comes from the phone's calendar
 * (only with permission); the rain and temperature from the one forecast Mattina also reads, Cielo's
 * for Cielo's place ([Accordo], 22 Dec 2026). Each half can be switched off, and the line is simply left out when
 * there is nothing to say or no network.
 *
 * And the evening before: if tomorrow starts early and no alarm covers it, the app suggests one.
 */
object Morning {
    class Event(val title: String, val start: ZonedDateTime, val where: String? = null)

    private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
    private fun prefs(c: Context) = Kept.sealed(c, "morning")

    fun calendarAllowed(c: Context) = c.checkSelfPermission(Manifest.permission.READ_CALENDAR) == PackageManager.PERMISSION_GRANTED
    fun showEvent(c: Context) = prefs(c).getBoolean("event", true)
    /** Not before the first unlock: neither the choice nor the place can be read then, and a guess would be wrong. */
    fun showWeather(c: Context) = Kept.unlocked(c) && prefs(c).getBoolean("weather", true)
    fun setEvent(c: Context, on: Boolean) = prefs(c).edit().putBoolean("event", on).apply()
    fun setWeather(c: Context, on: Boolean) = prefs(c).edit().putBoolean("weather", on).apply()

    /** The first timed event starting in [from, until), from visible calendars, not cancelled or declined. */
    fun firstEvent(c: Context, from: ZonedDateTime, until: ZonedDateTime): Event? = events(c, from, until, 1).firstOrNull()

    /** Up to [max] timed events starting in [from, until), earliest first (Diurno takes several). */
    fun events(c: Context, from: ZonedDateTime, until: ZonedDateTime, max: Int): List<Event> {
        if (!calendarAllowed(c)) return emptyList()
        val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also {
            ContentUris.appendId(it, from.toInstant().toEpochMilli()); ContentUris.appendId(it, until.toInstant().toEpochMilli())
        }.build()
        val cols = arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN, CalendarContract.Instances.ALL_DAY,
            CalendarContract.Instances.STATUS, CalendarContract.Instances.SELF_ATTENDEE_STATUS, CalendarContract.Instances.VISIBLE,
            CalendarContract.Instances.EVENT_LOCATION)
        return runCatching {
            val out = mutableListOf<Event>()
            c.contentResolver.query(uri, cols, null, null, "${CalendarContract.Instances.BEGIN} ASC")?.use { cur ->
                while (cur.moveToNext() && out.size < max) {
                    val begin = cur.getLong(1)
                    if (cur.getInt(2) == 1) continue
                    if (cur.getInt(3) == CalendarContract.Instances.STATUS_CANCELED) continue
                    if (cur.getInt(4) == CalendarContract.Attendees.ATTENDEE_STATUS_DECLINED) continue
                    if (cur.getInt(5) == 0) continue
                    if (begin < from.toInstant().toEpochMilli()) continue
                    val title = cur.getString(0)?.trim().takeUnless { it.isNullOrEmpty() } ?: "An event"
                    out += Event(title, Instant.ofEpochMilli(begin).atZone(from.zone), cur.getString(6)?.trim()?.ifEmpty { null })
                }
            }
            out
        }.getOrDefault(emptyList())
    }

    /** Today's first event still to come, for the ring. */
    fun todayFirst(c: Context, now: ZonedDateTime = Alarm.now()) =
        firstEvent(c, now, now.toLocalDate().plusDays(1).atStartOfDay(now.zone))

    // ---- Weather -----------------------------------------------------------------------------

    /** Fetches Sveglia's own forecast for the sky's place, when there is no Cielo ([Accordo]). On the calling (background) thread. */
    fun fetchWeather(c: Context) {
        val p = Daylight.place
        val url = "https://api.open-meteo.com/v1/forecast?latitude=%.3f&longitude=%.3f".format(java.util.Locale.ROOT, p.lat, p.lon) +
            "&hourly=temperature_2m,precipitation_probability,precipitation,weather_code&forecast_days=2&timezone=auto"
        val body = runCatching {
            (URL(url).openConnection() as HttpURLConnection).run {
                connectTimeout = 6000; readTimeout = 6000
                try { inputStream.bufferedReader().readText() } finally { disconnect() }
            }
        }.getOrNull() ?: return
        prefs(c).edit().putString("forecast", body).putLong("forecast_at", System.currentTimeMillis())
            .putString("forecast_place", p.name).apply()
    }

    /** Sveglia's own forecast as last fetched, or null: only read when Cielo has none to share. */
    fun own(c: Context): Accordo.Forecast? = runCatching {
        val p = prefs(c)
        Accordo.parse(p.getString("forecast", null)!!, p.getString("forecast_place", null) ?: Daylight.place.name, false, p.getLong("forecast_at", 0L))
    }.getOrNull()

    /** The whole line for the ring, or "" when there is nothing to say. Call off the main thread. */
    fun line(c: Context, forecast: Accordo.Forecast?, now: ZonedDateTime = Alarm.now()): String {
        val event = if (showEvent(c)) todayFirst(c, now)?.let { "${shorten(it.title)} at ${it.start.format(HHMM)}" } else null
        return listOfNotNull(event, forecast?.sky(now)?.short).joinToString(" · ")
    }

    private fun shorten(s: String) = if (s.length <= 28) s else s.take(27).trimEnd() + "…"

    // ---- The evening before ------------------------------------------------------------------

    class Suggestion(val event: Event, val wake: LocalTime)

    /**
     * If tomorrow's first event starts before noon and no alarm will ring tomorrow at least half an
     * hour before it, a one-off alarm an hour and a half before it, rounded down to five minutes.
     */
    fun suggestion(c: Context, now: ZonedDateTime = Alarm.now()): Suggestion? {
        if (!showEvent(c) || !calendarAllowed(c)) return null
        val tomorrow: LocalDate = now.toLocalDate().plusDays(1)
        val dayStart = tomorrow.atTime(4, 0).atZone(now.zone)
        val e = firstEvent(c, dayStart, tomorrow.atTime(12, 0).atZone(now.zone)) ?: return null
        val wakeAt = e.start.minusMinutes(90).let { it.withMinute(it.minute - it.minute % 5).withSecond(0).withNano(0) }
        if (wakeAt.isBefore(dayStart) || !wakeAt.isAfter(now)) return null
        // Set before that hour today, a one-off would ring today and not tomorrow: wait until it has gone by
        if (!now.toLocalTime().isAfter(wakeAt.toLocalTime())) return null
        // Tomorrow's alarm was let off on purpose (Deroga): don't offer another
        if (Alarms.all(c).any { it.enabled && it.deroga?.date == tomorrow && it.deroga.at == null }) return null
        val covered = Alarms.all(c).any { a ->
            val r = a.next(tomorrow.atStartOfDay(now.zone).minusSeconds(1))
            r != null && r.toLocalDate() == tomorrow && !r.isAfter(e.start.minusMinutes(30))
        }
        return if (covered) null else Suggestion(e, wakeAt.toLocalTime())
    }
}
