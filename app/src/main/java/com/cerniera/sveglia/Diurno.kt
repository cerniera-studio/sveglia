package com.cerniera.sveglia

import android.content.Context
import android.net.Uri
import com.cerniera.kit.Departure
import com.cerniera.kit.Partenza
import com.cerniera.kit.PartenzaRules
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import com.cerniera.kit.Sky as Heavens

/**
 * Diurno ("of the day", the counterpart of notturno), 10 Dec 2026: Sveglia's stand by day. Half-folded
 * and charging on the desk, the crease is still the horizon, the sun stands at its real height, and
 * the day's next things rise towards it as posts: the next call or meeting, the leave-by, the rain,
 * a knot coming due. Underneath, one line for now.
 *
 * Rules only, as Mattina's are: [posts] and [line] are pure, so every afternoon they describe can be
 * tested. From the basket card (29 Nov 2026): it only earns its place if the Fold charges at the desk
 * by day, so phase 1 is this, lived with for a few working days.
 */
object Diurno {

    enum class Kind { EVENT, LEAVE, RAIN, KNOT }

    /** One thing rising towards the sun. [late] draws it in rosso, at the sun. */
    data class Post(val kind: Kind, val title: String, val at: ZonedDateTime, val sub: String, val late: Boolean = false)

    /** A knot from Nodo: due at [due], or already late. */
    data class Knot(val text: String, val due: ZonedDateTime, val late: Boolean)

    /** What the stand shows: the posts, earliest first, and the line under the horizon. */
    data class Scene(val posts: List<Post>, val line: String)

    /** How far ahead posts stand: three hours, the width of the sky from the sun to the edge. */
    const val WINDOW_MIN = 180L

    /** At most this many posts, so each keeps its words. */
    const val MAX_POSTS = 4

    /** By day: from 07:00 until 22:00, when the family's winding down begins and the night takes over. */
    const val DAY_FROM = 7
    const val DAY_UNTIL = 22

    private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
    private fun short(s: String, n: Int = 24) = if (s.length <= n) s else s.take(n - 1).trimEnd() + "…"
    private fun hm(t: ZonedDateTime) = t.format(HHMM)

    fun isDay(now: ZonedDateTime) = now.hour in DAY_FROM until DAY_UNTIL

    /** "in 40 min", "now". */
    fun soon(now: ZonedDateTime, at: ZonedDateTime): String =
        if (!at.isAfter(now.plusSeconds(30))) "now" else Mattina.inWords(Duration.between(now, at))

    /**
     * The posts for [now], earliest first. Only what falls within [WINDOW_MIN]; a late knot stands at
     * the sun. The leave-by is always kept; the rest are the soonest, up to [MAX_POSTS].
     */
    fun posts(now: ZonedDateTime, events: List<Morning.Event>, leave: Departure?, rain: Mattina.Rain?, knot: Knot?): List<Post> {
        val until = now.plusMinutes(WINDOW_MIN)
        fun inWindow(t: ZonedDateTime) = !t.isBefore(now) && !t.isAfter(until)
        val all = mutableListOf<Post>()
        leave?.let { d ->
            val by = Instant.ofEpochMilli(d.leaveBy).atZone(now.zone)
            val start = Instant.ofEpochMilli(d.start).atZone(now.zone)
            if (start.isAfter(now) && !by.isAfter(until)) {
                val late = !by.isAfter(now)
                val traffic = if (d.delayMin >= 5) " · ${d.delayMin} min traffic" else ""
                all += Post(Kind.LEAVE, "Leave for ${short(d.title, 18)}", if (late) now else by,
                    "${if (late) "Now" else hm(by)} · ${d.driveMin} min drive$traffic", late)
            }
        }
        events.filter { inWindow(it.start) }.forEach { e ->
            all += Post(Kind.EVENT, short(e.title), e.start, "${hm(e.start)} · ${soon(now, e.start)}")
        }
        knot?.let { k ->
            if (k.late) all += Post(Kind.KNOT, short(k.text), now, "Late · Nodo", late = true)
            else if (inWindow(k.due)) all += Post(Kind.KNOT, short(k.text), k.due, "${hm(k.due)} · Nodo")
        }
        rain?.let { r ->
            if (r.at.isAfter(now) && inWindow(r.at))
                all += Post(Kind.RAIN, "Rain", r.at, "${hm(r.at)} · ${Math.round(r.chance * 100)}% · ${r.from}")
        }
        val kept = all.filter { it.kind == Kind.LEAVE } +
            all.filter { it.kind != Kind.LEAVE }.sortedBy { it.at }.take(MAX_POSTS - all.count { it.kind == Kind.LEAVE })
        return kept.sortedBy { it.at }
    }

    /** One sentence for now. The first rule that applies wins. */
    fun line(now: ZonedDateTime, events: List<Morning.Event>, leave: Departure?, rain: Mattina.Rain?, knot: Knot?, sunset: ZonedDateTime?): String {
        val until = now.plusMinutes(WINDOW_MIN)
        val next = events.firstOrNull { !it.start.isBefore(now) && !it.start.isAfter(until) }
        val wetBy = rain?.at?.takeIf { !it.isAfter(until) }
        val raining = wetBy != null && !wetBy.isAfter(now)
        val dep = leave?.takeIf { Instant.ofEpochMilli(it.start).isAfter(now.toInstant()) }
        val by = dep?.let { Instant.ofEpochMilli(it.leaveBy).atZone(now.zone) }?.takeIf { !it.isAfter(until) }

        // Time to go
        if (dep != null && by != null) {
            val name = short(dep.title, 22)
            if (!by.isAfter(now)) return "Leave now for $name: a ${dep.driveMin} minute drive."
            if (Duration.between(now, by).toMinutes() <= 15) return "Time to go soon: leave at ${hm(by)} for $name."
        }
        // About to start
        if (next != null && Duration.between(now, next.start).toMinutes() <= 10) {
            val m = Duration.between(now, next.start).toMinutes()
            return if (m < 1) "${short(next.title, 26)} is starting." else "${short(next.title, 26)} at ${hm(next.start)}, in $m minutes."
        }
        // Going out into the rain
        val out = dep?.let { Instant.ofEpochMilli(it.start).atZone(now.zone) to it.title }
            ?: next?.takeIf { Mattina.physical(it.where) }?.let { it.start to it.title }
        if (wetBy != null && out != null && wetBy.isBefore(out.first.plusHours(2))) {
            return if (raining) "It's raining, so take a brolly to ${short(out.second, 22)}."
            else "Rain from ${hm(wetBy)}, so take a brolly to ${short(out.second, 22)}."
        }
        if (dep != null && by != null) return "Leave at ${hm(by)} for ${short(dep.title, 22)}: a ${dep.driveMin} minute drive."
        if (next != null) return "${short(next.title, 26)} at ${hm(next.start)}: ${Mattina.spoken(Duration.between(now, next.start))} to go."
        if (knot?.late == true) return "Still waiting: ${short(knot.text, 30)}."
        if (raining) return "Raining now."
        if (wetBy != null) return "Rain from ${hm(wetBy)}."
        if (knot != null && !knot.due.isAfter(until)) return "${short(knot.text, 30)} at ${hm(knot.due)}."
        if (sunset != null && sunset.isAfter(now) && !sunset.isAfter(until)) return "Nothing until sunset at ${hm(sunset)}."
        return "Nothing for the next three hours."
    }

    fun scene(now: ZonedDateTime, events: List<Morning.Event>, leave: Departure?, rain: Mattina.Rain?, knot: Knot?, sunset: ZonedDateTime?) =
        Scene(posts(now, events, leave, rain, knot), line(now, events, leave, rain, knot, sunset))

    // ---- Settings -----------------------------------------------------------------------------

    private fun prefs(c: Context) = c.getSharedPreferences("sveglia", Context.MODE_PRIVATE)
    fun enabled(c: Context) = prefs(c).getBoolean("diurno", true)
    fun setEnabled(c: Context, on: Boolean) = prefs(c).edit().putBoolean("diurno", on).apply()

    /** Whether the stand shows Diurno now (rather than the night). */
    fun showing(c: Context, now: ZonedDateTime = Alarm.now()) = enabled(c) && isDay(now)

    // ---- Gathering, on the phone (off the main thread) ----------------------------------------

    /** Nodo's next knot: the earliest late one, else the next due within 2 h (read with Nodo's NEXT permission). */
    private val NODO: Uri get() = Uri.parse("content://com.cerniera.nodo.cues/next")

    fun nodo(c: Context, now: ZonedDateTime): Knot? = runCatching {
        c.contentResolver.query(NODO, null, null, null, null)?.use { cur ->
            if (!cur.moveToFirst()) null
            else Knot(cur.getString(cur.getColumnIndexOrThrow("text")) ?: "A knot",
                Instant.ofEpochMilli(cur.getLong(cur.getColumnIndexOrThrow("due"))).atZone(now.zone),
                cur.getInt(cur.getColumnIndexOrThrow("late")) != 0)
        }
    }.getOrNull()

    /** Partenza's leave-by, when Fold Widgets hosts it and shares it with Sveglia, and it is fresh. */
    fun leave(c: Context, now: ZonedDateTime): Departure? =
        Partenza.read(c)?.takeIf { now.toInstant().toEpochMilli() - it.checkedAt < PartenzaRules.STALE }

    /** The forecast is kept six hours; by day, fetch again once it is two hours old. */
    fun freshenWeather(c: Context) {
        val at = c.getSharedPreferences("morning", Context.MODE_PRIVATE).getLong("forecast_at", 0L)
        if (Morning.showWeather(c) && !Mattina.cieloSharing(c) && System.currentTimeMillis() - at > 2 * 3_600_000L) Morning.fetchWeather(c)
    }

    /** Everything for the stand, as the phone knows it now. Call off the main thread. */
    fun gather(c: Context, now: ZonedDateTime = Alarm.now()): Scene {
        val events = if (Morning.showEvent(c)) Morning.events(c, now.minusMinutes(1), now.plusMinutes(WINDOW_MIN), 6) else emptyList()
        val sharing = Morning.showWeather(c) && Mattina.cieloSharing(c)
        val rain = when {
            !Morning.showWeather(c) -> null
            sharing -> Mattina.cieloRain(c, now)
            else -> Morning.nextRain(c, now)?.let { Mattina.Rain(it.first, it.second / 100f, "Open-Meteo") }
        }
        val sunset = runCatching { Heavens.day(Daylight.place, now.toLocalDate(), now.zone).sunset?.atZone(now.zone) }.getOrNull()
        return scene(now, events, leave(c, now), rain, nodo(c, now), sunset)
    }

    /** For the emulator and "Try Diurno" with an empty diary: an afternoon with something in it. */
    fun demo(now: ZonedDateTime = Alarm.now()): Scene {
        val events = listOf(Morning.Event("Teams: weekly KYC review", now.plusMinutes(35), "Microsoft Teams Meeting"),
            Morning.Event("Dentist", now.plusMinutes(150), "Park Square, Leeds"))
        val leave = Departure("Dentist", now.plusMinutes(150).toInstant().toEpochMilli(), "Park Square, Leeds",
            now.plusMinutes(118).toInstant().toEpochMilli(), 22 * 60, 6 * 60, 9000, 10, now.toInstant().toEpochMilli(), "here")
        val rain = Mattina.Rain(now.plusMinutes(95), 0.7f, "Cielo")
        val knot = Knot("Post the signed contract", now.plusMinutes(70), false)
        return scene(now, events, leave, rain, knot, null)
    }
}
