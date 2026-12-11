package io.github.fate_grand_automata.scripts.weekly

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.locations.WeeklyRouteLocations
import io.github.fate_grand_automata.scripts.prefs.FeatureTuning

/** Upstream end templates, with a threshold measured independently for the weekly list. */
object ListScrollbar {
    // Rail-sized windows (beta.6, #90): end minimum .817; non-end maximum .381. Midpoint, >=.21 margin.
    const val SIMILARITY = 0.60
    data class State(
        val top: Boolean,
        val bottom: Boolean,
        val topScore: Double? = null,
        val bottomScore: Double? = null,
    )
    fun read(top: Double?, bottom: Double?, tuning: FeatureTuning = FeatureTuning()) = State(
        top != null && top >= tuning.similarity(SIMILARITY),
        bottom != null && bottom >= tuning.similarity(SIMILARITY),
        top,
        bottom,
    )

    fun read(api: IFgoAutomataApi, loc: WeeklyRouteLocations, tuning: FeatureTuning = FeatureTuning()): State =
        with(api) {
            useSameSnapIn {
                read(
                    loc.topScrollbarRegion.find(images[Images.SupportScrollBarTop], 0.01)?.score,
                    loc.bottomScrollbarRegion.find(images[Images.SupportScrollBarBottom], 0.01)?.score,
                    tuning,
                )
            }
        }
}

data class ListScanFrame<T>(
    val valid: Boolean,
    val match: T?,
    val scrollbar: ListScrollbar.State,
    val signature: ListSignature? = null,
)

/** Grayscale pixels of the daily list's panel column (listMotionArea), kept only to tell whether a scroll moved the list. */
class ListSignature(val width: Int, val height: Int, val gray: ByteArray)

/**
 * Whether two captures of the panel column show the same content: the end signal for a list whose bottom template is
 * not matched. The share of sampled pixels (every second row and column) that differ by more than [LEVEL] levels is
 * measured on owner KR daily-list captures in the narrowed area (docs/qa/weekly-vault-scan.md): a list shifted by
 * 1 px at 720p (2 px at 1440p) scores 0.07-0.23, by 2 px 0.14-0.33, by a real step (280-305 px) 0.77-0.90, and the
 * same frame with every pixel jittered by +-3 levels 0.0. [UNMOVED_BELOW] is 3.7 times under the smallest 1 px shift.
 * The area leaves out what moves on a still list (art, hologram, mission board: 0.03-0.07 between two captures, which
 * the earlier wider area included). No pair of real captures of one still list was available, so a device must confirm
 * that the rest noise of the panel column stays under it.
 */
object ListMotion {
    const val LEVEL = 16
    const val UNMOVED_BELOW = 0.02

    fun changedShare(a: ListSignature, b: ListSignature): Double? {
        if (a.width != b.width || a.height != b.height || a.gray.size != a.width * a.height ||
            b.gray.size != a.gray.size
        ) {
            return null
        }
        var sampled = 0
        var changed = 0
        for (y in 0 until a.height step 2) {
            for (x in 0 until a.width step 2) {
                val i = y * a.width + x
                sampled++
                if (kotlin.math.abs((a.gray[i].toInt() and 255) - (b.gray[i].toInt() and 255)) > LEVEL) changed++
            }
        }
        return if (sampled == 0) null else changed.toDouble() / sampled
    }

    /** Unknown (missing or differently sized signatures) counts as moved: an end is never claimed without evidence. */
    fun unmoved(a: ListSignature?, b: ListSignature?): Boolean {
        if (a == null || b == null) return false
        val share = changedShare(a, b) ?: return false
        return share < UNMOVED_BELOW
    }
}

/** Search lower content first, then upper; only template ends, screen departure and the cap stop scanning. */
object WeeklyListScan {
    fun atEnd(state: ListScrollbar.State, direction: ListSearchDirection) =
        if (direction == ListSearchDirection.Down) state.bottom else state.top

    fun <T> run(
        maxScrolls: Int,
        capture: () -> ListScanFrame<T>,
        scroll: (ListSearchDirection, Int) -> Unit,
        onEnd: (ListSearchDirection) -> Unit = {},
        log: (String) -> Unit = {},
    ): T? {
        var frame = capture()
        log("scroll frame scrollbar=${frame.scrollbar}")
        if (!frame.valid) return null
        frame.match?.let { return it }
        val reached = ListSearchDirection.entries.filter { atEnd(frame.scrollbar, it) }.toMutableSet()
        for (direction in ListSearchDirection.entries) {
            if (direction in reached) {
                log("scroll skip direction=$direction reason=scrollbar-end scrollbar=${frame.scrollbar}")
                onEnd(direction)
                continue
            }
            log("scroll direction=$direction reason=search scrollbar=${frame.scrollbar}")
            for (index in 1..maxScrolls) {
                scroll(direction, index)
                frame = capture()
                log("scroll direction=$direction count=$index scrollbar=${frame.scrollbar}")
                if (!frame.valid) return null
                frame.match?.let { return it }
                val reason = when {
                    atEnd(frame.scrollbar, direction) -> "scrollbar-end"
                    index == maxScrolls -> "safety-cap"
                    else -> null
                }
                if (reason != null) {
                    if (reason == "scrollbar-end") reached += direction
                    log("scroll end direction=$direction reason=$reason; next-direction")
                    break
                }
            }
            onEnd(direction)
        }
        return null
    }

    /** Why [runToEnd] stopped; the names are written to map.log. */
    enum class EndReason(val label: String) {
        Found("found"),
        ScrollbarBottom("scrollbar-bottom"),
        UnmovedList("unmoved-list"),
        LeftList("left-list"),
        TopNotConfirmed("top-not-confirmed"),
    }

    /** [downScrolls] counts the scrolls toward the bottom, [upScrolls] those spent first reaching the top. */
    data class ToEnd<T>(
        val match: T?,
        val end: EndReason,
        val downScrolls: Int,
        val upScrolls: Int,
        val scrollbar: ListScrollbar.State,
    )

    /** An unmoved list is believed only after this many scrolls in a row left it unchanged: one dropped swipe is no end. */
    const val UNMOVED_CONFIRMATIONS = 2

    /**
     * The treasure vault scan (owner, 2026-12-04): no scroll count cap. It goes down until the scrollbar shows the
     * bottom or the list stops moving, and the end without a match is the failure. The route must take the topmost
     * yellow panel, so nothing is accepted unless the scrollbar's top template was seen on a frame of this scan, the
     * first frame or the last frame of the upward phase. When the first frame is not at the top, the scan goes up
     * first and accepts nothing seen on the way. The upward phase also stops after [UNMOVED_CONFIRMATIONS] unmoved
     * scrolls so that it never scrolls forever; then the top is not confirmed and the scan ends as
     * [EndReason.TopNotConfirmed] (not found): two dropped swipes in the middle of the list must not pass for the top,
     * or a lower, dearer vault panel could be tapped. A screen whose top template never matches therefore leaves the
     * vault unfound, which is the safe side; the 2026-12-04 KR log shows the template matching at the start.
     * Down only afterwards: the vault is at the bottom of the list. In the downward phase an unmoved list only ends
     * the search. A user stop ends the scan from inside [scroll], whose swipe and wait throw it.
     */
    fun <T> runToEnd(
        capture: () -> ListScanFrame<T>,
        scroll: (ListSearchDirection, Int) -> Unit,
        log: (String) -> Unit = {},
    ): ToEnd<T> {
        var frame = capture()
        log("scroll frame scrollbar=${frame.scrollbar}")
        var up = 0
        var down = 0
        fun end(match: T?, reason: EndReason) = ToEnd(match, reason, down, up, frame.scrollbar)
        if (!frame.valid) return end(null, EndReason.LeftList)
        if (!frame.scrollbar.top) {
            var unmoved = 0
            while (true) {
                val before = frame
                scroll(ListSearchDirection.Up, ++up)
                frame = capture()
                log("scroll direction=Up count=$up scrollbar=${frame.scrollbar}")
                if (!frame.valid) return end(null, EndReason.LeftList)
                if (frame.scrollbar.top) break
                unmoved = if (ListMotion.unmoved(before.signature, frame.signature)) unmoved + 1 else 0
                if (unmoved >= UNMOVED_CONFIRMATIONS) break
            }
            if (!frame.scrollbar.top) return end(null, EndReason.TopNotConfirmed)
        }
        frame.match?.let { return end(it, EndReason.Found) }
        if (frame.scrollbar.bottom) return end(null, EndReason.ScrollbarBottom)
        var unmoved = 0
        while (true) {
            val before = frame
            scroll(ListSearchDirection.Down, ++down)
            frame = capture()
            log("scroll direction=Down count=$down scrollbar=${frame.scrollbar}")
            if (!frame.valid) return end(null, EndReason.LeftList)
            frame.match?.let { return end(it, EndReason.Found) }
            if (frame.scrollbar.bottom) return end(null, EndReason.ScrollbarBottom)
            unmoved = if (ListMotion.unmoved(before.signature, frame.signature)) unmoved + 1 else 0
            if (unmoved >= UNMOVED_CONFIRMATIONS) return end(null, EndReason.UnmovedList)
        }
    }
}
