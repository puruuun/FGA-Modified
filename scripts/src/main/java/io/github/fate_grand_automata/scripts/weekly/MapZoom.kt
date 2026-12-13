package io.github.fate_grand_automata.scripts.weekly

import kotlin.math.abs

/**
 * Issue #111: the full zoom-out is confirmed without a map image. After each pinch the scale between the frame before and the
 * frame after is measured (feature matches of the map motion crop). A map already at its smallest scale cannot shrink any
 * further, so the pinch leaves the scale at 1.0; two pinches in a row that do so confirm the zoom. A pinch that did not
 * register at all also reads 1.0, which is why one reading is never enough.
 */
object MapZoom {
    const val TOLERANCE = 0.02
    const val CONFIRMATIONS = 2
    const val MAX_PINCHES = 6

    /** A frame pair that shows a quest panel opening is not a zoom measurement: it counts as unmeasured. */
    fun reading(scale: Double?, panelOpened: Boolean): Double? = if (panelOpened) null else scale

    /**
     * The zoom a pinch can leave behind relative to the reference frame, for [sameMapAfterPanel]: zooming out never enlarges
     * (1.0 plus the same tolerance as [atMinimum]), and the lower end is the default fit range of MapLocalizer (0.35), which
     * covers the scale of one measured pinch (0.500 and 0.533 on the JP tablet). A reference two pinches old is out of range
     * (about 0.27), and such a path is stopped earlier by ensureMap.
     */
    val AFTER_PANEL_RANGE = 0.35..(1.0 + TOLERANCE)

    /** The frame after a pinch that opened a panel is the same map at a new zoom: a fit with one scale on both axes in [AFTER_PANEL_RANGE]. */
    fun sameMapAfterPanel(scaleX: Double?, scaleY: Double?): Boolean =
        scaleX != null && scaleY != null && scaleX in AFTER_PANEL_RANGE && scaleY in AFTER_PANEL_RANGE &&
            abs(scaleX / scaleY - 1) <= 0.05

    fun atMinimum(scale: Double?) = scale != null && scale.isFinite() && abs(scale - 1.0) <= TOLERANCE

    /** [history] holds the measured frame-to-frame scale of each pinch so far, null when it could not be measured. */
    fun confirmed(history: List<Double?>) =
        history.size >= CONFIRMATIONS && history.takeLast(CONFIRMATIONS).all(::atMinimum)
}
