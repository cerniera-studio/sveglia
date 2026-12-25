package com.cerniera.sveglia

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.media.RingtoneManager
import android.net.Uri
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.VibrationEffect
import android.os.Vibrator
import com.cerniera.kit.Crash

/**
 * The alarm while it happens. The dawn phase is silent: the wake screen rises like a sunrise. At
 * the alarm's time the sound begins almost inaudibly and swells over a minute, with a soft pulse
 * after thirty seconds. It stops when the phone is folded or unfolded, when Stop is touched, or by
 * itself after fifteen minutes. A tap anywhere snoozes for nine.
 */
class RingService : Service() {
    private val h = Handler(Looper.getMainLooper())
    private val voice by lazy { Voice(this, "Alarm sound") }
    private var vibrator: Vibrator? = null

    override fun onBind(i: Intent?): IBinder? = null

    override fun onStartCommand(i: Intent?, flags: Int, startId: Int): Int {
        val id = i?.getIntExtra("id", -1) ?: -1
        when (i?.action) {
            // An alarm already sounding is never put back to a dawn: the other one rings at its own time without one
            AlarmReceiver.DAWN -> if (Live.phase == Live.Phase.RING) foreground(Live.id, true) else { foreground(id, false); dawn(id) }
            AlarmReceiver.RING -> { foreground(id, true); ring(id) }
            // Never over a real one
            PREVIEW -> if (Live.id >= 0 && (Live.phase == Live.Phase.RING || Live.phase == Live.Phase.DAWN)) foreground(Live.id, Live.phase == Live.Phase.RING) else { foreground(-1, false); preview() }
            STOP -> stop(snooze = false)
            SNOOZE -> stop(snooze = true)
            QUIET -> quiet()
            SEEN -> if (Live.phase == Live.Phase.DAWN || Live.phase == Live.Phase.RING) note(Live.id, Live.phase == Live.Phase.RING, open = false) else stopSelf()
            else -> stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun foreground(id: Int, ringing: Boolean) {
        note(id, ringing)
        // The full-screen intent only opens the wake screen by itself when the phone is locked or the
        // screen is off; while it is in use Android shows a heads-up instead. Opening it from here
        // is what puts it on screen then, and Android allows that only with "Appear on top".
        openWake()
    }

    /**
     * The notification; while the wake screen is showing, on a quiet channel, with no card over the time.
     * [open] lets it open that screen over the lock screen; not when the screen has just been left.
     */
    private fun note(id: Int, ringing: Boolean, open: Boolean = true) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Alarms", NotificationManager.IMPORTANCE_HIGH).apply {
            setSound(null, null); enableVibration(false); description = "The alarm while it rings"
        })
        nm.createNotificationChannel(NotificationChannel(CHANNEL_SEEN, "Alarm on screen", NotificationManager.IMPORTANCE_LOW).apply {
            setSound(null, null); enableVibration(false); description = "The alarm while its own screen is showing"
        })
        val seen = Live.watched
        val wake = PendingIntent.getActivity(this, 0, Intent(this, WakeActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION), PendingIntent.FLAG_IMMUTABLE)
        fun act(label: String, action: String) = Notification.Action.Builder(null, label,
            PendingIntent.getService(this, action.hashCode(), Intent(this, RingService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE)).build()
        val a = Alarms.get(this, id)
        val n = Notification.Builder(this, if (seen) CHANNEL_SEEN else CHANNEL)
            .setSmallIcon(R.drawable.ic_stat)
            .setContentTitle(a?.label?.takeIf { it.isNotBlank() } ?: "Sveglia")
            .setContentText(if (ringing) "Fold or unfold the phone to stop" else "Dawn is rising")
            .setCategory(Notification.CATEGORY_ALARM)
            .apply { if (!seen && open) setFullScreenIntent(wake, true) }
            .setContentIntent(wake)
            .setOngoing(true)
            .apply {
                // There is nothing to snooze until it rings
                if (ringing) { addAction(act("Snooze", SNOOZE)); addAction(act("Stop", STOP)) } else addAction(act("Skip the alarm", STOP))
            }
            .build()
        runCatching { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK) }
            .onFailure { Crash.save(this, "Sveglia", "startForeground", it) }
    }

    private fun openWake() {
        runCatching {
            // Tests only: a pop-up window at the bounds the preview asked for (see launchBounds)
            val opts = launchBounds?.let { b ->
                android.app.ActivityOptions.makeBasic().setLaunchBounds(b).apply {
                    // Opened from a service there is no pop-up window to inherit, so ask for one.
                    // A hidden setting: the test allows it (hidden_api_policy), and debug builds only get here.
                    runCatching { javaClass.getMethod("setLaunchWindowingMode", Int::class.javaPrimitiveType).invoke(this, 5) }
                }.toBundle()
            }
            launchBounds = null
            startActivity(Intent(this, WakeActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT), opts)
        }.onFailure { Crash.save(this, "Sveglia", "Opening the wake screen", it) }
    }

    private fun dawn(id: Int) {
        val a = Alarms.get(this, id) ?: return ring(id)
        val ringAt = a.next(Alarm.now().minusMinutes(a.dawn.toLong() + 1))?.toInstant()?.toEpochMilli() ?: return ring(id)
        Live.begin(Live.Phase.DAWN, id, System.currentTimeMillis(), ringAt)
        morning(fetch = true)
    }

    private fun ring(id: Int) {
        // Another alarm still sounding is done with when this one starts. A preview's own timers go too, or
        // they would stop a real alarm that came due in the middle of it
        if (Live.phase == Live.Phase.RING && Live.id >= 0 && Live.id != id) Alarms.rang(this, Live.id, Live.ringAt)
        hush()
        val now = System.currentTimeMillis()
        // Brought back after being cut short, it keeps the time it first rang
        val at = Alarms.owed(this)?.takeIf { it.first == id }?.second ?: now
        if (Live.phase != Live.Phase.DAWN || Live.id != id) Live.begin(Live.Phase.RING, id, at, at)
        Live.phase = Live.Phase.RING
        // Whatever comes next is set now, not when this one is stopped: the next may be minutes away
        Alarms.schedule(this)
        val watch = object : Runnable { override fun run() { Alarms.insure(this@RingService, id, Live.ringAt); h.postDelayed(this, 60_000) } }
        watch.run()
        openWake()
        morning(fetch = Live.forecast == null)
        Live.changed()
        sound(Alarms.get(this, id)?.sound)
        h.postDelayed({ stop(snooze = false) }, Alarms.RING_MS)
    }

    /** Silence, and nothing left waiting to happen. */
    private fun hush() {
        h.removeCallbacksAndMessages(null)
        voice.stop()
        runCatching { vibrator?.cancel() }; vibrator = null
    }

    /**
     * The morning line: today's first event and the sky, from the forecast that Mattina will then
     * speak from too ([Accordo]). With [fetch] (the start of the dawn, or a ring with none before it)
     * the copy on the phone speaks at once and the fetched one follows. At the ring after a dawn the
     * line is only written again, so it is true for the moment it is read.
     */
    private fun morning(fetch: Boolean) {
        val app = applicationContext
        Thread {
            fun say(f: Accordo.Forecast?) {
                if (Live.phase != Live.Phase.DAWN && Live.phase != Live.Phase.RING) return
                val line = Morning.line(app, f)
                Live.forecast = f; Live.morning = line; Live.changed()
            }
            runCatching {
                if (!Morning.showWeather(app)) { say(null); return@Thread }
                if (fetch) { say(Accordo.read(app)); Accordo.refresh(app) }
                say(Accordo.read(app) ?: Live.forecast)
            }
        }.start()
    }

    /** Tests only (debuggable builds): what the ringing line and Mattina each said, for the emulator to compare. */
    private fun recordAccord() {
        if ((applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        val f = Live.forecast
        java.io.File(filesDir, "accordo.json").writeText(org.json.JSONObject()
            .put("line", Live.morning).put("sky", Live.page?.rows?.firstOrNull { it.label == "SKY" }?.main ?: "")
            .put("sub", Live.page?.rows?.firstOrNull { it.label == "SKY" }?.sub ?: "")
            .put("cielo", f?.fromCielo ?: false).put("place", f?.place ?: "").put("fetched", f?.fetched ?: 0L).toString())
    }

    /** A thirty-second dawn and ten seconds of sound, from the app, to see and hear it. */
    private fun preview() {
        hush()
        val now = System.currentTimeMillis()
        Live.begin(Live.Phase.DAWN, -1, now, now + 30_000)
        morning(fetch = true)
        // The preview's sky is the next alarm's: the real sun as it will stand when that alarm rings
        Alarms.next(this)?.let { Live.skyOffset = it.ring.toInstant().toEpochMilli() - (now + 30_000) }
        h.postDelayed({ Live.phase = Live.Phase.RING; morning(fetch = Live.forecast == null); Live.changed(); sound(Alarms.next(this)?.let { n -> Alarms.get(this, n.id)?.sound }); h.postDelayed({ stop(false) }, 10_000) }, 30_000)
    }

    private fun sound(uri: String?) {
        // The one chosen; else the phone's own alarm; and always, at the last, one of Sveglia's
        val phone = runCatching { RingtoneManager.getActualDefaultRingtoneUri(this, RingtoneManager.TYPE_ALARM) }.getOrNull()
        voice.play(listOf(uri?.let(Uri::parse) ?: phone, Uri.parse(Sounds.default(this)), phone), 0.03f)
        // Swell from a whisper to full over a minute
        val start = System.currentTimeMillis()
        h.post(object : Runnable {
            override fun run() {
                if (!voice.sounding) return
                val t = ((System.currentTimeMillis() - start) / 60_000f).coerceIn(0f, 1f)
                val v = 0.03f + 0.97f * t * t
                voice.volume(v)
                if (t < 1f) h.postDelayed(this, 500)
            }
        })
        h.postDelayed({
            vibrator = getSystemService(Vibrator::class.java)
            runCatching { vibrator?.vibrate(VibrationEffect.createWaveform(longArrayOf(0, 400, 900, 400, 1600), 0)) }
        }, 30_000)
    }

    /** Deroga moved this alarm while its dawn was rising: the dawn ends, and nothing is marked as rung. */
    private fun quiet() {
        if (Live.phase == Live.Phase.DAWN) { h.removeCallbacksAndMessages(null); Live.end(snoozed = false); stopForeground(STOP_FOREGROUND_REMOVE) }
        if (Live.phase == Live.Phase.IDLE) stopSelf()
    }

    private fun stop(snooze: Boolean) {
        // Closed in the middle of a ring and not yet back: the one still owed is the one meant
        if (Live.phase == Live.Phase.IDLE) Alarms.owed(this)?.let { (id, at) -> Live.id = id; Live.ringAt = at }
        val id = Live.id
        hush()
        if (id >= 0) Alarms.safe(this)
        if (id >= 0) { if (snooze) Alarms.snooze(this, id, ringAt = Live.ringAt) else Alarms.rang(this, id, Live.ringAt) }
        // Mattina: a stopped alarm (not a snooze, not a skipped dawn) leaves the morning on screen
        // Fold Widgets' Momento: the morning has begun, so it gives the day's first things (12 Dec 2026)
        if (!snooze && Live.phase == Live.Phase.RING) runCatching {
            sendBroadcast(Intent("com.cerniera.MOMENTO_REFRESH").setPackage("com.fergusonconsultancy.foldwidgets")
                .putExtra("woke", System.currentTimeMillis()))
        }
        if (!snooze && Live.phase == Live.Phase.RING && Mattina.enabled(this)) {
            Live.mattina(System.currentTimeMillis() + Live.MATTINA_MS)
            val app = applicationContext
            Thread {
                runCatching {
                    // The forecast the line spoke from; read now only if the ring was stopped before there was one
                    if (Live.forecast == null && Morning.showWeather(app)) Live.forecast = Accordo.read(app)
                    Live.page = Mattina.gather(app, Live.forecast); Live.changed()
                    recordAccord()
                }
                // Last night may reach Health Connect only once the watch has synced: look again
                // every 20 seconds while Mattina is showing, and add the row when it arrives
                val waiting = { Sleep.wanted(app) && Sleep.allowed(app) && Live.page?.rows?.none { it.label == "SLEEP" } != false }
                while (waiting() && Live.phase == Live.Phase.MORNING && System.currentTimeMillis() + 20_000 < Live.morningUntil) {
                    Thread.sleep(20_000)
                    if (Live.phase != Live.Phase.MORNING) break
                    if (Mattina.sleep(app) != null) runCatching { Live.page = Mattina.gather(app, Live.forecast); Live.changed() }
                }
            }.start()
        } else Live.end(snoozed = snooze)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        hush()
        super.onDestroy()
    }

    companion object {
        /**
         * Tests only (debug builds, set from MainActivity's `--es bounds l,t,r,b`): open the
         * preview's wake screen in a pop-up window at these bounds, so the emulator can resize it
         * mid-dawn (adaptive quality, 19 Nov 2026). Used once, then cleared.
         */
        @Volatile var launchBounds: android.graphics.Rect? = null
        const val CHANNEL = "alarm"
        const val CHANNEL_SEEN = "alarm-on-screen"
        const val SEEN = "com.cerniera.sveglia.SEEN"
        const val STOP = "com.cerniera.sveglia.STOP"
        const val SNOOZE = "com.cerniera.sveglia.SNOOZE"
        const val QUIET = "com.cerniera.sveglia.QUIET"
        const val PREVIEW = "com.cerniera.sveglia.PREVIEW"

        fun send(c: Context, action: String) = c.startService(Intent(c, RingService::class.java).setAction(action))
    }
}

/** What is happening now, shared between the service and the wake screen. */
object Live {
    /** MORNING: the alarm has been stopped and Mattina puts the morning together under the time. */
    enum class Phase { IDLE, DAWN, RING, MORNING }

    /** How long Mattina stays without a touch. */
    const val MATTINA_MS = 3 * 60_000L

    @Volatile var phase = Phase.IDLE
    /** The wake screen is showing. */
    @Volatile var watched = false
    @Volatile var id = -1
    @Volatile var dawnStart = 0L
    @Volatile var ringAt = 0L
    @Volatile var snoozed = false
    /** One line for the ring: the day's first event and the weather ("" when there's nothing to say). */
    @Volatile var morning = ""
    /** Accordo: the one forecast this morning speaks from, held from the ringing line through Mattina. */
    @Volatile var forecast: Accordo.Forecast? = null
    /** Added to the clock to find the sky drawn: 0 for a real alarm; a preview shows its alarm's sky. */
    @Volatile var skyOffset = 0L
    /** Mattina's page once gathered, and when it leaves by itself. */
    @Volatile var page: Mattina.Page? = null
    @Volatile var morningUntil = 0L
    private val listeners = mutableSetOf<() -> Unit>()

    fun begin(p: Phase, id: Int, dawnStart: Long, ringAt: Long) {
        phase = p; this.id = id; this.dawnStart = dawnStart; this.ringAt = ringAt; snoozed = false; skyOffset = 0L; morning = ""; forecast = null; page = null
        changed()
    }

    fun mattina(until: Long) { phase = Phase.MORNING; morningUntil = until; snoozed = false; page = null; skyOffset = 0L; changed(); id = -1 }

    fun end(snoozed: Boolean) { phase = Phase.IDLE; page = null; this.snoozed = snoozed; changed(); id = -1 }

    /** 0 at the start of the dawn, 1 at the alarm's time. */
    fun progress(now: Long = System.currentTimeMillis()): Float = when (phase) {
        Phase.RING, Phase.MORNING -> 1f
        Phase.DAWN -> if (ringAt <= dawnStart) 1f else ((now - dawnStart).toFloat() / (ringAt - dawnStart)).coerceIn(0f, 1f)
        Phase.IDLE -> 0f
    }

    /** The moment whose real sun the wake screen draws. */
    fun skyAt(now: Long = System.currentTimeMillis()) = now + skyOffset

    fun listen(l: () -> Unit) = synchronized(listeners) { listeners += l }
    fun unlisten(l: () -> Unit) = synchronized(listeners) { listeners -= l }
    fun changed() = synchronized(listeners) { listeners.toList() }.forEach { it() }
}
