package io.github.fate_grand_automata.scripts.weekly

/** D-33: what to do after a spot tap that showed no panel in time. */
enum class Retap {
    /** The panel opened late: go on without another tap. */
    Opened,

    /** Still the map (the 터미널 button, or the unmoved view of the map as it was before the tap): tap the same point once more. */
    Tap,

    /** Neither: the first tap may have shown a stuck screen. No tap, and the map reference is not replaced by that screen. */
    GiveUp;

    companion object {
        fun decide(screen: RouteScreen, onMap: Boolean): Retap = when {
            screen == RouteScreen.List -> Opened
            onMap -> Tap
            else -> GiveUp
        }
    }
}

/** D-38: bounded retries followed by one screen-driven recovery. */
object WeeklyPanelClose {
    fun run(tap: () -> Boolean, waitMap: () -> Boolean, diagnostic: () -> Unit, recover: () -> Boolean): Boolean {
        repeat(3) {
            if (tap() && waitMap()) return true
        }
        diagnostic()
        return recover()
    }
}
