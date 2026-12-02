package io.github.fate_grand_automata.util

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.scripts.modules.SkillLevelStep
import io.github.fate_grand_automata.scripts.modules.SlotResult
import io.github.fate_grand_automata.scripts.modules.SlotStop
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class SkillLevelSummaryTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()

    @Test
    fun `a slot no read determined names the engine's reasons in the result`() {
        val unread = "panel: LowConfidence text='Lv.9/10'; current: Blank; next: 5"
        val line = skillLevelSummary(context, listOf(SlotResult(1, 6, 3, 4, SlotStop.Unreadable, SkillLevelStep.Ocr, unread = unread)))
        assertEquals("Slot 2: Lv.3 → Lv.4 (target 6) OCR: level not read ($unread), not enhanced further", line)
    }

    @Test
    fun `the visible-zero stop keeps its own message`() {
        val line = skillLevelSummary(context, listOf(SlotResult(0, 6, null, null, SlotStop.Unreadable, SkillLevelStep.Ocr)))
        assertEquals("Slot 1: Lv.- → Lv.- (target 6) OCR: level not read, nothing was enhanced", line)
    }
}
