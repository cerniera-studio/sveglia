package com.cerniera.sveglia

import android.app.Activity
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Bundle
import android.service.dreams.DreamService
import android.view.Gravity
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.view.WindowManager
import android.widget.FrameLayout
import com.cerniera.kit.Kit
import com.cerniera.kit.px
import com.cerniera.kit.rounded
import com.cerniera.kit.text
import kotlin.math.ln

/**
 * What stands on the table: the night ([NightView]) from 22:00, and by day Diurno ([DiurnoView]), the
 * sun at its real height and the day's next things rising towards it (10 Dec 2026). It looks each
 * minute and changes over at 07:00 and 22:00 by itself. [force] pins one ("day" or "night", for
 * "Try Diurno" and the emulator); "demo" pins the day with an afternoon that has something in it.
 */
class Stand(ctx: Context, private val force: String? = null) : FrameLayout(ctx) {
    private var night: NightView? = null
    private var day: DiurnoView? = null
    private var tap: OnClickListener? = null
    var dim = 1f
        set(v) { field = v; night?.dim = v; day?.dim = v }

    val isDay get() = day != null

    /** Flex mode: where the crease lies in the stand, 0 for none. */
    private var fold = 0f
    fun fold(top: Float, now: Boolean) { fold = top; night?.fold(top, now); day?.fold(top, now) }

    /** The alarm was changed from the bedside: say so now, not at the next minute. */
    fun reread() { night?.caption = nextCaption(context); if (day != null) refresh() }

    private fun wantDay() = when (force) {
        "day", "demo" -> true
        "night" -> false
        else -> Diurno.showing(context)
    }

    override fun setOnClickListener(l: OnClickListener?) { tap = l; night?.setOnClickListener(l); day?.setOnClickListener(l) }

    private fun show() {
        val d = wantDay()
        if (d && day == null) {
            removeAllViews(); night = null
            day = DiurnoView(context).also { it.dim = dim; it.fold(fold, true); it.setOnClickListener(tap); addView(it, LayoutParams(-1, -1)) }
            if (force == "demo") day?.scene = Diurno.demo()
        } else if (!d && night == null) {
            removeAllViews(); day = null
            night = NightView(context).also { it.dim = dim; it.fold(fold, true); it.setOnClickListener(tap); addView(it, LayoutParams(-1, -1)) }
        }
    }

    private fun refresh() {
        show()
        night?.caption = nextCaption(context)
        val v = day ?: return
        if (force == "demo") { v.scene = Diurno.demo(); return }
        val app = context.applicationContext
        Thread {
            runCatching { Diurno.freshenWeather(app) }
            val scene = runCatching { Diurno.gather(app) }.getOrNull() ?: return@Thread
            post { if (day === v) v.scene = scene }
        }.start()
    }

    private val minute = object : Runnable {
        override fun run() { refresh(); postDelayed(this, 60_000 - System.currentTimeMillis() % 60_000 + 80) }
    }

    override fun onAttachedToWindow() { super.onAttachedToWindow(); show(); post(minute) }
    override fun onDetachedFromWindow() { removeCallbacks(minute); super.onDetachedFromWindow() }
}

/**
 * The bedside clock: the time over the night (see [NightView] for its styles), dimmed to the room, and by
 * day Diurno. The ambient light sensor sets how bright it is, from barely there in a dark room to
 * readable by a lamp, never below the chosen floor. A touch shows Done for 3.2 seconds (Giulietta).
 *
 * Half-folded (flex mode, 25 Dec 2026) the clock stands above the crease and the flat half rests dark;
 * a touch anywhere raises the tray ([BedsideTray]) on it: the next alarm for one day, and a timer.
 */
class BedsideActivity : Activity(), SensorEventListener {
    private lateinit var clock: Stand
    private var light: Sensor? = null
    private lateinit var tray: BedsideTray
    private lateinit var posture: Posture
    /** The touch that raised the tray does nothing else, so a hand in the dark can't press what it can't see. */
    private var raising = false
    private var room = 0.05f

    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        setShowWhenLocked(true)
        Flex.forTests(this)
        clock = Stand(this, intent?.getStringExtra(EXTRA))
        val done = text("Done", 16f, 0xFFF6F1E6.toInt(), 500).apply {
            setPadding(px(26), px(14), px(26), px(14)); background = rounded(0x22F6F1E6, px(26).toFloat(), 0x66F6F1E6, px(1)); alpha = 0f
            // Not only unseen but absent until a touch asks for it: a blind tap must not close the clock
            visibility = android.view.View.INVISIBLE
            setOnClickListener { finish() }
        }
        val recede = Runnable { done.animate().alpha(0f).setDuration(Kit.SETTLE).withEndAction { done.visibility = android.view.View.INVISIBLE }.start() }
        tray = BedsideTray(this, changed = { clock.reread() }, moved = { dimTo(room) }) { finish() }
        setContentView(FrameLayout(this).apply {
            addView(clock, FrameLayout.LayoutParams(-1, -1))
            addView(tray, FrameLayout.LayoutParams(-1, -1))
            addView(done, FrameLayout.LayoutParams(-2, -2, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL).apply { bottomMargin = px(48) })
        })
        // Only once there is a window: hide the bars for a full-screen sky
        window.insetsController?.let {
            it.hide(WindowInsets.Type.systemBars())
            it.systemBarsBehavior = WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        posture = Posture(this, clock) { crease ->
            done.animate().cancel(); done.alpha = 0f
            done.visibility = android.view.View.INVISIBLE; done.removeCallbacks(recede)
            clock.fold(crease?.top?.toFloat() ?: 0f, now = false)
            tray.stand(crease)
            clock.postDelayed({ Flex.record(this, "bedside", posture.crease, clock, tray.parts()) }, 700)
        }
        clock.setOnClickListener {
            // Half-folded, TalkBack's double tap lands here; a finger is met in dispatchTouchEvent
            if (posture.crease != null) { tray.raise(); return@setOnClickListener }
            done.visibility = android.view.View.VISIBLE
            done.animate().alpha(1f).setDuration(Kit.QUICK).withEndAction(null).start()
            done.removeCallbacks(recede); done.postDelayed(recede, Kit.RECEDE_MS)
        }
        light = getSystemService(SensorManager::class.java)?.getDefaultSensor(Sensor.TYPE_LIGHT)
        dimTo(0.05f)
    }

    override fun onStart() { super.onStart(); posture.start() }
    override fun onStop() { posture.stop(); super.onStop() }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        if (posture.crease == null) return super.dispatchTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> { raising = !tray.up; tray.raise(); tray.held(true) }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> tray.held(false)
        }
        return if (raising) true else super.dispatchTouchEvent(e)
    }

    override fun onResume() {
        super.onResume()
        // The bedside is always the night's own dark, whatever the phone's light setting
        Kit.dark = true
        light?.let { getSystemService(SensorManager::class.java)?.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) }
    }

    override fun onPause() {
        getSystemService(SensorManager::class.java)?.unregisterListener(this)
        super.onPause()
    }

    override fun onSensorChanged(e: SensorEvent) {
        val lux = e.values.firstOrNull() ?: return
        val (b, d) = Bedside.forLux(lux)
        // By day the stand reads in a lit room: never below a quarter brightness
        room = if (clock.isDay) maxOf(b, 0.25f) else b
        dimTo(room); clock.dim = d
    }

    override fun onAccuracyChanged(s: Sensor?, a: Int) {}

    private fun dimTo(b: Float) { window.attributes = window.attributes.apply { screenBrightness = maxOf(b, Night.floorBrightness(this@BedsideActivity), if (::tray.isInitialized && tray.up) 0.10f else 0f) } }

    companion object {
        /** "day", "night" or "demo": pins what stands (Try Diurno, the emulator). */
        const val EXTRA = "diurno"
    }
}

/**
 * The same stand as a screen saver, for when the phone is charging on the bedside table or the desk.
 * Half-folded it gathers above the crease as the bedside clock does, but only to be looked at: any
 * touch ends a screen saver. Android shows a dream inside an activity of its own, and that is what
 * knows how the phone is folded; where it can't be reached, the screen saver stays as it was.
 */
class Nightstand : DreamService(), SensorEventListener {
    private lateinit var clock: Stand
    private var posture: Posture? = null

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        isInteractive = false
        isFullscreen = true
        isScreenBright = false
        clock = Stand(this)
        setContentView(clock)
        val host = window?.context as? Activity
        if (Flex.debuggable(this)) runCatching { java.io.File(filesDir, "dream.txt").writeText("host=${window?.context?.javaClass?.name}\n") }
        posture = host?.let { h ->
            Posture(h, clock) { crease ->
                clock.fold(crease?.top?.toFloat() ?: 0f, now = false)
                Flex.record(this, "screensaver", crease, clock, emptyMap())
            }.also { it.start() }
        }
        getSystemService(SensorManager::class.java)?.let { sm -> sm.getDefaultSensor(Sensor.TYPE_LIGHT)?.let { sm.registerListener(this, it, SensorManager.SENSOR_DELAY_NORMAL) } }
    }

    override fun onDetachedFromWindow() {
        posture?.stop(); posture = null
        getSystemService(SensorManager::class.java)?.unregisterListener(this)
        super.onDetachedFromWindow()
    }

    override fun onSensorChanged(e: SensorEvent) { clock.dim = Bedside.forLux(e.values.firstOrNull() ?: return).second }
    override fun onAccuracyChanged(s: Sensor?, a: Int) {}
}

object Bedside {
    /** Screen brightness and text dimming for the room's light: log-scaled, so a dark room gets a whisper. */
    fun forLux(lux: Float): Pair<Float, Float> {
        val t = (ln(1f + lux.coerceAtLeast(0f)) / ln(1f + 300f)).coerceIn(0f, 1f)
        return (0.01f + 0.24f * t) to (0.15f + 0.85f * t)
    }
}

/**
 * The line under the bedside time. Within a day of the alarm it is a quiet count, "7 h 40 until your
 * 07:00 alarm", so putting the phone down at night says how much sleep is left; further off, the day.
 */
fun nextCaption(c: Context): String {
    val n = Alarms.next(c) ?: return ""
    val now = Alarm.now()
    val time = "%02d:%02d".format(n.ring.hour, n.ring.minute)
    val m = java.time.Duration.between(now, n.ring).toMinutes().coerceAtLeast(0)
    return when {
        m < 1 -> "Your $time alarm"
        m < 60 -> "$m min until your $time alarm"
        m < 24 * 60 -> "${m / 60} h${if (m % 60 > 0) " ${m % 60}" else ""} until your $time alarm"
        else -> "Next alarm " + n.ring.dayOfWeek.name.take(3).lowercase().replaceFirstChar(Char::titlecase) + " $time"
    }
}
