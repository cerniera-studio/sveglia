package com.cerniera.sveglia

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle
import com.cerniera.kit.Crash
import com.cerniera.kit.Kit
import com.cerniera.kit.Screen
import com.cerniera.kit.px
import com.cerniera.kit.text

/**
 * What Sveglia does with sleep (3 Dec 2026). Health Connect opens this page from its permission
 * dialog and its app settings, and won't ask for the permission at all unless an app has one.
 */
class SleepPrivacyActivity : Activity() {
    override fun onCreate(saved: Bundle?) {
        super.onCreate(saved)
        if (Crash.show(this, "Sveglia")) { reporting = true; return }
        Kit.follow(this)
        render()
    }

    override fun onConfigurationChanged(c: Configuration) { super.onConfigurationChanged(c); Kit.follow(this); if (!reporting) render() }
    private var reporting = false

    private fun render() {
        window.statusBarColor = Kit.GROUND; window.navigationBarColor = Kit.GROUND; Legible.bars(this, Kit.dark)
        val s = Screen(this, "Sleep", "Sveglia · Health Connect")
        // Open, not folded: this page is only the explanation
        listOf(
            "What it reads" to "Your sleep sessions: when you went to bed, when you woke, and the stages in between (light, deep, REM and awake). Nothing else from Health Connect, and it never writes anything.",
            "Why" to "So that once you stop the alarm, Mattina can show last night under the time: how long you slept, from when to when, and how much of it was deep sleep.",
            "Where it goes" to "Nowhere. Sleep is read on the phone, only while Mattina or Sveglia's settings are open, and is not sent or kept anywhere.",
            "Turning it off" to "Switch off \"Last night's sleep\" in Sveglia's Morning settings, or remove Sveglia's access in Health Connect.",
        ).forEachIndexed { i, (name, words) ->
            s.add(text(name, 17f, Kit.INK, 500), px(if (i == 0) 26 else 22))
            s.add(text(words, 14.5f, Kit.MUTED, 400), px(4))
        }
        setContentView(s.root)
    }
}
