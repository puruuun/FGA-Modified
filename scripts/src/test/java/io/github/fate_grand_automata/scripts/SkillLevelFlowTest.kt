package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.modules.EngineSkillUnknownReason
import io.github.fate_grand_automata.scripts.modules.PanelLevelEvidence
import io.github.fate_grand_automata.scripts.modules.SkillLevelCrop
import io.github.fate_grand_automata.scripts.modules.SkillLevelDigits
import io.github.fate_grand_automata.scripts.modules.SkillLevelFlow
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.fate_grand_automata.scripts.modules.SkillLevelPanel
import io.github.fate_grand_automata.scripts.modules.SkillLevelPanelReader
import io.github.fate_grand_automata.scripts.modules.SkillLevelReading
import io.github.fate_grand_automata.scripts.modules.SkillLevelStep
import io.github.fate_grand_automata.scripts.modules.SkipResult
import io.github.fate_grand_automata.scripts.modules.SlotResult
import io.github.fate_grand_automata.scripts.modules.SlotStop
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class FakePanel(
    val levels: MutableList<Int>,
    private val locked: Set<Int> = emptySet(),
    private val iconLockVisible: Set<Int> = emptySet(),
    private val unlockLabel: Set<Int> = emptySet(),
    private val maxLabel: Boolean = false,
    private val confirmWorks: Boolean = true,
    private val dialogOpens: Boolean = true,
    private val enhanceTitle: Boolean = true,
    private val skipReturns: Boolean = true,
    private val skipConnectionFailed: Boolean = false,
    private val skipRetries: Int = 0,
    private val keepsSelection: Boolean = false,
    private val skipDeselectsAtTen: Boolean = false,
    private val cancelCloses: Boolean = true,
    private val notice: Boolean = false,
    private val executeMatches: Boolean = true,
    private val executeOpensNothing: Boolean = false,
    private val noticeTaps: Int = 1,
    private val panelRead: (trueLevel: Int) -> Int? = { null },
    private val panelEvidence: (() -> PanelLevelEvidence)? = null,
    private val read: (trueLevel: Int) -> SkillLevelReading = { SkillLevelReading(it, it + 1) },
) : SkillLevelPanel {
    var selected = -1
    var dialogOpen = false
    var confirms = 0
    var cancels = 0
    var panelReads = 0
    var enhances = 0
    var unlockPressed = false
    var executes = 0
    var noticeShowing = false
    private var noticeTapsDone = 0
    val peak = levels.toMutableList()

    override fun isLocked(slot: Int) = slot in iconLockVisible
    val selectedSlots = mutableListOf<Int>()
    val selectionChecks = mutableListOf<Int>()
    override fun isSelected(slot: Int): Boolean {
        selectionChecks += slot
        return keepsSelection && selected == slot
    }
    override fun select(slot: Int) {
        selected = slot
        selectedSlots += slot
    }
    override fun unlockButtonVisible() = selected in unlockLabel || selected in locked
    override fun maxButtonVisible() = maxLabel
    override var panelLevelEvidence: PanelLevelEvidence? = null
        private set
    override fun readPanelLevel(slot: Int): Int? {
        check(slot == selected)
        panelReads++
        panelEvidence?.let { read -> return read().also { panelLevelEvidence = it }.level }
        return panelRead(levels[slot])
    }
    override fun pressEnhance() {
        enhances++
        if (selected in locked) {
            unlockPressed = true
        } else if (levels[selected] < 10 && dialogOpens) {
            dialogOpen = true
            noticeShowing = notice
            noticeTapsDone = 0
        }
    }
    override fun awaitDialog() = dialogOpen
    override fun dialogIsEnhance() = enhanceTitle && !noticeShowing
    override fun noticeExecuteVisible() = noticeShowing && executeMatches
    override fun pressNoticeExecute() {
        executes++
        when {
            executeOpensNothing -> {
                dialogOpen = false
                noticeShowing = false
            }

            ++noticeTapsDone >= noticeTaps -> noticeShowing = false
        }
    }
    override fun readLevels() = read(levels[selected])
    override fun confirm() {
        check(dialogOpen)
        confirms++
        dialogOpen = false
        if (confirmWorks) {
            levels[selected]++
            peak[selected] = maxOf(peak[selected], levels[selected])
        }
    }
    override fun cancel(): Boolean {
        cancels++
        if (cancelCloses) dialogOpen = false
        return !dialogOpen
    }
    override var lastSkipRetries: Int = 0
        private set
    override fun skipToScreen(onRetry: (Int) -> Unit): SkipResult {
        lastSkipRetries = skipRetries
        repeat(skipRetries) { onRetry(it + 1) }
        return when {
            skipConnectionFailed -> SkipResult.ConnectionFailed
            !skipReturns -> SkipResult.Timeout
            skipDeselectsAtTen && levels.all { it == 10 } -> SkipResult.Deselected
            else -> SkipResult.Back
        }
    }
}

class SkillLevelFlowTest {
    private fun run(panel: FakePanel, vararg targets: Int): List<SlotResult> =
        SkillLevelFlow(panel).runAll(targets.toList())

    @Test fun `unlocked slot reads panel before unlock guard and waits for dialog before max check`() {
        val base = FakePanel(mutableListOf(3), dialogOpens = false)
        val actions = mutableListOf<String>()
        val panel = object : SkillLevelPanel by base {
            override fun isLocked(slot: Int): Boolean {
                actions += "padlock"
                return base.isLocked(slot)
            }
            override fun select(slot: Int) {
                actions += "select"
                base.select(slot)
            }
            override fun readPanelLevel(slot: Int): Int? {
                actions += "panel"
                return base.readPanelLevel(slot)
            }
            override fun unlockButtonVisible(): Boolean {
                actions += "unlock"
                return base.unlockButtonVisible()
            }
            override fun pressEnhance() {
                actions += "enhance"
                base.pressEnhance()
            }
            override fun awaitDialog(): Boolean {
                actions += "dialog"
                return base.awaitDialog()
            }
            override fun maxButtonVisible(): Boolean {
                actions += "max"
                return base.maxButtonVisible()
            }
        }
        assertEquals(SlotStop.CannotEnhance, SkillLevelFlow(panel).runSlot(0, 8).stop)
        assertEquals(listOf("padlock", "select", "panel", "unlock", "enhance", "dialog", "max"), actions)
        assertEquals(0, base.confirms)
    }

    @Test fun `temporary servant notice is passed once and the enhancement then confirms`() {
        val logs = mutableListOf<String>()
        val panel = FakePanel(mutableListOf(3), notice = true)
        val result = SkillLevelFlow(panel, logs::add).runAll(listOf(4)).single()
        assertEquals(SlotResult(0, 4, 3, 4, SlotStop.Reached, SkillLevelStep.Ocr), result)
        assertEquals(2, panel.executes)
        assertEquals(1, panel.confirms)
        assertEquals(1, panel.cancels)
        assertEquals(4, panel.levels[0])
        assertTrue(logs.any { "action=notice-execute" in it })
    }

    @Test fun `notice without an execute match cancels as unexpected dialog and never taps execute`() {
        val panel = FakePanel(mutableListOf(3), notice = true, executeMatches = false)
        val result = run(panel, 8).single()
        assertEquals(SlotStop.UnexpectedDialog, result.stop)
        assertEquals(0, panel.executes)
        assertEquals(1, panel.cancels)
        assertEquals(0, panel.confirms)
    }

    @Test fun `execute that opens nothing ends like the not seen branch`() {
        val panel = FakePanel(mutableListOf(3), notice = true, executeOpensNothing = true)
        val result = run(panel, 8).single()
        assertEquals(SlotStop.CannotEnhance, result.stop)
        assertEquals(1, panel.executes)
        assertEquals(0, panel.confirms)
        assertEquals(0, panel.cancels)
    }

    @Test fun `notice shown again after execute is passed again before the enhancement dialog`() {
        val panel = FakePanel(mutableListOf(3), notice = true, noticeTaps = 2)
        val result = SkillLevelFlow(panel).runSlot(0, 4)
        assertEquals(SlotStop.Reached, result.stop)
        assertEquals(4, panel.executes)
        assertEquals(1, panel.confirms)
        assertEquals(4, panel.levels[0])
    }

    @Test fun `enhancement dialog at the target after the notice is reached without confirming`() {
        val panel = FakePanel(mutableListOf(4), notice = true)
        val result = run(panel, 4).single()
        assertEquals(SlotStop.Reached, result.stop)
        assertEquals(1, panel.executes)
        assertEquals(0, panel.confirms)
        assertEquals(1, panel.cancels)
    }

    @Test fun `normal servant never looks for the notice`() {
        val base = FakePanel(mutableListOf(3))
        val actions = mutableListOf<String>()
        val panel = object : SkillLevelPanel by base {
            override fun noticeExecuteVisible(): Boolean {
                actions += "notice"
                return base.noticeExecuteVisible()
            }
            override fun confirm() {
                actions += "confirm"
                base.confirm()
            }
        }
        assertEquals(SlotStop.Reached, SkillLevelFlow(panel).runSlot(0, 4).stop)
        assertEquals(listOf("confirm"), actions)
        assertEquals(0, base.executes)
    }

    @Test fun `no dialog after the last confirm preserves reached below level ten`() {
        val base = FakePanel(mutableListOf(3))
        val panel = object : SkillLevelPanel by base {
            override fun pressEnhance() {
                if (base.confirms == 0) base.pressEnhance()
            }
        }
        val result = SkillLevelFlow(panel).runSlot(0, 4)
        assertEquals(SlotResult(0, 4, 3, 4, SlotStop.Reached, SkillLevelStep.Dialog), result)
        assertEquals(1, base.confirms)
        assertEquals(0, base.cancels)
    }

    @Test fun `equal panel and dialog levels proceed using both sources`() {
        val logs = mutableListOf<String>()
        val panel = FakePanel(mutableListOf(3), panelRead = { it })
        val result = SkillLevelFlow(panel, logs::add).runAll(listOf(4)).single()
        assertEquals(SlotStop.Reached, result.stop)
        assertEquals(1, panel.confirms)
        assertEquals(1, panel.enhances)
        assertEquals(0, panel.cancels)
        assertTrue(logs.any { "panel=3 dialog=3 source=both" in it })
    }

    @Test fun `different panel and dialog levels cancel without confirming`() {
        val logs = mutableListOf<String>()
        val panel = FakePanel(mutableListOf(3), panelRead = { 4 })
        val result = SkillLevelFlow(panel, logs::add).runAll(listOf(8)).single()
        assertEquals(SlotStop.PanelMismatch, result.stop)
        assertEquals(1, panel.cancels)
        assertEquals(0, panel.confirms)
        assertFalse(panel.dialogOpen)
        assertTrue(logs.any { "panel=4 dialog=3 source=both" in it })
    }

    @Test fun `mismatch cancellation failure stops all slots as stuck`() {
        val panel = FakePanel(mutableListOf(3, 3), panelRead = { 4 }, cancelCloses = false)
        assertEquals(SlotStop.Stuck, run(panel, 8, 8).single().stop)
        assertEquals(1, panel.enhances)
        assertEquals(0, panel.confirms)
    }

    @Test fun `unread dialog progresses across several panel-only passes`() {
        val logs = mutableListOf<String>()
        val panel = FakePanel(mutableListOf(3), panelRead = { it }, read = { SkillLevelReading(null, null) })
        val result = SkillLevelFlow(panel, logs::add).runAll(listOf(7)).single()
        assertEquals(SlotResult(0, 7, 3, 7, SlotStop.Reached, SkillLevelStep.Enhance), result)
        assertEquals(4, panel.confirms)
        assertEquals(4, panel.enhances)
        assertEquals(5, panel.panelReads)
        assertEquals(0, panel.cancels)
        for (level in 3..7) assertTrue(logs.any { "panel=$level dialog=unread source=panel" in it })
    }

    @Test fun `panel catches no increase before another enhance tap`() {
        val panel = FakePanel(
            mutableListOf(3),
            panelRead = { it },
            confirmWorks = false,
            read = { SkillLevelReading(null, null) },
        )
        val result = run(panel, 8).single()
        assertEquals(SlotResult(0, 8, 3, 3, SlotStop.NoIncrease, SkillLevelStep.Enhance), result)
        assertEquals(1, panel.confirms)
        assertEquals(1, panel.enhances)
        assertEquals(2, panel.panelReads)
        assertEquals(0, panel.cancels)
    }

    @Test fun `panel catches a jump by more than one before enhance`() {
        var reads = 0
        val panel = FakePanel(mutableListOf(3), panelRead = { if (reads++ == 0) 3 else 5 })
        assertEquals(SlotStop.NoIncrease, run(panel, 8).single().stop)
        assertEquals(1, panel.enhances)
        assertEquals(1, panel.confirms)
    }

    @Test fun `panel max target and above target stop without tapping enhance`() {
        for ((level, target, stop) in listOf(
            Triple(10, 8, SlotStop.Max),
            Triple(10, 10, SlotStop.Max),
            Triple(6, 6, SlotStop.Reached),
            Triple(7, 6, SlotStop.Reached),
        )) {
            val panel = FakePanel(mutableListOf(level), panelRead = { it })
            assertEquals(SlotResult(0, target, level, level, stop, SkillLevelStep.Enhance), run(panel, target).single())
            assertEquals(0, panel.enhances)
            assertEquals(0, panel.confirms)
            assertEquals(0, panel.cancels)
        }
    }

    @Test fun `panel max takes precedence over previous level check after reaching ten`() {
        val panel = FakePanel(mutableListOf(9), panelRead = { it }, read = { SkillLevelReading(null, null) })
        assertEquals(SlotResult(0, 10, 9, 10, SlotStop.Max, SkillLevelStep.Enhance), run(panel, 10).single())
        assertEquals(1, panel.enhances)
        assertEquals(1, panel.confirms)
    }

    @Test fun `abstaining panel preserves dialog-only progress and log`() {
        val logs = mutableListOf<String>()
        val panel = FakePanel(mutableListOf(3))
        assertEquals(SlotStop.Reached, SkillLevelFlow(panel, logs::add).runAll(listOf(4)).single().stop)
        assertEquals(1, panel.confirms)
        assertTrue(logs.any { "panel=abstain:unread dialog=3 source=dialog" in it })
    }

    @Test fun `both sources unread cancel and log their abstention`() {
        val logs = mutableListOf<String>()
        val panel = FakePanel(mutableListOf(3), read = { SkillLevelReading(null, null) })
        assertEquals(SlotStop.Unreadable, SkillLevelFlow(panel, logs::add).runAll(listOf(8)).single().stop)
        assertEquals(0, panel.confirms)
        assertEquals(1, panel.cancels)
        assertTrue(logs.any { "panel=abstain:unread dialog=unread" in it })
    }

    @Test fun `invalid dialog pairs are unread and may use a confident panel`() {
        for (reading in listOf(SkillLevelReading(3, 5), SkillLevelReading(10, 11))) {
            val panel = FakePanel(mutableListOf(3), panelRead = { it }, read = { reading })
            assertEquals(SlotStop.Reached, run(panel, 4).single().stop)
            assertEquals(1, panel.confirms)
        }
    }

    @Test fun `panel fallback never overrides a zero or a non enhancement dialog`() {
        for (reading in listOf(SkillLevelReading(0, 1), SkillLevelReading(null, 0), SkillLevelReading(3, 0))) {
            val panel = FakePanel(mutableListOf(3), panelRead = { it }, read = { reading })
            assertEquals(SlotStop.Unreadable, run(panel, 8).single().stop)
            assertEquals(0, panel.confirms)
            assertEquals(1, panel.cancels)
        }
        val panel = FakePanel(mutableListOf(3), panelRead = { it }, enhanceTitle = false)
        assertEquals(SlotStop.UnexpectedDialog, run(panel, 8).single().stop)
        assertEquals(0, panel.confirms)
        assertEquals(1, panel.cancels)
    }

    @Test fun `a panel value never bypasses the requirement for a dialog`() {
        val panel = FakePanel(mutableListOf(3), panelRead = { it }, dialogOpens = false)
        assertEquals(SlotStop.CannotEnhance, run(panel, 8).single().stop)
        assertEquals(0, panel.confirms)
    }

    @Test fun `invalid panel values abstain instead of confirming or stopping early`() {
        for (bad in listOf(0, -1, 11)) {
            val panel = FakePanel(mutableListOf(3), panelRead = { bad }, read = { SkillLevelReading(null, null) })
            assertEquals(SlotStop.Unreadable, run(panel, 8).single().stop)
            assertEquals(0, panel.confirms)
        }
    }

    @Test fun `append panel evidence includes abstention reason score and margin on each pass`() {
        val base = FakePanel(mutableListOf(3))
        val panel = object : SkillLevelPanel by base {
            override val panelLevelEvidence = io.github.fate_grand_automata.scripts.modules.PanelLevelEvidence(
                null,
                false,
                3,
                0.65,
                0.12,
                "low-score",
            )
        }
        val logs = mutableListOf<String>()
        SkillLevelFlow(panel, logs::add).runAll(listOf(4))
        assertEquals(2, logs.count { "panel=abstain:low-score" in it && "source=dialog score=0.65 margin=0.12" in it })
    }

    @Test fun `a lock discovered by the panel reader also prevents the enhance tap`() {
        val base = FakePanel(mutableListOf(3))
        val panel = object : SkillLevelPanel by base {
            override val panelLevelEvidence = io.github.fate_grand_automata.scripts.modules.PanelLevelEvidence(
                null,
                true,
                null,
                0.0,
                0.0,
                "locked",
            )
        }
        assertEquals(SlotStop.Locked, SkillLevelFlow(panel).runAll(listOf(8)).single().stop)
        assertEquals(0, base.enhances)
        assertEquals(0, base.confirms)
    }

    @Test fun `wide KR append capture with four locks only enhances slot two`() {
        val locks = setOf(0, 2, 3, 4)
        val panel = FakePanel(mutableListOf(0, 6, 0, 0, 0), locked = locks, iconLockVisible = locks)
        val results = run(panel, 7, 7, 7, 7, 7)
        assertEquals(listOf(0, 7, 0, 0, 0), panel.levels)
        assertEquals(1, panel.confirms)
        assertFalse(panel.unlockPressed)
        assertEquals(
            listOf(SlotStop.Locked, SlotStop.Reached, SlotStop.Locked, SlotStop.Locked, SlotStop.Locked),
            results.map { it.stop },
        )
    }

    @Test fun `enhances to the target, then cancels the next dialog and reports the target as reached`() {
        val panel = FakePanel(mutableListOf(3))
        val result = run(panel, 5).single()
        assertEquals(2, panel.confirms)
        assertEquals(1, panel.cancels)
        assertEquals(5, panel.levels[0])
        assertEquals(SlotResult(0, 5, 3, 5, SlotStop.Reached, SkillLevelStep.Ocr), result)
    }

    @Test fun `already at the target level cancels without a single confirmation`() {
        val panel = FakePanel(mutableListOf(6))
        val result = run(panel, 6).single()
        assertEquals(0, panel.confirms)
        assertEquals(SlotStop.Reached, result.stop)
        assertEquals(6, result.startLevel)
    }

    @Test fun `the target is never exceeded for any start level and target`() {
        for (start in 1..10) {
            for (target in 1..10) {
                val panel = FakePanel(mutableListOf(start))
                run(panel, target)
                assertTrue(panel.peak[0] <= maxOf(start, target), "start=$start target=$target peak=${panel.peak[0]}")
                if (start < target) {
                    assertEquals(target, panel.levels[0], "start=$start target=$target")
                } else {
                    assertEquals(start, panel.levels[0], "start=$start target=$target")
                }
            }
        }
    }

    @Test fun `a level that did not go up stops the slot after one confirmation and cancels`() {
        val panel = FakePanel(mutableListOf(3), confirmWorks = false)
        val result = run(panel, 8).single()
        assertEquals(1, panel.confirms)
        assertEquals(1, panel.cancels)
        assertEquals(SlotStop.NoIncrease, result.stop)
        assertEquals(3, result.endLevel)
    }

    @Test fun `an unread level is never confirmed`() {
        val panel = FakePanel(mutableListOf(3), read = { SkillLevelReading(null, null) })
        val result = run(panel, 8).single()
        assertEquals(0, panel.confirms)
        assertEquals(1, panel.cancels)
        assertEquals(SlotStop.Unreadable, result.stop)
        assertNull(result.startLevel)
    }

    @Test fun `level zero and out of range levels are never confirmed, the unlock dialog reads 0 to 1`() {
        for (bad in listOf(0, 10, 11, -1)) {
            val panel = FakePanel(mutableListOf(2), read = { SkillLevelReading(bad, bad + 1) })
            assertEquals(SlotStop.Unreadable, run(panel, 8).single().stop)
            assertEquals(0, panel.confirms, "read $bad")
            assertEquals(1, panel.cancels)
        }
    }

    @Test fun `a second reading that disagrees with the first is not trusted`() {
        val panel = FakePanel(mutableListOf(3), read = { SkillLevelReading(it, it + 3) })
        assertEquals(SlotStop.Unreadable, run(panel, 8).single().stop)
        assertEquals(0, panel.confirms)
    }

    @Test fun `a dialog that is not the enhancement dialog is canceled`() {
        val panel = FakePanel(mutableListOf(3), enhanceTitle = false)
        assertEquals(SlotStop.UnexpectedDialog, run(panel, 8).single().stop)
        assertEquals(0, panel.confirms)
        assertEquals(1, panel.cancels)
    }

    @Test fun `locked slots are skipped by every guard and unlock is never pressed`() {
        val cases = listOf(
            FakePanel(mutableListOf(1), iconLockVisible = setOf(0)),
            FakePanel(mutableListOf(1), unlockLabel = setOf(0)),
            FakePanel(mutableListOf(1), locked = setOf(0)),
        )
        for (panel in cases) {
            val result = run(panel, 5).single()
            assertEquals(SlotStop.Locked, result.stop)
            assertEquals(if (panel.selected == -1) 0 else 1, panel.panelReads)
            assertEquals(0, panel.enhances)
            assertFalse(panel.unlockPressed)
            assertEquals(0, panel.confirms)
            assertFalse(panel.dialogOpen)
        }
    }

    @Test fun `a material shortage ends the slot after no dialog without confirming`() {
        val panel = FakePanel(mutableListOf(3), dialogOpens = false)
        val result = run(panel, 5).single()
        assertEquals(SlotStop.CannotEnhance, result.stop)
        assertEquals(1, panel.enhances)
        assertEquals(1, panel.panelReads)
        assertFalse(panel.dialogOpen)
        assertEquals(0, panel.confirms)
    }

    @Test fun `no dialog means skip, with the reason when it can be told`() {
        val none = FakePanel(mutableListOf(3), dialogOpens = false)
        assertEquals(SlotStop.CannotEnhance, run(none, 8).single().stop)
        val max = FakePanel(mutableListOf(10), maxLabel = true)
        assertEquals(SlotStop.Max, run(max, 10).single().stop)
        assertEquals(0, max.confirms)
    }

    @Test fun `the last confirmed enhancement reaching 10 counts as reached, not as cannot enhance`() {
        val panel = FakePanel(mutableListOf(9), maxLabel = true)
        val result = run(panel, 10).single()
        assertEquals(1, panel.confirms)
        assertEquals(10, panel.levels[0])
        assertEquals(SlotResult(0, 10, 9, 10, SlotStop.Reached, SkillLevelStep.Dialog), result)
    }

    @Test fun `a slot with target 0 is off and is never touched`() {
        val panel = FakePanel(mutableListOf(3, 3, 3))
        val results = run(panel, 0, 0, 0)
        assertTrue(results.all { it.stop == SlotStop.Off })
        assertEquals(-1, panel.selected)
    }

    @Test fun `every slot is run in order with its own target`() {
        val panel = FakePanel(mutableListOf(3, 1, 8))
        val results = run(panel, 4, 0, 10)
        assertEquals(listOf(SlotStop.Reached, SlotStop.Off, SlotStop.Reached), results.map { it.stop })
        assertEquals(listOf(4, 1, 10), panel.levels)
    }

    @Test fun `a game that does not return to the screen stops the whole run`() {
        val panel = FakePanel(mutableListOf(3, 3), skipReturns = false)
        val results = run(panel, 8, 8)
        assertEquals(1, results.size)
        assertEquals(SlotStop.Stuck, results.single().stop)
        assertEquals(1, panel.confirms)
    }

    @Test fun `a dialog that will not close stops the whole run`() {
        val panel = FakePanel(mutableListOf(6, 3), cancelCloses = false)
        val results = run(panel, 6, 8)
        assertEquals(listOf(SlotStop.Stuck), results.map { it.stop })
    }

    @Test fun `an append layout with locked slots only touches the unlocked ones`() {
        val panel = FakePanel(
            mutableListOf(1, 5, 1, 1, 10),
            iconLockVisible = setOf(0, 2, 3),
            locked = setOf(0, 2, 3),
            maxLabel = true,
        )
        val results = run(panel, 3, 7, 3, 3, 10)
        assertEquals(
            listOf(SlotStop.Locked, SlotStop.Reached, SlotStop.Locked, SlotStop.Locked, SlotStop.Max),
            results.map { it.stop },
        )
        assertFalse(panel.unlockPressed)
        assertEquals(listOf(1, 7, 1, 1, 10), panel.levels)
    }

    @Test fun `nine to two digit ten confirms exactly once when the target is ten`() {
        val panel = FakePanel(mutableListOf(9), read = { SkillLevelReading(9, 10) })
        val result = run(panel, 10).single()
        assertEquals(1, panel.confirms)
        assertEquals(0, panel.cancels)
        assertEquals(10, panel.levels[0])
        assertEquals(SlotResult(0, 10, 9, 10, SlotStop.Reached, SkillLevelStep.Dialog), result)
    }

    @Test fun `nine to two digit ten cancels without confirming when the target is nine`() {
        val panel = FakePanel(mutableListOf(9), read = { SkillLevelReading(9, 10) })
        val result = run(panel, 9).single()
        assertEquals(0, panel.confirms)
        assertEquals(1, panel.cancels)
        assertEquals(9, panel.levels[0])
        assertEquals(SlotResult(0, 9, 9, 9, SlotStop.Reached, SkillLevelStep.Ocr), result)
    }

    @Test fun `an unread next level is inferred from an unambiguous current nine`() {
        val panel = FakePanel(mutableListOf(9), read = { SkillLevelReading(9, null) })
        val result = run(panel, 10).single()
        assertEquals(1, panel.confirms)
        assertEquals(0, panel.cancels)
        assertEquals(10, panel.levels[0])
        assertEquals(SlotStop.Reached, result.stop)
    }

    @Test fun `issue 38 table applies to the regular flow without a panel fallback`() {
        val cases = listOf(
            SkillLevelReading(8, 9) to "8",
            SkillLevelReading(8, 10) to "unread",
            SkillLevelReading(null, 9) to "8(inferred)",
            SkillLevelReading(8, null) to "8(next-inferred)",
            SkillLevelReading(null, null) to "unread",
        )
        for ((reading, text) in cases) {
            val logs = mutableListOf<String>()
            val panel = FakePanel(mutableListOf(8), read = { reading })
            val result = SkillLevelFlow(panel, logs::add).runSlot(0, 8)
            assertEquals(if (text == "unread") SlotStop.Unreadable else SlotStop.Reached, result.stop, "$reading")
            assertEquals(0, panel.confirms)
            assertEquals(1, panel.cancels)
            assertTrue(logs.any { "dialog=$text source=" in it }, "$reading: $logs")
        }
    }

    @Test fun `one side inference reaches every target without exceeding it`() {
        for (missingCurrent in listOf(true, false)) {
            for (start in 1..9) {
                for (target in 1..10) {
                    val panel = FakePanel(mutableListOf(start), read = {
                        if (missingCurrent) SkillLevelReading(null, it + 1) else SkillLevelReading(it, null)
                    })
                    run(panel, target)
                    assertEquals(maxOf(start, target), panel.levels[0])
                    assertEquals(maxOf(start, target), panel.peak[0])
                }
            }
        }
    }

    @Test fun `inferred current zero cancels even with a confident panel`() {
        for (panelLevel in listOf(null, 3)) {
            val logs = mutableListOf<String>()
            val panel = FakePanel(mutableListOf(3), panelRead = { panelLevel }, read = { SkillLevelReading(null, 1) })
            assertEquals(SlotStop.Unreadable, SkillLevelFlow(panel, logs::add).runSlot(0, 8).stop)
            assertEquals(0, panel.confirms)
            assertEquals(1, panel.cancels)
            assertTrue(logs.any { "current=0(inferred) next=1" in it })
        }
    }

    @Test fun `inferred levels still pass through panel mismatch and no increase guards`() {
        for (missingCurrent in listOf(true, false)) {
            val read: (Int) -> SkillLevelReading = {
                if (missingCurrent) SkillLevelReading(null, it + 1) else SkillLevelReading(it, null)
            }
            val mismatch = FakePanel(mutableListOf(3), panelRead = { 4 }, read = read)
            assertEquals(SlotStop.PanelMismatch, run(mismatch, 8).single().stop)
            assertEquals(0, mismatch.confirms)
            assertEquals(1, mismatch.cancels)
            val noIncrease = FakePanel(mutableListOf(3), confirmWorks = false, read = read)
            assertEquals(SlotStop.NoIncrease, run(noIncrease, 8).single().stop)
            assertEquals(1, noIncrease.confirms)
            assertEquals(1, noIncrease.cancels)
        }
    }

    @Test fun `every successful stage and cancellation is visible in the step log`() {
        val logs = mutableListOf<String>()
        val result = SkillLevelFlow(FakePanel(mutableListOf(3)), logs::add).runAll(listOf(4)).single()
        for (field in listOf(
            "action=select",
            "action=enhance-tap",
            "seen=true",
            "current=3 next=4",
            "action=confirm",
            "return=true",
            "action=cancel",
            "cancelClosed=true",
        )) {
            assertTrue(logs.any { it.contains(field) }, field)
        }
        assertTrue(logs.any { it == "stop slot=1 step=ocr reason=Reached" })
        assertTrue(logs.last().startsWith("summary slot=1 step=ocr target=4 start=3 end=4 reason=Reached"))
        assertEquals(SkillLevelStep.Ocr, result.step)
    }

    @Test fun `exceptions at every step retain the active slot summary and exact failure step`() {
        for (step in SkillLevelStep.entries) {
            val base = FakePanel(mutableListOf(3, 3))
            fun fail(here: SkillLevelStep) {
                if (here == step) error("failed-${step.token}")
            }
            val panel = object : SkillLevelPanel by base {
                override fun select(slot: Int) {
                    fail(SkillLevelStep.Select)
                    base.select(slot)
                }
                override fun pressEnhance() {
                    fail(SkillLevelStep.Enhance)
                    base.pressEnhance()
                }
                override fun awaitDialog(): Boolean {
                    fail(SkillLevelStep.Dialog)
                    return base.awaitDialog()
                }
                override fun readLevels(): SkillLevelReading {
                    fail(SkillLevelStep.Ocr)
                    return base.readLevels()
                }
                override fun confirm() {
                    fail(SkillLevelStep.Confirm)
                    base.confirm()
                }
                override fun skipToScreen(onRetry: (Int) -> Unit): SkipResult {
                    fail(SkillLevelStep.Skip)
                    return base.skipToScreen(onRetry)
                }
            }
            val logs = mutableListOf<String>()
            val flow = SkillLevelFlow(panel, logs::add)
            kotlin.test.assertFailsWith<IllegalStateException> { flow.runAll(listOf(5, 5)) }
            assertEquals(step, flow.results.single().step)
            assertEquals(SlotStop.Error, flow.results.single().stop)
            assertTrue(logs.any { it.startsWith("stop slot=1 step=${step.token} reason=Error") })
            assertTrue(logs.any { it.startsWith("summary slot=1 step=${step.token}") })
        }
    }

    @Test fun `manual stop during skip retains the enhanced slot and writes its summary`() {
        val base = FakePanel(mutableListOf(3))
        val panel = object : SkillLevelPanel by base {
            override fun skipToScreen(onRetry: (Int) -> Unit): SkipResult =
                throw io.github.lib_automata.ScriptAbortException()
        }
        val logs = mutableListOf<String>()
        val flow = SkillLevelFlow(panel, logs::add)
        kotlin.test.assertFailsWith<io.github.lib_automata.ScriptAbortException> { flow.runAll(listOf(4)) }
        assertEquals(SlotResult(0, 4, 3, 4, SlotStop.Aborted, SkillLevelStep.Skip), flow.results.single())
        assertTrue(logs.any { it.startsWith("stop slot=1 step=skip reason=Aborted") })
        assertTrue(logs.last().startsWith("summary slot=1 step=skip"))
    }

    @Test fun `cancel failure and skip failure carry distinct steps with the same stuck safety stop`() {
        val cancel = SkillLevelFlow(FakePanel(mutableListOf(3), cancelCloses = false)).runAll(listOf(3)).single()
        val skip = SkillLevelFlow(FakePanel(mutableListOf(3), skipReturns = false)).runAll(listOf(4)).single()
        assertEquals(SlotStop.Stuck, cancel.stop)
        assertEquals(SkillLevelStep.Confirm, cancel.step)
        assertEquals(SlotStop.Stuck, skip.stop)
        assertEquals(SkillLevelStep.Skip, skip.step)
    }

    @Test fun `all three skills reaching ten deselects the servant and ends the run on the last slot`() {
        val panel = FakePanel(mutableListOf(9, 9, 9), skipDeselectsAtTen = true)
        val logs = mutableListOf<String>()
        val results = SkillLevelFlow(panel, logs::add).runAll(listOf(10, 10, 10))
        assertEquals(listOf(SlotStop.Reached, SlotStop.Reached, SlotStop.Deselected), results.map { it.stop })
        assertEquals(SlotResult(2, 10, 9, 10, SlotStop.Deselected, SkillLevelStep.Skip), results[2])
        assertEquals(3, panel.confirms)
        assertTrue(logs.any { it.endsWith("return=deselected retries=0") })
    }

    @Test fun `a deselection on the first slot stops before the remaining slots are selected`() {
        val panel = FakePanel(mutableListOf(9, 10, 10), skipDeselectsAtTen = true)
        val results = run(panel, 10, 10, 10)
        assertEquals(listOf(SlotResult(0, 10, 9, 10, SlotStop.Deselected, SkillLevelStep.Skip)), results)
        assertEquals(listOf(0), panel.selectedSlots)
        assertEquals(1, panel.confirms)
    }

    @Test fun `back and timeout results keep their old meaning next to the deselected one`() {
        val back = FakePanel(mutableListOf(3, 3), skipDeselectsAtTen = true)
        val backLogs = mutableListOf<String>()
        assertEquals(
            listOf(SlotStop.Reached, SlotStop.Reached),
            SkillLevelFlow(back, backLogs::add).runAll(listOf(4, 4)).map { it.stop },
        )
        assertTrue(backLogs.any { it.endsWith("return=true retries=0") })
        val timeout = FakePanel(mutableListOf(3, 3), skipReturns = false, skipDeselectsAtTen = true)
        val timeoutLogs = mutableListOf<String>()
        assertEquals(
            listOf(SlotStop.Stuck),
            SkillLevelFlow(timeout, timeoutLogs::add).runAll(listOf(4, 4)).map { it.stop },
        )
        assertTrue(timeoutLogs.any { it.endsWith("return=false retries=0") })
        assertEquals(listOf(0), timeout.selectedSlots)
    }

    @Test fun `connection failed stops the slot and run without touching later slots`() {
        val panel = FakePanel(mutableListOf(3, 3), skipConnectionFailed = true, skipRetries = 3)
        val logs = mutableListOf<String>()
        val results = SkillLevelFlow(panel, logs::add).runAll(listOf(8, 8))
        assertEquals(listOf(SlotResult(0, 8, 3, 4, SlotStop.ConnectionError, SkillLevelStep.Skip)), results)
        assertEquals(listOf(0), panel.selectedSlots)
        assertEquals(1, panel.confirms)
        for (k in 1..3) assertTrue(logs.any { it == "slot=1 step=skip retry=$k" }, logs.toString())
        assertTrue(logs.any { it == "slot=1 step=skip return=connection-error retries=3" }, logs.toString())
        assertTrue(logs.any { it == "stop slot=1 step=skip reason=ConnectionError" }, logs.toString())
    }

    @Test fun `retry then back without level increase stops as no increase without confirming again`() {
        val panel = FakePanel(mutableListOf(3), confirmWorks = false, skipRetries = 1)
        val logs = mutableListOf<String>()
        val result = SkillLevelFlow(panel, logs::add).runAll(listOf(8)).single()
        assertEquals(SlotStop.NoIncrease, result.stop)
        assertEquals(1, panel.confirms)
        assertEquals(1, panel.cancels)
        assertEquals(3, panel.levels[0])
        assertTrue(logs.any { it == "slot=1 step=skip retry=1" }, logs.toString())
        assertTrue(logs.any { it == "slot=1 step=skip return=true retries=1" }, logs.toString())
    }

    @Test fun `retry then back with level plus one continues to the target`() {
        val panel = FakePanel(mutableListOf(3), skipRetries = 1)
        val logs = mutableListOf<String>()
        val result = SkillLevelFlow(panel, logs::add).runAll(listOf(5)).single()
        assertEquals(SlotStop.Reached, result.stop)
        assertEquals(2, panel.confirms)
        assertEquals(5, panel.levels[0])
        assertTrue(logs.any { it == "slot=1 step=skip retry=1" }, logs.toString())
        assertTrue(logs.any { it == "slot=1 step=skip return=true retries=1" }, logs.toString())
    }

    // #504

    @Test fun `a slot leveled several times is tapped once when it stays selected`() {
        val logs = mutableListOf<String>()
        val panel = FakePanel(mutableListOf(3), keepsSelection = true)
        val result = SkillLevelFlow(panel, logs::add).runAll(listOf(6)).single()
        assertEquals(SlotStop.Reached, result.stop)
        assertEquals(listOf(0), panel.selectedSlots)
        assertEquals(3, panel.confirms)
        assertEquals(6, panel.levels[0])
        assertEquals(3, logs.count { it == "slot=1 step=select action=select-skip" }, logs.toString())
        assertEquals(1, logs.count { it == "slot=1 step=select action=select" }, logs.toString())
    }

    @Test fun `a slot that does not read selected is tapped on every pass as before`() {
        val panel = FakePanel(mutableListOf(3), keepsSelection = false)
        assertEquals(SlotStop.Reached, run(panel, 6).single().stop)
        assertEquals(listOf(0, 0, 0, 0), panel.selectedSlots)
        assertEquals(listOf(0, 0, 0), panel.selectionChecks)
        assertEquals(3, panel.confirms)
    }

    @Test fun `the first pass of a slot taps without asking and the next slot taps again`() {
        val panel = FakePanel(mutableListOf(3, 3), keepsSelection = true)
        assertEquals(listOf(SlotStop.Reached, SlotStop.Reached), run(panel, 5, 5).map { it.stop })
        assertEquals(listOf(0, 1), panel.selectedSlots)
        assertEquals(listOf(0, 0, 1, 1), panel.selectionChecks)
    }

    @Test fun `a first pass is never skipped even when the slot already reads selected`() {
        val base = FakePanel(mutableListOf(3))
        val panel = object : SkillLevelPanel by base {
            override fun isSelected(slot: Int) = true
            override fun select(slot: Int) = base.select(slot)
        }
        assertEquals(SlotStop.Reached, SkillLevelFlow(panel).runAll(listOf(4)).single().stop)
        assertEquals(listOf(0), base.selectedSlots)
    }

    @Test fun `the padlock check still runs before a skipped tap`() {
        val actions = mutableListOf<String>()
        val base = FakePanel(mutableListOf(3, 3), keepsSelection = true)
        val panel = object : SkillLevelPanel by base {
            override fun isLocked(slot: Int): Boolean {
                actions += "padlock"
                return base.isLocked(slot)
            }
            override fun isSelected(slot: Int): Boolean {
                actions += "selected"
                return base.isSelected(slot)
            }
            override fun select(slot: Int) {
                actions += "select"
                base.select(slot)
            }
        }
        SkillLevelFlow(panel).runSlot(0, 5)
        assertEquals(listOf("padlock", "select", "padlock", "selected", "padlock", "selected"), actions)
    }

    @Test fun `a pass that skipped the tap still stops on a panel and dialog mismatch`() {
        val panel = FakePanel(
            mutableListOf(3),
            keepsSelection = true,
            panelRead = { it },
            read = { if (it == 4) SkillLevelReading(5, 6) else SkillLevelReading(it, it + 1) },
        )
        val result = run(panel, 9).single()
        assertEquals(SlotStop.PanelMismatch, result.stop)
        assertEquals(listOf(0), panel.selectedSlots)
        assertEquals(listOf(0), panel.selectionChecks)
        assertEquals(1, panel.confirms)
    }

    @Test fun `a pass that skipped the tap still stops when the level did not go up`() {
        val panel = FakePanel(mutableListOf(3), keepsSelection = true, panelRead = { if (it == 4) 3 else it })
        val result = run(panel, 9).single()
        assertEquals(SlotStop.NoIncrease, result.stop)
        assertEquals(listOf(0), panel.selectedSlots)
        assertEquals(1, panel.confirms)
    }

    private fun enginePanel(engine: FakeSkillEngine, levels: MutableList<Int> = mutableListOf(3)): FakePanel {
        val f = SkillReaderFixture()
        val digits = SkillLevelDigits(f.api, f.loc, engine)
        val panelReader = SkillLevelPanelReader(f.api, f.loc, engine = engine)
        return FakePanel(
            levels,
            panelEvidence = { panelReader.read(SkillLevelMode.Skill, 0) },
            read = { digits.read(SkillLevelMode.Skill) },
        )
    }

    private val blank = FakeSkillEngine.refused(EngineSkillUnknownReason.Blank, "")
    private val weakNine = FakeSkillEngine.refused(EngineSkillUnknownReason.LowConfidence, "9")
    private val weakPanel = FakeSkillEngine.refused(
        EngineSkillUnknownReason.LowConfidence,
        "Lv.9/10",
        confidence = 0.7f,
        digitConfidence = null,
    )

    private fun skillEngine(panel: List<Any>, current: List<Any>, next: List<Any>): FakeSkillEngine {
        fun answers(kind: SkillLevelCrop, list: List<Any>) = list.map {
            if (it is Int) {
                FakeSkillEngine.level(
                    kind,
                    it,
                )
            } else {
                it as io.github.fate_grand_automata.scripts.modules.EngineSkillLevel
            }
        }
        return FakeSkillEngine(
            mapOf(
                SkillLevelCrop.SkillPanel to answers(SkillLevelCrop.SkillPanel, panel),
                SkillLevelCrop.SkillCurrent to answers(SkillLevelCrop.SkillCurrent, current),
                SkillLevelCrop.SkillNext to answers(SkillLevelCrop.SkillNext, next),
            ),
        )
    }

    @Test fun `a slot whose reads the engine all refuses is not enhanced, says why, and the next slot goes on`() {
        val engine =
            skillEngine(panel = listOf(weakPanel, 3, 4), current = listOf(blank, 3), next = listOf(weakNine, 4))
        val panel = enginePanel(engine, mutableListOf(5, 3))
        val logs = mutableListOf<String>()
        val results = SkillLevelFlow(panel) { logs += it }.runAll(listOf(9, 4))
        assertEquals(SlotStop.Unreadable, results[0].stop)
        assertEquals(
            "panel: LowConfidence text='Lv.9/10'; current: Blank; next: LowConfidence text='9'",
            results[0].unread,
        )
        assertEquals(listOf(5, 4), panel.levels)
        assertEquals(1, panel.confirms)
        assertEquals(SlotStop.Reached, results[1].stop)
        assertNull(results[1].unread)
        assertTrue(
            "slot=1 step=ocr unread panel: LowConfidence text='Lv.9/10'; current: Blank; next: LowConfidence " +
                "text='9'" in logs,
            "$logs",
        )
        assertTrue(logs.any { it == "stop slot=1 step=ocr reason=Unreadable" }, "$logs")
    }

    @Test fun `refused reads go on as before when the other reads determine the level`() {
        val cases = listOf(
            skillEngine(panel = listOf(weakPanel, 4), current = listOf(3), next = listOf(4)),
            skillEngine(panel = listOf(3, 4), current = listOf(blank), next = listOf(4)),
            skillEngine(panel = listOf(3, 4), current = listOf(3), next = listOf(weakNine)),
            skillEngine(panel = listOf(weakPanel, 4), current = listOf(blank), next = listOf(4)),
            skillEngine(panel = listOf(3, 4), current = listOf(blank), next = listOf(weakNine)),
        )
        for ((i, engine) in cases.withIndex()) {
            val panel = enginePanel(engine)
            val result = SkillLevelFlow(panel).runAll(listOf(4)).single()
            assertEquals(SlotStop.Reached, result.stop, "case $i")
            assertEquals(1, panel.confirms, "case $i")
            assertEquals(4, panel.levels[0], "case $i")
            assertNull(result.unread, "case $i")
        }
    }

    @Test fun `refused reads after a confirm end the slot without another confirm`() {
        val engine = skillEngine(panel = listOf(3, weakPanel), current = listOf(3, blank), next = listOf(4, blank))
        val panel = enginePanel(engine)
        val result = SkillLevelFlow(panel).runAll(listOf(6)).single()
        assertEquals(SlotStop.Unreadable, result.stop)
        assertEquals(1, panel.confirms)
        assertEquals(1, panel.cancels)
        assertEquals(3, result.startLevel)
        assertEquals(4, result.endLevel)
        assertEquals("panel: LowConfidence text='Lv.9/10'; current: Blank; next: Blank", result.unread)
    }

    @Test fun `contradicting engine reads with no refusal still end unreadable and say what was read`() {
        val engine = skillEngine(panel = listOf(weakPanel), current = listOf(4), next = listOf(7))
        val panel = enginePanel(engine)
        val result = SkillLevelFlow(panel).runAll(listOf(9)).single()
        assertEquals(SlotStop.Unreadable, result.stop)
        assertEquals(0, panel.confirms)
        assertEquals("panel: LowConfidence text='Lv.9/10'; current: 4; next: 7", result.unread)
    }

    @Test fun `engine panel and dialog levels that differ still stop with PanelMismatch`() {
        val panel = enginePanel(
            FakeSkillEngine(
                mapOf(
                    SkillLevelCrop.SkillPanel to listOf(FakeSkillEngine.level(SkillLevelCrop.SkillPanel, 5)),
                    SkillLevelCrop.SkillCurrent to listOf(FakeSkillEngine.level(SkillLevelCrop.SkillCurrent, 7)),
                    SkillLevelCrop.SkillNext to listOf(FakeSkillEngine.level(SkillLevelCrop.SkillNext, 8)),
                ),
            ),
        )
        assertEquals(SlotStop.PanelMismatch, SkillLevelFlow(panel).runAll(listOf(9)).single().stop)
        assertEquals(0, panel.confirms)
    }

    @Test fun `an engine zero in the dialog stops at the visible-zero guard`() {
        val panel = enginePanel(
            FakeSkillEngine(
                mapOf(
                    SkillLevelCrop.SkillPanel to listOf(FakeSkillEngine.level(SkillLevelCrop.SkillPanel, 1)),
                    SkillLevelCrop.SkillCurrent to listOf(FakeSkillEngine.level(SkillLevelCrop.SkillCurrent, 0)),
                    SkillLevelCrop.SkillNext to listOf(FakeSkillEngine.level(SkillLevelCrop.SkillNext, 1)),
                ),
            ),
        )
        val result = SkillLevelFlow(panel).runAll(listOf(9)).single()
        assertEquals(SlotStop.Unreadable, result.stop)
        assertNull(result.unread)
        assertEquals(0, panel.confirms)
    }

    @Test fun `a zero inferred from a refused current is reported with the engine's reason`() {
        val engine = skillEngine(panel = listOf(weakPanel), current = listOf(blank), next = listOf(1))
        val panel = enginePanel(engine)
        val logs = mutableListOf<String>()
        val result = SkillLevelFlow(panel) { logs += it }.runAll(listOf(9)).single()
        assertEquals(SlotStop.Unreadable, result.stop)
        assertEquals("panel: LowConfidence text='Lv.9/10'; current: Blank, inferred 0; next: 1", result.unread)
        assertEquals(0, panel.confirms)
        assertEquals(1, panel.cancels)
        assertTrue("slot=1 step=ocr unread ${result.unread}" in logs, "$logs")
    }
}
