package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.SkillLevelLocations
import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import javax.inject.Inject

data class PanelLevelEvidence(
    val level: Int?,
    val locked: Boolean,
    val candidate: Int?,
    val score: Double,
    val margin: Double,
    val reason: String,
)

/**
 * Reads a panel level conservatively without clicks; the flow cross-checks it against the dialog. A skill panel
 * crop is read by the Rust engine ([SkillLevelEngine]) alone (issue #811 step 3c): a level from it is the evidence
 * (reason [ENGINE_REASON]); a crop it refuses gives no level, with the engine's reason after [REFUSED_PREFIX], and the
 * flow decides from the dialog as for any abstaining panel. The append panel stays with [PanelAppendMatcher].
 */
class SkillLevelPanelReader @Inject constructor(
    api: IFgoAutomataApi,
    private val loc: SkillLevelLocations,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val engine: SkillLevelEngine = NoSkillLevelEngine,
    private val recorder: SkillLevelEngineRecorder = SkillLevelEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        /** [PanelLevelEvidence.reason] of a level the engine read; score and margin are then its weakest digit's confidence. */
        const val ENGINE_REASON = "engine"

        /** Starts [PanelLevelEvidence.reason] of a skill panel the engine refused; the engine's reason follows. */
        const val REFUSED_PREFIX = "engine-refused: "
    }

    private val appendMatcher by lazy {
        runCatching {
            useColor {
                val sheet = images[Images.SkillLevelPanelAppendSamples]
                val own = images[Images.SkillLevelPanelAppendOwnSamples]
                sheet.rgbPixels()?.let { cross ->
                    own.rgbPixels()?.let { primary ->
                        PanelAppendMatcher(
                            cross,
                            sheet.width,
                            sheet.height,
                            PanelSampleSheet(primary, own.width, own.height),
                        )
                    }
                }
            }
        }.getOrNull()
    }

    fun read(mode: SkillLevelMode, slot: Int): PanelLevelEvidence = useSameSnapIn {
        require(slot in 0 until if (mode == SkillLevelMode.Skill) 3 else 5)
        if (prefs.gameServer !is GameServer.Kr && prefs.gameServer !is GameServer.Jp) {
            return@useSameSnapIn PanelLevelEvidence(null, false, null, 0.0, 0.0, "unsupported-server")
        }
        if (mode == SkillLevelMode.Append && SkillLevelScreens(this, loc, addedTuning).slotLocked(mode, slot)) {
            return@useSameSnapIn PanelLevelEvidence(null, true, null, 0.0, 0.0, "locked")
        }
        if (mode == SkillLevelMode.Append) {
            val matcher = appendMatcher
                ?: return@useSameSnapIn PanelLevelEvidence(null, false, null, 0.0, 0.0, "missing-templates")
            // Enter color BEFORE snapshotting: the product screenshot cache holds a single image type.
            // Both channel decisions use this one color crop, after the existing grayscale lock check.
            useColor {
                useSameSnapIn {
                    loc.panelLevel(mode, slot).getPattern("panel-level").use { pattern ->
                        val pixels = pattern.rgbPixels()
                        if (pixels == null) {
                            PanelLevelEvidence(null, false, null, 0.0, 0.0, "no-color-pixels")
                        } else {
                            matcher.read(pixels, pattern.width, pattern.height, slot, addedTuning.skill)
                        }
                    }
                }
            }
        } else {
            val region = loc.panelLevel(mode, slot)
            val started = System.nanoTime()
            val why = engine.unavailableReason
            region.getPattern("panel-level").use { pattern ->
                // The panel level decides the QP spend: an engine that is gone, or that answers an error (whether or not
                // it survives it), ends the run. The record, when one is kept, is written first and never decides the stop.
                if (why != null) {
                    if (recorder.enabled) {
                        recorder.record(
                            SkillLevelCrop.SkillPanel,
                            region,
                            pattern,
                            null,
                            why,
                            null,
                            EngineUnknownReason.unavailable(why),
                            started,
                        )
                    }
                    throw EngineUnavailableException(why)
                }
                val read = engine.readSkillLevel(pattern, SkillLevelCrop.SkillPanel)
                val level = read.field.levelOrNull
                val failure = read.failure(null)
                val unread = when {
                    level != null -> null

                    failure != null -> failure

                    else -> EngineUnknownReason.refused(
                        (read.field as EngineSkillField.Unknown).reason,
                        read.text,
                        read.detail,
                    )
                }
                if (recorder.enabled) {
                    recorder.record(
                        SkillLevelCrop.SkillPanel,
                        region,
                        pattern,
                        read,
                        null,
                        level,
                        unread,
                        started,
                    )
                }
                if (failure != null) throw EngineUnavailableException(failure)
                if (level != null) {
                    val confidence = read.digitConfidence?.toDouble() ?: 0.0
                    PanelLevelEvidence(level, false, level, confidence, confidence, ENGINE_REASON)
                } else {
                    PanelLevelEvidence(null, false, null, 0.0, 0.0, REFUSED_PREFIX + unread)
                }
            }
        }
    }
}
