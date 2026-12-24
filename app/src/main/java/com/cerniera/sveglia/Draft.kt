package com.cerniera.sveglia

import android.app.Activity
import android.content.res.Configuration
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.WindowInsets
import android.widget.EditText
import android.widget.ScrollView
import com.cerniera.kit.Sheet
import kotlin.math.abs

/**
 * An alarm being added or edited, exactly as far as it has got (24 Dec 2026). The sheet writes every
 * change here as it is made, so when the page is drawn again (a fold, a turn, a new light) or Android
 * clears Sveglia from memory, the sheet comes back with nothing lost.
 */
class Draft(val start: Alarm, val isNew: Boolean) {
    var hour = start.hour
    var minute = start.minute
    val days = start.days.toMutableSet()
    var dawn = start.dawn
    var sound = start.sound
    /** "From the phone" was tapped, though its picker may not have answered yet. */
    var fromPhone = false
    var label = start.label
    val place = Place()

    /** The alarm as Save would keep it. A day's exemption outlives a new sound or label, but not a new time or days. */
    fun alarm() = Alarm(start.id, hour, minute, days.toSet(), label.trim(), dawn, true, sound,
        start.deroga?.takeIf { hour == start.hour && minute == start.minute && days.toSet() == start.days })

    fun save() = Bundle().apply {
        putInt("id", start.id); putBoolean("new", isNew); putInt("h", hour); putInt("m", minute)
        putIntArray("days", days.toIntArray()); putInt("dawn", dawn); putString("sound", sound)
        putBoolean("phone", fromPhone); putString("label", label); place.save(this)
    }

    companion object {
        /** The draft in [b], or null when the alarm it was editing has gone. */
        fun from(a: Activity, b: Bundle): Draft? {
            val new = b.getBoolean("new")
            val start = if (new) blank(a, b.getInt("id")) else Alarms.get(a, b.getInt("id")) ?: return null
            return Draft(start, new).apply {
                hour = b.getInt("h"); minute = b.getInt("m")
                days.clear(); b.getIntArray("days")?.let { days.addAll(it.toList()) }
                dawn = b.getInt("dawn"); sound = b.getString("sound"); fromPhone = b.getBoolean("phone")
                label = b.getString("label") ?: ""; place.read(b)
            }
        }

        fun blank(a: Activity, id: Int = Alarms.newId(a)) = Alarm(id, 7, 0, setOf(1, 2, 3, 4, 5), sound = Sounds.default(a))
    }
}

/** A timer being added in Cronografo, kept the same way. */
class TimerDraft(var length: Long) {
    var label = ""
    val place = Place()
    fun save() = Bundle().apply { putLong("len", length); putString("label", label); place.save(this) }

    companion object {
        fun from(b: Bundle) = TimerDraft(b.getLong("len")).apply { label = b.getString("label") ?: ""; place.read(b) }
    }
}

/** Where the hand was in a sheet: how far down it had scrolled, and whether the label was being typed. */
class Place {
    private var scroll = 0
    private var typing = false
    private var keys = false

    fun note(a: Activity, sheet: Sheet) {
        scroll = (sheet.body.parent as? ScrollView)?.scrollY ?: 0
        typing = a.currentFocus is EditText
        keys = typing && a.window.decorView.rootWindowInsets?.isVisible(WindowInsets.Type.ime()) == true
    }

    /** Puts [sheet] back there, with the cursor at the end of [label] and the keyboard up if it was. */
    fun restore(a: Activity, sheet: Sheet, label: EditText) {
        if (scroll == 0 && !typing) return
        sheet.body.post {
            (sheet.body.parent as? ScrollView)?.scrollTo(0, scroll)
            if (typing) {
                label.requestFocus(); label.setSelection(label.text.length)
                if (keys) label.post { a.window.insetsController?.show(WindowInsets.Type.ime()) }
            }
        }
    }

    fun save(b: Bundle) { b.putInt("scroll", scroll); b.putBoolean("typing", typing); b.putBoolean("keys", keys) }
    fun read(b: Bundle) { scroll = b.getInt("scroll"); typing = b.getBoolean("typing"); keys = b.getBoolean("keys") }
}

/** Tells [f] the words after every change. */
fun EditText.onWords(f: (String) -> Unit) = addTextChangedListener(object : TextWatcher {
    override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
    override fun afterTextChanged(s: Editable?) = f(s?.toString() ?: "")
})

/**
 * Whether only the system's taskbar came or went between [was] and [now]. It trims a few dp of height,
 * which the views follow by themselves; drawing the page again would take an open sheet from under the
 * finger. Orientation isn't asked: the main screen upright is so nearly square that a taskbar alone
 * turns it "landscape", while a real turn changes the width.
 */
fun sameWindow(was: Configuration?, now: Configuration) = was != null && was.screenWidthDp == now.screenWidthDp &&
    was.densityDpi == now.densityDpi && was.fontScale == now.fontScale && was.uiMode == now.uiMode &&
    abs(was.screenHeightDp - now.screenHeightDp) <= 100
