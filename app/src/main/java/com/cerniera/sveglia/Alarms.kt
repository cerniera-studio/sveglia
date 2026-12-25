package com.cerniera.sveglia

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * The alarms, kept in the app's preferences, and the two system alarms that serve them: the ring
 * itself (set as an alarm clock, so the status bar and lock screen show the real wake time and the
 * system wakes the phone for it), and the dawn before it.
 */
object Alarms {
    private fun prefs(c: Context) = Kept.prefs(c, "sveglia")

    fun all(c: Context): List<Alarm> = runCatching {
        val a = JSONArray(prefs(c).getString("alarms", "[]"))
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val days = o.optJSONArray("days")?.let { d -> (0 until d.length()).map { d.getInt(it) }.toSet() } ?: emptySet()
            Alarm(o.getInt("id"), o.getInt("h"), o.getInt("m"), days, o.optString("label"), o.optInt("dawn", 20),
                o.optBoolean("on", true), if (o.has("sound")) o.getString("sound") else null,
                o.optJSONObject("deroga")?.let { d -> runCatching {
                    val m = d.getInt("m")
                    Deroga(LocalDate.parse(d.getString("d")), if (m < 0) null else LocalTime.of(m / 60, m % 60))
                }.getOrNull() })
        }.sortedWith(compareBy({ it.hour }, { it.minute }))
    }.getOrDefault(emptyList())

    private fun save(c: Context, list: List<Alarm>) {
        val a = JSONArray()
        val today = LocalDate.now()
        list.forEach { x ->
            a.put(JSONObject().put("id", x.id).put("h", x.hour).put("m", x.minute).put("days", JSONArray(x.days.sorted()))
                .put("label", x.label).put("dawn", x.dawn).put("on", x.enabled).apply {
                    x.sound?.let { put("sound", it) }
                    // An exemption whose day has gone is dropped
                    x.deroga?.takeIf { !it.date.isBefore(today) }?.let { d ->
                        put("deroga", JSONObject().put("d", d.date.toString()).put("m", d.at?.let { it.hour * 60 + it.minute } ?: -1))
                    }
                })
        }
        prefs(c).edit().putString("alarms", a.toString()).apply()
        schedule(c)
    }

    fun put(c: Context, a: Alarm) {
        // A new time is a new alarm: what was rung or skipped at the old one doesn't hold it back
        val was = get(c, a.id)
        if (was?.time != a.time) prefs(c).edit().remove("done_${a.id}").apply()
        // Switched off or given a new time, its snooze goes with it
        if (!a.enabled || (was != null && was.time != a.time)) clearSnooze(c, a.id)
        save(c, all(c).filter { it.id != a.id } + a)
    }
    fun remove(c: Context, id: Int) { clearSnooze(c, id); save(c, all(c).filter { it.id != id }) }
    fun get(c: Context, id: Int) = all(c).firstOrNull { it.id == id }
    fun newId(c: Context) = (all(c).maxOfOrNull { it.id } ?: 0) + 1

    // ---- Deroga: one day's exemption ---------------------------------------------------------

    /** The exemption of [a] still to come, or null: none, or already rung, skipped or gone by. */
    fun standing(c: Context, a: Alarm, from: ZonedDateTime = Alarm.now()): Deroga? =
        a.standing(from)?.takeIf { ZonedDateTime.of(it.date, it.at ?: a.time, from.zone).toInstant().toEpochMilli() > done(c, a.id) }

    /** The day an exemption of [a] would speak of: the one it already has, or its next ring's. */
    fun derogaDate(c: Context, a: Alarm, from: ZonedDateTime = Alarm.now()): LocalDate? =
        standing(c, a, from)?.date ?: upcoming(c, a, from)?.toLocalDate()

    /**
     * Exempts alarm [id] for one day, or with null puts the usual time back. Setting the usual time is
     * the same as no exemption, and a one-off alarm let off is simply switched off.
     */
    fun derogate(c: Context, id: Int, d: Deroga?) {
        val a = get(c, id) ?: return
        val now = Alarm.now()
        if (d?.at != null && !ZonedDateTime.of(d.date, d.at, now.zone).isAfter(now)) return
        // Its dawn may already be rising for the old time: end it, without counting it as rung
        if (Live.phase == Live.Phase.DAWN && Live.id == id) RingService.send(c, RingService.QUIET)
        // An earlier day's exemption that this one replaces has been used: that day's usual time stays quiet
        a.deroga?.takeIf { d != null && it.date.isBefore(d.date) }?.let { markDone(c, a, it.date, 0L) }
        put(c, when {
            d != null && d.at == null && a.days.isEmpty() -> a.copy(enabled = false, deroga = null)
            d?.at == a.time -> a.copy(deroga = null)
            else -> a.copy(deroga = d)
        })
    }

    private fun done(c: Context, id: Int) = prefs(c).getLong("done_$id", 0L)

    /** Marks [a] dealt with up to [ringAt] and, on an exempted [date], past its usual time too. */
    private fun markDone(c: Context, a: Alarm, date: LocalDate, ringAt: Long) {
        val usual = ZonedDateTime.of(date, a.time, ZoneId.systemDefault()).toInstant().toEpochMilli()
        prefs(c).edit().putLong("done_${a.id}", maxOf(ringAt, usual)).apply()
    }

    // ---- Snooze ------------------------------------------------------------------------------

    fun snooze(c: Context, id: Int, minutes: Int = 9, ringAt: Long = System.currentTimeMillis()) {
        others(c, id, ringAt)
        prefs(c).edit().putLong("snooze_at", System.currentTimeMillis() + minutes * 60_000L).putInt("snooze_id", id).apply()
        schedule(c)
    }

    /** Ends [id]'s own snooze. Another alarm's is left alone: stopping one never silences the other. */
    fun clearSnooze(c: Context, id: Int) { if (prefs(c).getInt("snooze_id", -1) == id) prefs(c).edit().remove("snooze_at").remove("snooze_id").apply() }

    private fun snoozed(c: Context): Pair<Long, Int>? {
        val at = prefs(c).getLong("snooze_at", 0L)
        return if (at > System.currentTimeMillis()) at to prefs(c).getInt("snooze_id", -1) else null
    }

    /**
     * After an alarm has been stopped, rung or skipped during its dawn: a one-off switches itself
     * off, and a repeating one is marked done up to [ringAt] so a skipped ring doesn't still sound.
     */
    fun rang(c: Context, id: Int, ringAt: Long) { others(c, id, ringAt); settled(c, id, ringAt) }

    /**
     * Alarms set for the same minute ring as one, so what is done with it is done with them all. Without
     * this a one-off beside it would stay switched on and ring a day late.
     */
    private fun others(c: Context, id: Int, ringAt: Long) {
        val now = System.currentTimeMillis()
        if (ringAt > now + 1000) return   // its dawn was skipped: the others haven't come due
        val before = ZonedDateTime.ofInstant(Instant.ofEpochMilli(ringAt - 60_000), ZoneId.systemDefault())
        all(c).filter { it.id != id && it.enabled }.forEach { b ->
            val t = b.next(before)?.toInstant()?.toEpochMilli() ?: return@forEach
            if (kotlin.math.abs(t - ringAt) < 60_000 && t <= now && t > done(c, b.id)) settled(c, b.id, t)
        }
    }

    private fun settled(c: Context, id: Int, ringAt: Long) {
        clearSnooze(c, id)
        // Never moved back within a day: an exemption may already have marked the usual time as done
        val before = done(c, id)
        prefs(c).edit().putLong("done_$id", if (before - ringAt in 0..86_400_000L) before else ringAt).apply()
        val a = get(c, id) ?: return schedule(c)
        // Rung on its exempted day: the exemption is spent, and the usual time mustn't ring as well
        val day = Instant.ofEpochMilli(ringAt).atZone(ZoneId.systemDefault()).toLocalDate()
        val spent = a.deroga?.date == day
        if (spent) markDone(c, a, day, ringAt)
        when {
            a.days.isEmpty() -> put(c, a.copy(enabled = false, deroga = null))
            spent -> put(c, a.copy(deroga = null))
            else -> schedule(c)
        }
    }

    /** The next sound of [a] after [from] that hasn't already been dealt with. */
    private fun upcoming(c: Context, a: Alarm, from: ZonedDateTime): ZonedDateTime? {
        val done = done(c, a.id)
        var t = a.next(from) ?: return null
        while (t.toInstant().toEpochMilli() <= done) t = a.next(t) ?: return null
        return t
    }

    // ---- What comes next ---------------------------------------------------------------------

    data class Next(val id: Int, val ring: ZonedDateTime, val dawnStart: ZonedDateTime?, val snooze: Boolean)

    fun next(c: Context, from: ZonedDateTime = Alarm.now()): Next? {
        val candidates = all(c).mapNotNull { a ->
            upcoming(c, a, from)?.let { ring ->
                val d = ring.minusMinutes(a.dawn.toLong())
                Next(a.id, ring, if (a.dawn > 0) (if (d.isAfter(from)) d else null) else null, false)
            }
        }.toMutableList()
        snoozed(c)?.let { (at, id) -> candidates += Next(id, ZonedDateTime.ofInstant(Instant.ofEpochMilli(at), ZoneId.systemDefault()), null, true) }
        return candidates.minByOrNull { it.ring.toInstant() }
    }

    fun canExact(c: Context) = c.getSystemService(AlarmManager::class.java)?.canScheduleExactAlarms() == true

    fun schedule(c: Context) {
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val ring = pending(c, AlarmReceiver.RING, 0)
        val dawn = pending(c, AlarmReceiver.DAWN, 0)
        am.cancel(ring); am.cancel(dawn)
        val n = next(c) ?: return prefs(c).edit().remove("armed_at").remove("armed_id").apply()
        val due = n.ring.toInstant().toEpochMilli()
        prefs(c).edit().putLong("armed_at", due).putInt("armed_id", n.id).apply()
        if (!canExact(c)) {
            // Android 12 with the permission refused: a few minutes late is better than never
            runCatching { am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, due, pending(c, AlarmReceiver.RING, n.id)) }
            return
        }
        val show = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        runCatching { am.setAlarmClock(AlarmManager.AlarmClockInfo(n.ring.toInstant().toEpochMilli(), show), pending(c, AlarmReceiver.RING, n.id)) }
        n.dawnStart?.let { d ->
            if (d.isBefore(n.ring)) runCatching { am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, d.toInstant().toEpochMilli(), pending(c, AlarmReceiver.DAWN, n.id)) }
        }
    }

    // ---- If something goes wrong while it rings ----------------------------------------------

    /**
     * While an alarm rings, a second one is always set a little ahead of it, and moved on each minute.
     * If Android closes Sveglia, or it fails, that one brings the ring back; stopped or snoozed, it is
     * taken away ([safe]). [ringAt] is the ring's own time, for when it is finally dealt with.
     */
    fun insure(c: Context, id: Int, ringAt: Long, ahead: Long = AGAIN_MS) {
        val p = prefs(c); val now = System.currentTimeMillis()
        val same = p.getInt("ringing_id", -1) == id && p.getLong("ringing_at", 0L) == ringAt
        p.edit().putInt("ringing_id", id).putLong("ringing_at", ringAt).putLong("ringing_from", if (same) p.getLong("ringing_from", now) else now).apply()
        val am = c.getSystemService(AlarmManager::class.java) ?: return
        val at = now + ahead; val again = pending(c, AlarmReceiver.AGAIN, id)
        runCatching { if (canExact(c)) am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, again) else am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, at, again) }
    }

    /** The ring has been dealt with: nothing more is owed. */
    fun safe(c: Context) {
        prefs(c).edit().remove("ringing_id").remove("ringing_at").remove("ringing_from").apply()
        c.getSystemService(AlarmManager::class.java)?.cancel(pending(c, AlarmReceiver.AGAIN, 0))
    }

    /** The ring that was cut short: its alarm and its own time, or null when none is owed. */
    fun owed(c: Context): Pair<Int, Long>? {
        val p = prefs(c); val id = p.getInt("ringing_id", -1)
        return if (id < 0) null else id to p.getLong("ringing_at", 0L)
    }

    /** Brings a ring that was cut short back, unless it has had its fifteen minutes. True when it should sound. */
    fun again(c: Context): Boolean {
        val (id, at) = owed(c) ?: return false
        if (Live.phase == Live.Phase.RING && Live.id == id) return false
        if (get(c, id) != null && System.currentTimeMillis() - prefs(c).getLong("ringing_from", 0L) < RING_MS) return true
        safe(c); rang(c, id, at)
        return false
    }

    /**
     * After a restart or an update: an alarm that came due while the phone was off rings now if it is
     * less than half an hour late. Later than that it has been missed, and a one-off is switched off
     * rather than left to ring tomorrow.
     */
    fun recover(c: Context) {
        if (Live.phase == Live.Phase.RING) return
        val p = prefs(c); val now = System.currentTimeMillis()
        owed(c)?.let { (id, at) -> if (again(c)) insure(c, id, at, 2000L); return }
        val at = p.getLong("armed_at", 0L); val a = get(c, p.getInt("armed_id", -1)) ?: return
        if (at == 0L || at > now || !a.enabled || done(c, a.id) >= at) return
        if (now - at < LATE_MS) insure(c, a.id, at, 2000L) else if (a.days.isEmpty()) settled(c, a.id, at)
    }

    /** How long a ring lasts by itself. */
    const val RING_MS = 15 * 60_000L
    private const val AGAIN_MS = 100_000L
    private const val LATE_MS = 30 * 60_000L

    private fun pending(c: Context, action: String, id: Int): PendingIntent =
        PendingIntent.getBroadcast(c, when (action) { AlarmReceiver.RING -> 1; AlarmReceiver.DAWN -> 2; else -> 3 },
            Intent(c, AlarmReceiver::class.java).setAction(action).putExtra("id", id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
}

/** The system's alarms arrive here and hand over to the ringing service. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        val id = i.getIntExtra("id", -1)
        when (i.action) {
            DAWN, RING -> c.startForegroundService(Intent(c, RingService::class.java).setAction(i.action).putExtra("id", id))
            AGAIN -> if (Alarms.again(c)) c.startForegroundService(Intent(c, RingService::class.java).setAction(RING).putExtra("id", Alarms.owed(c)!!.first))
        }
    }

    companion object {
        const val DAWN = "com.cerniera.sveglia.DAWN"
        const val RING = "com.cerniera.sveglia.RING"
        /** The ring that was cut short, brought back ([Alarms.insure]). */
        const val AGAIN = "com.cerniera.sveglia.AGAIN"
    }
}

/** Alarms don't survive a restart or a clock change on their own: set them again. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        // Before the first unlock too, so a phone that restarted itself in the night still wakes you
        if (i.action in RESTARTED) Alarms.recover(c)
        Daylight.load(c)
        Alarms.schedule(c); Chrono.recover(c)
    }

    private companion object {
        val RESTARTED = setOf(Intent.ACTION_LOCKED_BOOT_COMPLETED, Intent.ACTION_BOOT_COMPLETED, Intent.ACTION_MY_PACKAGE_REPLACED)
    }
}
