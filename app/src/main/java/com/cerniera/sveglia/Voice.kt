package com.cerniera.sveglia

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.PowerManager
import com.cerniera.kit.Crash

/**
 * What an alarm or a timer is heard through (25 Dec 2026). It is given the sounds in order of
 * preference and plays the first that will: a phone sound that has since been deleted, or can't be
 * reached before the phone is unlocked, gives way to Sveglia's own rather than to silence. It keeps
 * the phone awake while it sounds, and music that was playing pauses for it and comes back.
 */
class Voice(private val c: Context, private val what: String) {
    private var player: MediaPlayer? = null
    private var left: List<Uri> = emptyList()
    private var level = 0f
    private val audio = c.getSystemService(AudioManager::class.java)
    private val how = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ALARM).setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build()
    private val focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT).setAudioAttributes(how).setOnAudioFocusChangeListener { }.build()

    val sounding get() = player != null

    /** Plays the first of [sounds] that will, round and round, from [volume]. */
    fun play(sounds: List<Uri?>, volume: Float) {
        stop()
        left = sounds.filterNotNull().distinct(); level = volume
        runCatching { audio?.requestAudioFocus(focus) }
        next()
    }

    private fun next() {
        while (player == null && left.isNotEmpty()) {
            val u = left.first(); left = left.drop(1)
            val p = MediaPlayer()
            runCatching {
                p.setAudioAttributes(how)
                p.setWakeMode(c, PowerManager.PARTIAL_WAKE_LOCK)
                p.setDataSource(c, u); p.isLooping = true; p.setVolume(level, level)
                // A sound that fails part way hands over to the next one
                p.setOnErrorListener { bad, _, _ -> if (player === bad) { runCatching { bad.release() }; player = null; next() }; true }
                p.prepare(); p.start()
                player = p
            }.onFailure { runCatching { p.release() }; android.util.Log.w("Sveglia", "$what: $u wouldn't play", it); if (left.isEmpty()) Crash.save(c, "Sveglia", what, it) }
        }
    }

    fun volume(v: Float) { level = v; runCatching { player?.setVolume(v, v) } }

    fun stop() {
        left = emptyList()
        runCatching { player?.stop() }; runCatching { player?.release() }; player = null
        runCatching { audio?.abandonAudioFocusRequest(focus) }
    }
}
