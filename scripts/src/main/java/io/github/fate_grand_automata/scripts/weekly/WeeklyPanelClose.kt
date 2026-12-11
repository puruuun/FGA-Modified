package io.github.fate_grand_automata.scripts.weekly

/** D-33: what to do after a spot tap that showed no panel in time. */
enum class Retap {
    /** The panel opened late: go on without another tap. */
    Opened,

    /** Still the map (the 터미널 button, or the unmoved view of the map as it was before the tap): tap the same point once more. */
    Tap,

    /** Neither: the first tap may have shown a stuck screen. No tap, and the map reference is not replaced by that screen. */
    GiveUp,

    ;

    companion object {
        fun decide(screen: RouteScreen, onMap: Boolean): Retap = when {
            screen == RouteScreen.List -> Opened
            onMap -> Tap
            else -> GiveUp
        }

        /**
         * Issue #844: the screen and the map evidence of one capture. A panel that finishes opening between two captures
         * would otherwise read as [GiveUp] with no tap, and the panel would stay open. [mapEvidence] gets the screen it
         * must judge and must read the same frame as [frame].
         */
        fun decideInFrame(frame: () -> RouteScreen, mapEvidence: (RouteScreen) -> Boolean): Retap {
            val screen = frame()
            return decide(screen, mapEvidence(screen))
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

/** Issue #844: a route that gives up on a quest leaves no quest panel open. */
object WeeklyLatePanel {
    /** Closes a quest panel that is on the screen; taps only when [screen] is the list, as everywhere else. */
    fun leave(screen: () -> RouteScreen, close: () -> Unit): Boolean {
        if (screen() != RouteScreen.List) return false
        close()
        return true
    }

    /**
     * Where the list screen may also be the chapter list (leaving the map): only the quest panel's emblems tell a panel
     * from it, and the close button of the chapter list leaves to the home screen.
     */
    fun leaveShown(screen: () -> RouteScreen, emblems: () -> Boolean, close: () -> Unit): Boolean =
        leave({ if (screen() == RouteScreen.List && emblems()) RouteScreen.List else RouteScreen.Unknown }, close)

    /**
     * Issue #844: the one rule for every place that needs the map. Map evidence first; when there is none and the screen is
     * a quest panel (the list screen, closed by its own close button), close it and ask for the evidence again. No tap
     * that assumes the map is made without it, and a screen that is not the list is never tapped.
     */
    fun mapOrClosePanel(onMap: () -> Boolean, closePanelShown: () -> Boolean): Boolean =
        onMap() || (closePanelShown() && onMap())
}
