package io.github.fate_grand_automata.scripts.modules

import io.github.lib_automata.ScriptAbortException

/** Skill screen has 3 slots, append screen 5. The loop is the same, only slots, coordinates and titles differ. */
enum class SkillLevelMode(val slots: Int) {
    Skill(3),
    Append(5),
}

/**
 * The two levels read from the confirm dialog (`Lv.current > Lv.next`). Null means not read; [currentUnread] and
 * [nextUnread] then say why (the engine's reason), and stay set when [inferMissing] fills that side.
 */
data class SkillLevelReading(
    val current: Int?,
    val next: Int?,
    val currentInferred: Boolean = false,
    val nextInferred: Boolean = false,
    val currentUnread: String? = null,
    val nextUnread: String? = null,
) {
    /** Fill only an unread side. Read zeroes and contradictory pairs must reach the existing guards unchanged. */
    fun inferMissing(): SkillLevelReading = when {
        current == null && next != null && next in 1..10 -> copy(current = next - 1, currentInferred = true)
        next == null && current != null && current in 1..9 -> copy(next = current + 1, nextInferred = true)
        else -> this
    }

    val currentText: String get() = "${current ?: "unread"}" + if (currentInferred) "(inferred)" else ""
    val nextText: String get() = "${next ?: "unread"}" + if (nextInferred) "(inferred)" else ""
    val dialogLevel: Int? get() = current?.takeIf { it in 1..9 && next == it + 1 }
    val dialogText: String get() = if (dialogLevel == null) {
        "unread"
    } else {
        currentText + if (nextInferred) "(next-inferred)" else ""
    }
}

enum class SkillLevelStep(val token: String) {
    Select("select"),
    Enhance("enhance"),
    Dialog("dialog"),
    Ocr("ocr"),
    Confirm("confirm"),
    Skip("skip"),
}

enum class SlotStop {
    /** Target 0. */
    Off,

    /** The slot is at the target level (read on the panel/dialog, or reached by the last confirmation). */
    Reached,

    /** Level 10: nothing left to enhance. */
    Max,

    /** No dialog opened and no reason could be told. */
    CannotEnhance,

    /** Locked append slot, never unlocked. */
    Locked,

    /** Neither source supplied a usable level, or the dialog showed or implied zero; [SlotResult.unread] is null only for a 0 read in the dialog. */
    Unreadable,

    /** The panel and enhancement dialog read different current levels. */
    PanelMismatch,

    /** The level did not go up by exactly one after a confirmed enhancement. */
    NoIncrease,

    /** The dialog was not an enhancement dialog. */
    UnexpectedDialog,

    /** The game did not return to the skill screen. */
    Stuck,

    /** Connection errors persisted after confirm. */
    ConnectionError,

    /** All three skills reached 10 and the game deselected the servant. */
    Deselected,
    Aborted,
    Error,
}

/**
 * [startLevel] is the first accepted level; [endLevel] the last known one (null when never read). [unread] is set when
 * the slot ended [SlotStop.Unreadable] because no read determined the level or because its 0 was inferred, not read:
 * what each read gave, the engine's reason for a read it refused.
 */
data class SlotResult(
    val slot: Int,
    val target: Int,
    val startLevel: Int?,
    val endLevel: Int?,
    val stop: SlotStop,
    val step: SkillLevelStep = SkillLevelStep.Select,
    val check: SkillLevelCheckReport? = null,
    val unread: String? = null,
)

/**
 * What the panel and the two dialog sides gave when no read determined a slot's level, or when the only 0 was inferred,
 * for the result and the log: each read's level, or why it has none (the engine's reason for a crop it refused, the
 * matcher's for an append panel), with the value [SkillLevelReading.inferMissing] put in its place (`Blank, inferred 0`).
 */
fun unreadLevels(panelLevel: Int?, evidence: PanelLevelEvidence?, reading: SkillLevelReading): String {
    val panel =
        panelLevel?.toString() ?: evidence?.reason?.removePrefix(SkillLevelPanelReader.REFUSED_PREFIX) ?: "unread"
    fun side(value: Int?, inferred: Boolean, unread: String?, text: String) = when {
        unread == null -> text
        inferred && value != null -> "$unread, inferred $value"
        else -> unread
    }
    val current = side(reading.current, reading.currentInferred, reading.currentUnread, reading.currentText)
    val next = side(reading.next, reading.nextInferred, reading.nextUnread, reading.nextText)
    return "panel: $panel; current: $current; next: $next"
}

/** Common progress exposed to the end-of-run dialog, including interrupted runs. */
interface SkillLevelRun {
    val results: List<SlotResult>
    val activeSlot: Int
    val activeStep: SkillLevelStep
}

/** Everything the loop needs from the game. The real one reads the screen and taps; tests fake it. */
interface SkillLevelPanel {
    /** Append only: the padlock on the slot icon. Always false for skills. */
    fun isLocked(slot: Int): Boolean

    /**
     * The slot icon shows the selection glow and no other slot does. False whenever the read is unsure, so the default
     * (never selected) keeps the tap.
     */
    fun isSelected(slot: Int): Boolean = false

    /** Taps the slot icon and lets the screen settle. */
    fun select(slot: Int)

    /** The bottom-right button reads "unlock". */
    fun unlockButtonVisible(): Boolean

    /** The bottom-right button reads "cannot enhance any more" (JP). */
    fun maxButtonVisible(): Boolean

    /** Confident selected-slot level, or null when the panel reader abstains. */
    fun readPanelLevel(slot: Int): Int?

    /** Diagnostics from the last panel read; fakes may omit them. */
    val panelLevelEvidence: PanelLevelEvidence? get() = null

    /** Taps the bottom-right button. Only ever called for a slot that passed every unlock guard. */
    fun pressEnhance()

    /** Waits up to 2 s for the confirm dialog. */
    fun awaitDialog(): Boolean

    /** The dialog is the enhancement dialog (title), not the unlock one. */
    fun dialogIsEnhance(): Boolean

    /** The notice of a temporarily joined servant shows its right-hand "execute" button (JP and KR). */
    fun noticeExecuteVisible(): Boolean

    /** Taps the notice's execute button and lets the screen settle. */
    fun pressNoticeExecute()
    fun readLevels(): SkillLevelReading
    fun confirm()

    /** Taps cancel and waits for the dialog to close. Returns false when it stayed open. */
    fun cancel(): Boolean

    /** Number of connection retries performed during the last [skipToScreen] call. */
    val lastSkipRetries: Int get() = 0

    /**
     * Taps through the animation and the result until the skill screen is back ([SkipResult.Back]), the game deselected
     * the servant ([SkipResult.Deselected], skill mode only), connection errors persisted ([SkipResult.ConnectionFailed]),
     * or 20 s passed ([SkipResult.Timeout]).
     */
    fun skipToScreen(onRetry: (Int) -> Unit = {}): SkipResult
}

enum class SkipResult { Back, Deselected, Timeout, ConnectionFailed }

/**
 * D-11 / D-14. Safety, in the order the checks run for every slot:
 * never tap unlock (padlock, panel lock evidence, button label, dialog level 0), never confirm without a trusted level, never confirm
 * when the level did not go up by one since the last confirmation, never confirm at or above the target.
 */
class SkillLevelFlow(private val panel: SkillLevelPanel, private val log: (String) -> Unit = {}) : SkillLevelRun {
    private val done = mutableListOf<SlotResult>()
    override val results: List<SlotResult> get() = done.toList()
    override var activeSlot = -1
        private set
    override var activeStep = SkillLevelStep.Select
        private set
    private var partial: SlotResult? = null

    private fun line(fields: String) = log("slot=${activeSlot + 1} step=${activeStep.token} $fields")
    private fun readings(
        panel: String,
        dialog: String = "unread",
        source: String = "panel",
        evidence: PanelLevelEvidence? = null,
    ) {
        line(
            "panel=$panel dialog=$dialog source=$source" +
                (evidence?.let { " score=${it.score} margin=${it.margin}" } ?: ""),
        )
    }
    private fun summary(result: SlotResult) = log(
        "summary slot=${result.slot + 1} step=${result.step.token} " +
            "target=${result.target} start=${result.startLevel ?: "-"} end=${result.endLevel ?: "-"} reason=${result.stop}",
    )

    fun runAll(targets: List<Int>): List<SlotResult> {
        for ((slot, target) in targets.withIndex()) {
            val result = try {
                runSlot(slot, target)
            } catch (e: Exception) {
                val reason = if (e is ScriptAbortException) SlotStop.Aborted else SlotStop.Error
                val stopped = checkNotNull(partial).copy(stop = reason, step = activeStep)
                done += stopped
                log(
                    "stop slot=${slot + 1} step=${activeStep.token} reason=$reason error=${e::class.simpleName}:${e.message?.replace(
                        "\n",
                        " ",
                    )}",
                )
                summary(stopped)
                throw e
            }
            done += result
            summary(result)
            if (result.stop == SlotStop.Stuck ||
                result.stop == SlotStop.ConnectionError ||
                result.stop == SlotStop.Deselected
            ) {
                break
            }
        }
        return results
    }

    fun runSlot(slot: Int, target: Int): SlotResult {
        activeSlot = slot
        activeStep = SkillLevelStep.Select
        var start: Int? = null
        var previous: Int? = null
        var known: Int? = null
        var unread: String? = null
        fun snapshot(stop: SlotStop) = SlotResult(slot, target, start, known, stop, activeStep, unread = unread)
        fun remember() {
            partial = snapshot(SlotStop.Error)
        }
        fun finish(stop: SlotStop): SlotResult {
            val result = snapshot(stop)
            log("stop slot=${slot + 1} step=${activeStep.token} reason=$stop")
            return result
        }
        fun reachedByLastConfirm() = known?.let { it >= target } == true
        remember()
        if (target <= 0) return finish(SlotStop.Off)
        var firstPass = true
        repeat(MAX_PASSES) {
            activeStep = SkillLevelStep.Select
            if (panel.isLocked(slot)) {
                readings("locked")
                return finish(SlotStop.Locked)
            }
            // The game keeps the slot selected after an enhancement; the first pass always taps, because nothing was
            // verified yet. A later pass skips the tap only when the glow is read (#504).
            if (!firstPass && panel.isSelected(slot)) {
                line("action=select-skip")
            } else {
                panel.select(slot)
                line("action=select")
            }
            firstPass = false
            activeStep = SkillLevelStep.Enhance
            val panelLevel = panel.readPanelLevel(slot)?.takeIf { it in 1..10 }
            val evidence = panel.panelLevelEvidence
            val panelText = panelLevel?.toString()
                ?: if (evidence?.locked == true) "locked" else "abstain:${evidence?.reason ?: "unread"}"
            if (panel.unlockButtonVisible() || evidence?.locked == true) {
                readings("locked", evidence = evidence)
                return finish(SlotStop.Locked)
            }
            if (panelLevel != null) {
                val stop = when {
                    panelLevel == 10 -> SlotStop.Max
                    panelLevel >= target -> SlotStop.Reached
                    previous != null && panelLevel != previous + 1 -> SlotStop.NoIncrease
                    else -> null
                }
                if (stop != null) {
                    readings(panelText, evidence = evidence)
                    if (start == null) start = panelLevel
                    known = panelLevel
                    return finish(stop)
                }
            }
            line("action=enhance-tap")
            panel.pressEnhance()
            activeStep = SkillLevelStep.Dialog
            val seen = panel.awaitDialog()
            line("seen=$seen")
            if (!seen) {
                readings(panelText, evidence = evidence)
                return finish(
                    when {
                        reachedByLastConfirm() -> SlotStop.Reached
                        panel.maxButtonVisible() -> SlotStop.Max
                        else -> SlotStop.CannotEnhance
                    },
                )
            }
            // A temporarily joined servant shows a notice first; like upstream AutoServantLevel, tap its execute button
            // whenever it is visible.
            while (!panel.dialogIsEnhance() && panel.noticeExecuteVisible()) {
                line("action=notice-execute")
                panel.pressNoticeExecute()
                val seenAgain = panel.awaitDialog()
                line("seen=$seenAgain")
                if (!seenAgain) {
                    readings(panelText, evidence = evidence)
                    return finish(
                        when {
                            reachedByLastConfirm() -> SlotStop.Reached
                            panel.maxButtonVisible() -> SlotStop.Max
                            else -> SlotStop.CannotEnhance
                        },
                    )
                }
            }
            if (!panel.dialogIsEnhance()) {
                readings(panelText, evidence = evidence)
                return finish(closeDialog(SlotStop.UnexpectedDialog))
            }
            activeStep = SkillLevelStep.Ocr
            val reading = panel.readLevels().inferMissing()
            line("current=${reading.currentText} next=${reading.nextText}")
            val dialogLevel = reading.dialogLevel
            val source = when {
                panelLevel != null && dialogLevel != null -> "both"
                dialogLevel != null -> "dialog"
                else -> "panel"
            }
            readings(panelText, reading.dialogText, source, evidence)
            // A visible zero remains an unlock guard even with a confident panel reading. A 0 inferred from a next of 1
            // (the current side refused) is reported with that side's reason, so the result tells it from a 0 read.
            if (reading.current == 0 || reading.next == 0) {
                if ((reading.current == 0 && reading.currentInferred) || (reading.next == 0 && reading.nextInferred)) {
                    unread = unreadLevels(panelLevel, evidence, reading)
                    line("unread $unread")
                }
                return finish(closeDialog(SlotStop.Unreadable))
            }
            if (panelLevel != null && dialogLevel != null && panelLevel != dialogLevel) {
                return finish(closeDialog(SlotStop.PanelMismatch))
            }
            // No read determined the level (each one refused by the engine or contradicting the others): this slot is
            // not enhanced on a guess. The dialog is cancelled and the run goes on with the next slot.
            val current = dialogLevel ?: panelLevel?.takeIf { it in 1..9 } ?: run {
                unread = unreadLevels(panelLevel, evidence, reading)
                line("unread $unread")
                return finish(closeDialog(SlotStop.Unreadable))
            }
            if (start == null) start = current
            known = current
            remember()
            if (previous != null && current != previous + 1) return finish(closeDialog(SlotStop.NoIncrease))
            if (current >= target) return finish(closeDialog(SlotStop.Reached))
            activeStep = SkillLevelStep.Confirm
            line("action=confirm")
            panel.confirm()
            previous = current
            known = current + 1
            remember()
            activeStep = SkillLevelStep.Skip
            val back = panel.skipToScreen { line("retry=$it") }
            line(
                "return=" + when (back) {
                    SkipResult.Back -> "true"
                    SkipResult.Timeout -> "false"
                    SkipResult.Deselected -> "deselected"
                    SkipResult.ConnectionFailed -> "connection-error"
                } + " retries=${panel.lastSkipRetries}",
            )
            if (back == SkipResult.Timeout) return finish(SlotStop.Stuck)
            if (back == SkipResult.ConnectionFailed) return finish(SlotStop.ConnectionError)
            if (back == SkipResult.Deselected) return finish(SlotStop.Deselected)
        }
        return finish(SlotStop.CannotEnhance)
    }

    /** Preserve the cause step after a successful cancellation; a failed cancellation is a confirm-step failure. */
    private fun closeDialog(stop: SlotStop): SlotStop {
        val cause = activeStep
        activeStep = SkillLevelStep.Confirm
        line("action=cancel")
        val closed = panel.cancel()
        line("cancelClosed=$closed")
        if (closed) activeStep = cause
        return if (closed) stop else SlotStop.Stuck
    }

    companion object {
        const val MAX_PASSES = 11
    }
}
