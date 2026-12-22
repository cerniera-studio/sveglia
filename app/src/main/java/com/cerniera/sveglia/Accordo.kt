package com.cerniera.sveglia

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.time.Duration
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import kotlin.math.roundToInt

/**
 * Accordo ("agreement; a chord"), 22 Dec 2026. Mechack: "The line under the ringing time and the
 * Mattina page after it come from one forecast, Cielo's, for Cielo's place, so the morning says one
 * thing about the rain. Percentages and sources move into settings."
 *
 * Until now the ringing line read Sveglia's own forecast, for the sky's place, counting rain from a
 * 50% chance, while Mattina read Cielo's shared rain, for Cielo's place, from 40%. The two could
 * contradict each other a tap apart. Now there is one [Forecast]: the very one Cielo keeps for its
 * home place (`content://com.cerniera.cielo.sky/home`, as Fold Widgets reads it since Unisono). It is
 * taken for the ring and held ([Live.forecast]) so Mattina speaks from the same copy, even if Cielo
 * fetches a newer one in between. Diurno reads it too.
 *
 * One reading as well as one forecast: [Forecast.sky] follows the rules of Cielo's own glance (a
 * chance of showers from 30%, likely from 50%, plain "Rain from" at 70%), so opening Cielo doesn't
 * tell a different story either. The words carry how sure it is; the percentages are in settings.
 *
 * Without Cielo (or with one too old to share) Sveglia fetches for the sky's own place, as before,
 * and both surfaces read that instead: still one forecast.
 */
object Accordo {

    /** How sure the rain is, in Cielo's own steps. */
    enum class Sure { NOW, FROM, LIKELY, CHANCE }

    /**
     * The rain worth naming: when it starts and how sure it is. [snow] when it falls as snow;
     * [clearBefore] when every hour before it is dry, so "Dry this morning" can be said.
     */
    data class Wet(val at: ZonedDateTime, val sure: Sure, val snow: Boolean = false, val clearBefore: Boolean = true) {
        private val word get() = if (snow) "Snow" else "Rain"

        /** "Rain from 10:00", the same words on every surface. */
        val words get() = when (sure) {
            Sure.NOW -> if (snow) "Snowing now" else "Raining now"
            Sure.FROM -> "$word from ${at.format(HHMM)}"
            Sure.LIKELY -> "$word likely from ${at.format(HHMM)}"
            Sure.CHANCE -> "A chance of showers around ${at.format(HHMM)}"
        }

        /** The short name for Diurno's post, whose time stands beneath it. */
        val name get() = when (sure) {
            Sure.NOW, Sure.FROM -> word
            Sure.LIKELY -> "$word likely"
            Sure.CHANCE -> "Showers possible"
        }

        /** Going out into it: "Rain from 10:00, so take a brolly to Arsenal Women." */
        fun goingOut(to: String) = when {
            sure == Sure.CHANCE -> "$words: pack a brolly for $to"
            snow -> (if (sure == Sure.NOW) "It's snowing" else words) + ", so wrap up for $to"
            else -> (if (sure == Sure.NOW) "It's raining" else words) + ", so take a brolly to $to"
        } + if (to.endsWith("…")) "" else "."
    }

    /** What the sky does until an hour asked for: the rain, or null for dry, and the temperature now. */
    data class Sky(val wet: Wet?, val temp: Int?) {
        val words get() = wet?.words ?: "Dry today"
        /** For the ringing line: "Rain from 10:00, 9°". */
        val short get() = listOfNotNull(words, temp?.let { "$it°" }).joinToString(", ")
    }

    /** One hour as forecast. */
    data class Hour(val at: ZonedDateTime, val chance: Int, val mm: Double, val temp: Double, val code: Int)

    /** A forecast for one place, and where it came from. [current] is the sky as observed in the hour [currentAt]. */
    class Forecast(val place: String, val fromCielo: Boolean, val fetched: Long, val hours: List<Hour>,
                   private val current: Int? = null, private val currentAt: ZonedDateTime? = null) {

        /** The hour holding [now], or -1 when the forecast doesn't reach it. */
        fun hourAt(now: ZonedDateTime): Int {
            val i = hours.indexOfLast { !it.at.isAfter(now) }
            return if (i >= 0 && Duration.between(hours[i].at, now).toMinutes() < 60) i else -1
        }

        /** The sky from [now] until [until], or null when the forecast is too old to speak (better silent than wrong). */
        fun sky(now: ZonedDateTime, until: ZonedDateTime = now.toLocalDate().plusDays(1).atStartOfDay(now.zone)): Sky? {
            if (now.toInstant().toEpochMilli() - fetched > FRESH) return null
            val n = hourAt(now)
            if (n < 0) return null
            val glance = minOf(n + GLANCE + 1, hours.size)
            val end = hours.indexOfFirst { !it.at.isBefore(until) }.let { if (it < 0) hours.size else it }
            val snowInGlance = (n until glance).any { snow(hours[it].code) && hours[it].chance >= 40 }
            val temp = hours[n].temp.takeIf { !it.isNaN() }?.roundToInt()

            // Falling now: the observed sky while it is this hour's, else the hour's forecast
            val seen = current?.takeIf { currentAt?.truncatedTo(ChronoUnit.HOURS)?.isEqual(hours[n].at) == true } ?: hours[n].code
            if (wet(seen) && hours[n].chance >= 40) return Sky(Wet(hours[n].at.withZoneSameInstant(now.zone), Sure.NOW, snowInGlance), temp)

            // Cielo's glance looks twelve hours on and lets the surer rain speak first; the rest of the day comes after
            fun find(from: Int, to: Int): Int? = (from until to).firstOrNull { hours[it].chance >= 50 } ?: (from until to).firstOrNull { hours[it].chance >= 30 }
            val i = find(n + 1, minOf(glance, end)) ?: find(maxOf(glance, n + 1), end) ?: return Sky(null, temp)
            val sure = when { hours[i].chance >= 70 -> Sure.FROM; hours[i].chance >= 50 -> Sure.LIKELY; else -> Sure.CHANCE }
            val snow = sure != Sure.CHANCE && if (i < glance) snowInGlance else snow(hours[i].code)
            return Sky(Wet(hours[i].at.withZoneSameInstant(now.zone), sure, snow, (n until i).all { hours[it].chance < 30 }), temp)
        }
    }

    private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
    /** A forecast older than this says nothing, as in Cielo. */
    const val FRESH = 6 * 3_600_000L
    /** How far Cielo's glance looks, in hours. */
    private const val GLANCE = 12
    private const val HALF_HOUR = 30 * 60_000L

    private fun snow(code: Int) = code in 71..77 || code == 85 || code == 86
    private fun wet(code: Int) = code in 51..67 || code in 71..77 || code in 80..86 || code == 95 || code == 96 || code == 99

    /** Open-Meteo's JSON, as Cielo keeps it (yesterday at the front) or as Sveglia fetches it. */
    fun parse(json: String, place: String, fromCielo: Boolean, fetched: Long): Forecast {
        val j = JSONObject(json)
        val zone = runCatching { ZoneId.of(j.getString("timezone")) }.getOrDefault(ZoneId.systemDefault())
        val h = j.getJSONObject("hourly")
        val t = h.getJSONArray("time")
        val chance = h.optJSONArray("precipitation_probability"); val mm = h.optJSONArray("precipitation")
        val temp = h.optJSONArray("temperature_2m"); val code = h.optJSONArray("weather_code")
        fun JSONArray?.num(i: Int, or: Double) = if (this == null || isNull(i)) or else optDouble(i, or)
        val hours = List(t.length()) { i ->
            Hour(LocalDateTime.parse(t.getString(i)).atZone(zone), chance.num(i, 0.0).roundToInt(), mm.num(i, 0.0),
                temp.num(i, Double.NaN), code.num(i, 0.0).roundToInt())
        }
        val cur = j.optJSONObject("current")
        return Forecast(place, fromCielo, fetched, hours, cur?.takeIf { it.has("weather_code") }?.optInt("weather_code"),
            runCatching { LocalDateTime.parse(cur!!.getString("time")).atZone(zone) }.getOrNull())
    }

    // ---- On the phone (off the main thread) -----------------------------------------------------

    /** Cielo's home place and its forecast; lets only Fold Widgets and Sveglia read. */
    private val CIELO: Uri get() = Uri.parse("content://com.cerniera.cielo.sky/home")

    private fun cielo(c: Context): Forecast? = runCatching {
        c.contentResolver.query(CIELO, null, null, null, null)?.use { cur ->
            fun col(n: String) = cur.getColumnIndexOrThrow(n)
            if (!cur.moveToFirst()) null
            else parse(cur.getString(col("forecast")), cur.getString(col("name")), true, cur.getLong(col("fetched")))
        }
    }.getOrNull()

    /** The forecast as the phone holds it now, without the network: Cielo's, else Sveglia's own. */
    fun read(c: Context): Forecast? = cielo(c) ?: Morning.own(c)

    /** Brings it up to date if it is older than [maxAge]: Cielo fetches its own; without Cielo, Sveglia does. */
    fun refresh(c: Context, maxAge: Long = HALF_HOUR) {
        runCatching { c.contentResolver.call(CIELO, "refresh", maxAge.toString(), null) }
        if (cielo(c) == null && System.currentTimeMillis() - (Morning.own(c)?.fetched ?: 0L) > maxAge) Morning.fetchWeather(c)
    }

    // ---- For settings: what the words leave out ---------------------------------------------------

    /** "Leeds, from Cielo at 06:41". */
    fun source(f: Forecast, zone: ZoneId = ZoneId.systemDefault()) =
        "${f.place}, from ${if (f.fromCielo) "Cielo" else "Open-Meteo"} at ${Instant.ofEpochMilli(f.fetched).atZone(zone).format(HHMM)}"

    /** The rest of today's hours with a chance worth reading, "10:00  70%  0.4 mm", or the highest there is. */
    fun chances(f: Forecast, now: ZonedDateTime): String {
        val n = f.hourAt(now)
        if (n < 0) return "The forecast doesn't reach this hour."
        val rest = f.hours.drop(n).filter { it.at.withZoneSameInstant(now.zone).toLocalDate() == now.toLocalDate() }
        fun hm(h: Hour) = h.at.withZoneSameInstant(now.zone).format(HHMM)
        val worth = rest.filter { it.chance >= 30 }
        if (worth.isEmpty()) return rest.maxByOrNull { it.chance }?.let { "No hour reaches 30% today. The highest is ${it.chance}%, at ${hm(it)}." } ?: ""
        return worth.joinToString("\n") { "${hm(it)} · ${it.chance}% · ${"%.1f".format(java.util.Locale.UK, it.mm)} mm" }
    }
}
