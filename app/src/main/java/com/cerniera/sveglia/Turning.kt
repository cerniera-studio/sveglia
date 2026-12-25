package com.cerniera.sveglia

import android.view.accessibility.AccessibilityNodeInfo

/**
 * The time drums for someone who can't see them (25 Dec 2026): TalkBack's menu offers each drum one
 * step on and one step back, and says the new time after each.
 */
object Turning {
    private val ON = intArrayOf(R.id.drum_one_on, R.id.drum_two_on, R.id.drum_three_on)
    private val BACK = intArrayOf(R.id.drum_one_back, R.id.drum_two_back, R.id.drum_three_back)

    fun offer(n: AccessibilityNodeInfo, drums: List<String>) = drums.forEachIndexed { i, name ->
        n.addAction(AccessibilityNodeInfo.AccessibilityAction(ON[i], "$name, one more"))
        n.addAction(AccessibilityNodeInfo.AccessibilityAction(BACK[i], "$name, one less"))
    }

    /** Which drum and which way, or null when it is some other action. */
    fun asked(action: Int): Pair<Int, Int>? = ON.indexOf(action).takeIf { it >= 0 }?.let { it to 1 } ?: BACK.indexOf(action).takeIf { it >= 0 }?.let { it to -1 }
}
