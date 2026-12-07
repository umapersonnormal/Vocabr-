package com.vokanta.app.ui

/** Shared horizontal/vertical view state for the piano roll and the expression lane. */
class Viewport {
    var tickPerPx = 4f
    var scrollTick = 0f
    var keyH = 40f
    var scrollY = 0f
    val listeners = ArrayList<() -> Unit>()
    fun changed() = listeners.forEach { it() }

    companion object {
        const val MIN_TONE = 24   // C1
        const val MAX_TONE = 107  // B7
    }
}
