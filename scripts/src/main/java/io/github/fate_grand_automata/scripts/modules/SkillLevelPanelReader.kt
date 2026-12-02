package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.lib_automata.OcrService
import io.github.lib_automata.OcrText
import io.github.lib_automata.TextLineOcrOptions
import javax.inject.Inject

data class PanelLevelEvidence(
    val level: Int?, val locked: Boolean, val candidate: Int?, val score: Double,
    val margin: Double, val reason: String, val readings: List<OcrText> = emptyList()
)

/**
 * Reads a panel level conservatively without clicks; the flow cross-checks it against the dialog. A skill panel
 * crop is first given to the Rust engine ([SkillLevelEngine]); a level from it is the evidence (reason "engine"),
 * otherwise the crop is read with the Tesseract profiles exactly as without an engine, never mixed. The append
 * panel stays with [PanelAppendMatcher].
 */
class SkillLevelPanelReader @Inject constructor(
    api: IFgoAutomataApi, private val loc: SkillLevelLocations, private val ocr: OcrService,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val engine: SkillLevelEngine = NoSkillLevelEngine,
    private val recorder: SkillLevelEngineRecorder = SkillLevelEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        /** [PanelLevelEvidence.reason] of a level the engine read; score and margin are then its weakest digit's confidence. */
        const val ENGINE_REASON = "engine"

        fun parse(text: String): Int? = Regex("(?:Lv[.]?)?(10|[1-9])/10", RegexOption.IGNORE_CASE).matchEntire(text.filterNot { it.isWhitespace() })
            ?.groupValues?.get(1)?.toIntOrNull()

        fun decide(readings: List<OcrText>): PanelLevelEvidence {
            val confident = readings.filter { it.confidence >= 80 }
            val groups = confident.mapNotNull { r -> parse(r.text)?.let { it to r.confidence } }
                .groupBy({ it.first }, { it.second }).mapValues { it.value.min() / 100.0 }
                .toList().sortedByDescending { it.second }
            val candidate = groups.firstOrNull()?.first
            val score = groups.firstOrNull()?.second ?: 0.0
            val margin = score - (groups.getOrNull(1)?.second ?: 0.0)
            val accepted = confident.size >= 3 && candidate != null && confident.all { parse(it.text) == candidate }
            return PanelLevelEvidence(if (accepted) candidate else null, false, candidate, score, margin,
                if (accepted) "ocr-consensus" else "unread-or-conflict", readings)
        }

        // Whitelisting Lv./slash can force a correct-looking string at confidence zero.
        // Unrestricted OCR on the complete row retains the real confidence; parse validates its grammar.
        val skillProfiles: List<TextLineOcrOptions> = listOf(2, 3).flatMap { scale ->
            listOf(false, true).map { gray ->
                TextLineOcrOptions(scale = scale, threshold = 0.6, rawGrayscale = gray, padding = 8)
            }
        }

    }

    private val appendMatcher by lazy {
        runCatching {
            useColor {
                val sheet = images[Images.SkillLevelPanelAppendSamples]
                val own = images[Images.SkillLevelPanelAppendOwnSamples]
                sheet.rgbPixels()?.let { cross -> own.rgbPixels()?.let { primary ->
                    PanelAppendMatcher(cross, sheet.width, sheet.height, PanelSampleSheet(primary, own.width, own.height))
                } }
            }
        }.getOrNull()
    }

    fun read(mode: SkillLevelMode, slot: Int): PanelLevelEvidence = useSameSnapIn {
        require(slot in 0 until if (mode == SkillLevelMode.Skill) 3 else 5)
        if (prefs.gameServer !is GameServer.Kr && prefs.gameServer !is GameServer.Jp)
            return@useSameSnapIn PanelLevelEvidence(null, false, null, 0.0, 0.0, "unsupported-server")
        if (mode == SkillLevelMode.Append && SkillLevelScreens(this, loc, addedTuning).slotLocked(mode, slot))
            return@useSameSnapIn PanelLevelEvidence(null, true, null, 0.0, 0.0, "locked")
        if (mode == SkillLevelMode.Append) {
            val matcher = appendMatcher
                ?: return@useSameSnapIn PanelLevelEvidence(null, false, null, 0.0, 0.0, "missing-templates")
            // Enter color BEFORE snapshotting: the product screenshot cache holds a single image type.
            // Both channel decisions use this one color crop, after the existing grayscale lock check.
            useColor { useSameSnapIn {
                loc.panelLevel(mode, slot).getPattern("panel-level").use { pattern ->
                    val pixels = pattern.rgbPixels()
                    if (pixels == null) PanelLevelEvidence(null, false, null, 0.0, 0.0, "no-color-pixels")
                    else matcher.read(pixels, pattern.width, pattern.height, slot, addedTuning.skill)
                }
            } }
        } else {
            val region = loc.panelLevel(mode, slot)
            region.getPattern("panel-level").use { pattern ->
                val started = System.nanoTime()
                val why = engine.unavailableReason
                // The panel level decides the QP spend, so a lost engine ends the run; only a recorded QA read goes on to compare.
                if (why != null && !recorder.enabled) throw EngineUnavailableException(why)
                val engineRead = if (why == null) engine.readSkillLevel(pattern, SkillLevelCrop.SkillPanel) else null
                val engineField = engineRead?.field
                if (!recorder.enabled && engineField is EngineSkillField.Unknown &&
                    (engineField.reason == EngineSkillUnknownReason.Unavailable || engineField.reason == EngineSkillUnknownReason.EngineError)) {
                    engine.unavailableReason?.let { throw EngineUnavailableException(it) }
                }
                val level = engineRead?.field?.levelOrNull
                val evidence = if (level != null) {
                    val confidence = engineRead?.digitConfidence?.toDouble() ?: 0.0
                    PanelLevelEvidence(level, false, level, confidence, confidence, ENGINE_REASON)
                } else decide(skillProfiles.map { ocr.detectTextLine(pattern, it) })
                if (recorder.enabled) {
                    recorder.record(SkillLevelCrop.SkillPanel, region, pattern, engineRead, why,
                        evidence.readings.takeIf { level == null }, null, evidence.level, level != null, started)
                }
                evidence
            }
        }
    }
}
