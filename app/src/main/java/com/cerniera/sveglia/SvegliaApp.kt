package com.cerniera.sveglia

import android.app.Application
import com.cerniera.kit.Crash

class SvegliaApp : Application() {
    override fun onCreate() {
        super.onCreate()
        Crash.install(this, "Sveglia")
        // By day the champagne and the grey are deep enough for small print
        com.cerniera.kit.Kit.deepDay = true
        Daylight.load(this)
    }
}
