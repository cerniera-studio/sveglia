package com.cerniera.sveglia

import android.content.Context
import android.content.SharedPreferences
import android.os.UserManager

/**
 * Where the alarms are kept (25 Dec 2026). A phone that restarts itself in the night, as one does for
 * an update, holds everything ordinary sealed until it is first unlocked; an alarm kept there could
 * not be read, and the morning's would never ring. So what an alarm needs lives in the small store
 * Android leaves readable before that first unlock. What was kept in the old place is moved across
 * once, and if it can't be moved it is read from where it is: an alarm is never lost to the move.
 */
object Kept {
    private val moved = mutableSetOf<String>()
    @Volatile private var store: Context? = null

    /** The phone has been unlocked since it started. */
    fun unlocked(c: Context) = c.getSystemService(UserManager::class.java)?.isUserUnlocked != false

    private fun safe(app: Context) = store ?: app.createDeviceProtectedStorageContext().also { store = it }

    /** What must be readable before the first unlock: the alarms, the timers and how they are shown. */
    fun prefs(c: Context, name: String): SharedPreferences {
        val app = c.applicationContext ?: c
        val safe = safe(app)
        synchronized(moved) {
            if (name !in moved && unlocked(app)) {
                if (runCatching { safe.moveSharedPreferencesFrom(app, name) }.getOrDefault(false)) moved += name
                else return app.getSharedPreferences(name, Context.MODE_PRIVATE)
            }
        }
        return safe.getSharedPreferences(name, Context.MODE_PRIVATE)
    }

    /** What stays sealed until the phone is unlocked: where you are, and the morning's forecast. Empty until then. */
    fun sealed(c: Context, name: String): SharedPreferences {
        val app = c.applicationContext ?: c
        return if (unlocked(app)) app.getSharedPreferences(name, Context.MODE_PRIVATE) else safe(app).getSharedPreferences("before_unlock_$name", Context.MODE_PRIVATE)
    }
}
