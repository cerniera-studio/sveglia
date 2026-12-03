package com.cerniera.sveglia

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import kotlinx.coroutines.runBlocking
import java.time.Duration
import java.time.Instant
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/**
 * Last night's sleep (3 Dec 2026), for Mattina. Samsung Health writes each night's sleep to Health
 * Connect once the watch has synced; Sveglia only reads it, on the phone, nothing sent anywhere.
 *
 * Health Connect carries the night and its stages (awake, light, deep, REM) but not Samsung's
 * sleep score: that would need Samsung's own Health Data SDK, a possible later step.
 *
 * [summarise] and [pick] are pure, so the nights they read can be tested on the JVM.
 */
object Sleep {

    /** One night as Sveglia tells it: in bed from [start] to [end], [asleep] of it asleep. */
    data class Night(val start: ZonedDateTime, val end: ZonedDateTime, val asleep: Duration, val deep: Duration?, val rem: Duration?)

    /** A session as read: its span and its stages (start, end, Health Connect stage type). */
    data class Session(val start: Instant, val end: Instant, val stages: List<Triple<Instant, Instant, Int>>)

    /** The same string HealthPermission.getReadPermission(SleepSessionRecord::class) gives, kept plain so the JVM tests can load this object. */
    const val PERMISSION = "android.permission.health.READ_SLEEP"
    private val HHMM = DateTimeFormatter.ofPattern("HH:mm")
    private val ASLEEP = setOf(
        SleepSessionRecord.STAGE_TYPE_SLEEPING, SleepSessionRecord.STAGE_TYPE_LIGHT,
        SleepSessionRecord.STAGE_TYPE_DEEP, SleepSessionRecord.STAGE_TYPE_REM,
    )

    // ---- The rules ------------------------------------------------------------------------

    /**
     * Last night among [sessions], as of [now]: the latest session of at least 90 minutes that ended
     * in the last six hours, joined with any earlier ones less than two hours before it (a night
     * broken by getting up). Null when there is none yet, so yesterday's night is never shown as today's.
     */
    fun pick(sessions: List<Session>, now: ZonedDateTime): List<Session> {
        val nowI = now.toInstant()
        val sorted = sessions.filter { !it.end.isAfter(nowI.plusSeconds(600)) }.sortedBy { it.end }
        val last = sorted.lastOrNull { Duration.between(it.start, it.end).toMinutes() >= 90 } ?: return emptyList()
        if (last.end.isBefore(nowI.minus(Duration.ofHours(6)))) return emptyList()
        val night = mutableListOf(last)
        for (s in sorted.filter { it.end <= last.start }.asReversed()) {
            if (Duration.between(s.end, night.first().start) <= Duration.ofHours(2)) night.add(0, s) else break
        }
        return night
    }

    /** The night told from its sessions: asleep is the sleeping stages, or the whole span without stages. */
    fun summarise(night: List<Session>, now: ZonedDateTime): Night? {
        if (night.isEmpty()) return null
        var asleep = Duration.ZERO; var deep = Duration.ZERO; var rem = Duration.ZERO
        var staged = false
        for (s in night) {
            if (s.stages.isEmpty()) { asleep += Duration.between(s.start, s.end); continue }
            staged = true
            for ((a, b, type) in s.stages) {
                val d = Duration.between(a, b)
                if (type in ASLEEP) asleep += d
                if (type == SleepSessionRecord.STAGE_TYPE_DEEP) deep += d
                if (type == SleepSessionRecord.STAGE_TYPE_REM) rem += d
            }
        }
        return Night(night.first().start.atZone(now.zone), night.last().end.atZone(now.zone), asleep,
            deep.takeIf { staged && !it.isZero }, rem.takeIf { staged && !it.isZero })
    }

    /** "5 h 20 min", "6 h", "45 min". */
    fun words(d: Duration): String {
        val m = d.toMinutes().coerceAtLeast(0)
        return when {
            m < 60 -> "$m min"
            m % 60 == 0L -> "${m / 60} h"
            else -> "${m / 60} h ${m % 60} min"
        }
    }

    /** Mattina's row: "5 h 20 min asleep", "23:45 to 05:52 · 1 h 7 min deep". */
    fun row(n: Night) = Mattina.Row("SLEEP", "${words(n.asleep)} asleep",
        listOfNotNull("${n.start.format(HHMM)} to ${n.end.format(HHMM)}", n.deep?.let { "${words(it)} deep" }).joinToString(" · "))

    // ---- On the phone ---------------------------------------------------------------------

    private fun prefs(c: Context) = c.getSharedPreferences("morning", Context.MODE_PRIVATE)
    fun wanted(c: Context) = prefs(c).getBoolean("sleep", true)
    fun setWanted(c: Context, on: Boolean) = prefs(c).edit().putBoolean("sleep", on).apply()

    /** Health Connect's state: available, needing an update (Android 13 and older), or not there at all. */
    fun status(c: Context): Int = runCatching { HealthConnectClient.getSdkStatus(c) }.getOrDefault(HealthConnectClient.SDK_UNAVAILABLE)
    fun available(c: Context) = status(c) == HealthConnectClient.SDK_AVAILABLE

    /**
     * Whether Sveglia may read sleep. On Android 14 and later Health Connect is part of the system and
     * its permissions are ordinary ones; before that, the last answer from [refresh] is kept.
     */
    fun allowed(c: Context): Boolean = when {
        !available(c) -> false
        Build.VERSION.SDK_INT >= 34 -> c.checkSelfPermission(PERMISSION) == PackageManager.PERMISSION_GRANTED
        else -> prefs(c).getBoolean("sleep_granted", false)
    }

    /** The intent that asks Health Connect for sleep, or its own page once it has been asked before. */
    fun askIntent(c: Context): Intent {
        val asked = prefs(c).getBoolean("sleep_asked", false)
        prefs(c).edit().putBoolean("sleep_asked", true).apply()
        if (asked && Build.VERSION.SDK_INT >= 34)
            return Intent("android.health.connect.action.MANAGE_HEALTH_PERMISSIONS").putExtra(Intent.EXTRA_PACKAGE_NAME, c.packageName)
        return PermissionController.createRequestPermissionResultContract().createIntent(c, setOf(PERMISSION))
    }

    /** Play's page for Health Connect, when Android 13 or older needs it installed or updated. */
    fun updateIntent(): Intent = Intent(Intent.ACTION_VIEW,
        Uri.parse("market://details?id=com.google.android.apps.healthdata&url=healthconnect%3A%2F%2Fonboarding"))
        .setPackage("com.android.vending")

    fun open(c: Context, i: Intent) = try { c.startActivity(i); true } catch (_: ActivityNotFoundException) { false }

    /** Last night, read from Health Connect. Blocks: call off the main thread. Null when unknown or none yet. */
    fun lastNight(c: Context, now: ZonedDateTime = Alarm.now()): Night? {
        if (!allowed(c)) return null
        return runCatching {
            runBlocking {
                val client = HealthConnectClient.getOrCreate(c)
                val from = now.minusHours(20).toInstant()
                val records = client.readRecords(ReadRecordsRequest(SleepSessionRecord::class,
                    TimeRangeFilter.between(from, now.toInstant().plusSeconds(600)))).records
                val sessions = records.map { r -> Session(r.startTime, r.endTime, r.stages.map { Triple(it.startTime, it.endTime, it.stage) }) }
                summarise(pick(sessions, now), now)
            }
        }.getOrNull()
    }

    /** For settings: checks the permission (before Android 14) and keeps a line about last night. Off the main thread. */
    fun refresh(c: Context): String? {
        if (!available(c)) return null
        if (Build.VERSION.SDK_INT < 34) runCatching {
            val granted = runBlocking { HealthConnectClient.getOrCreate(c).permissionController.getGrantedPermissions() }
            prefs(c).edit().putBoolean("sleep_granted", PERMISSION in granted).apply()
        }
        val n = lastNight(c) ?: return null
        return "Last night: ${words(n.asleep)} asleep, ${n.start.format(HHMM)} to ${n.end.format(HHMM)}"
    }
}
