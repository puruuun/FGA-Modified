package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region

/**
 * Reads the count ("x N") of a gold ember stack in the gift box. The count crop is first given to the Rust engine
 * ([GiftCountEngine]); a count from it is the answer. Whenever the engine gives none, the crop is read with
 * Tesseract exactly as without an engine; the two are never mixed (design 0026, D-1). An unavailable engine is
 * not asked and no crop is cut for it; so is every server but KR and official JP, the two the engine was measured
 * on. A crop that neither reads gives no count, and the caller skips the card.
 *
 * The crop for the engine is cut from the screenshot the script already holds ([io.github.lib_automata.Region.getPattern]
 * takes no new one), so the read adds no screenshot, tap or wait.
 */
class GiftCountReader(
    api: IFgoAutomataApi,
    private val engine: GiftCountEngine = NoGiftCountEngine,
    private val recorder: GiftCountEngineRecorder = GiftCountEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    /** [text] is the text of the reader that answered: the engine's when [answeredByEngine], else Tesseract's. */
    data class Reading(val text: String, val count: Int?, val answeredByEngine: Boolean = false)

    fun read(region: Region): Reading {
        val started = System.nanoTime()
        val recording = recorder.enabled
        val why = if (measuredServer()) engine.unavailableReason else NOT_MEASURED
        // The engine's crop is cut only when the engine or the record needs it.
        val crop: Pattern? = if (why == null || recording) region.getPattern(ENGINE_TAG) else null
        try {
            val engineRead = if (why == null && crop != null) engine.readGiftCount(crop) else null
            engineRead?.field?.countOrNull?.let { count ->
                if (recording) recorder.record(region, crop, engineRead, null, null, count, true, started)
                return Reading(engineRead.text, count, answeredByEngine = true)
            }
            val text = tesseractText(region)
            val count = parseGiftCount(text)
            if (recording) recorder.record(region, crop, engineRead, why, text, count, false, started)
            return Reading(text, count)
        } finally {
            crop?.close()
        }
    }

    private fun measuredServer() = prefs.gameServer.let { it == GameServer.Kr || it == GameServer.Jp.Original }

    private fun tesseractText(region: Region): String =
        region.detectText(true)
            // replace common OCR mistakes
            .replace("%", "x")
            .replace("S", "5")
            .replace("O", "0")
            .lowercase()

    companion object {
        const val ENGINE_TAG = "gift_count_engine"
        const val NOT_MEASURED = "the gift box count engine is measured on KR and official JP only"

        private val COUNT = Regex("""x ?(\d+)$""")

        /** The count at the end of Tesseract's (already corrected, lowercase) [text], or null when there is none. */
        fun parseGiftCount(text: String): Int? = COUNT.find(text)?.groupValues?.getOrNull(1)?.toIntOrNull()
    }
}
