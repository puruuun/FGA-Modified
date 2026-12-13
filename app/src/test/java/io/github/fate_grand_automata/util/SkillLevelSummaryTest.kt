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
        val line =
            skillLevelSummary(
                context,
                listOf(SlotResult(1, 6, 3, 4, SlotStop.Unreadable, SkillLevelStep.Ocr, unread = unread)),
            )
        assertEquals("Slot 2: Lv.3 → Lv.4 (target 6) OCR: level not read ($unread), not enhanced further", line)
    }

    @Test
    fun `a zero the dialog showed has its own message, an inferred zero names the refused read`() {
        val read =
            skillLevelSummary(context, listOf(SlotResult(0, 6, null, null, SlotStop.Unreadable, SkillLevelStep.Ocr)))
        assertEquals(
            "Slot 1: Lv.- → Lv.- (target 6) OCR: the dialog showed Lv.0, canceled without enhancing (never unlocks)",
            read,
        )
        val unread = "panel: 4; current: Blank, inferred 0; next: 1"
        val inferred =
            skillLevelSummary(
                context,
                listOf(SlotResult(0, 6, null, null, SlotStop.Unreadable, SkillLevelStep.Ocr, unread = unread)),
            )
        assertEquals("Slot 1: Lv.- → Lv.- (target 6) OCR: level not read ($unread), not enhanced further", inferred)
    }

    @Test
    @Config(qualifiers = "ja")
    fun `the Japanese result is Japanese`() {
        val lines = skillLevelSummary(
            context,
            listOf(
                SlotResult(0, 6, 3, 6, SlotStop.Reached, SkillLevelStep.Ocr),
                SlotResult(1, 6, null, null, SlotStop.Unreadable, SkillLevelStep.Ocr),
                SlotResult(
                    2,
                    6,
                    null,
                    null,
                    SlotStop.Unreadable,
                    SkillLevelStep.Ocr,
                    unread = "panel: 4; current: Blank, inferred 0; next: 1",
                ),
            ),
        )
        assertEquals(
            "1番枠: Lv.3 → Lv.6（目標 6） レベルOCR: 目標達成\n" +
                "2番枠: Lv.- → Lv.-（目標 6） レベルOCR: 確認ダイアログでLv.0を読み取ったため、強化せずキャンセル（解放防止）\n" +
                "3番枠: Lv.- → Lv.-（目標 6） レベルOCR: レベルを読み取れませんでした（panel: 4; current: Blank, inferred 0; next: 1）。これ以上強化しません",
            lines,
        )
    }
}
