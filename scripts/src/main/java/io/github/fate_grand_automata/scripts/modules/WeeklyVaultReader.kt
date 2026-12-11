package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.locations.WeeklyRouteLocations
import io.github.fate_grand_automata.scripts.locations.WeeklyVaultAnchor
import io.github.fate_grand_automata.scripts.prefs.IAddedFeatureTuning
import io.github.lib_automata.ExitManager
import io.github.lib_automata.MeanColor
import io.github.lib_automata.OcrText
import io.github.lib_automata.ScriptAbortException
import javax.inject.Inject
import kotlin.math.roundToInt

data class VaultColor(val hue: Double, val saturation: Double) {
    val yellow get() = hue in 38.0..52.0 && saturation >= 0.80
}

object WeeklyVaultPolicy {
    /**
     * The topmost accepted panel: Beginner, the first of the five yellow vault panels at the bottom of the daily list.
     * The order of [panels] is not trusted; the lowest y wins. Anchors whose title bar, colour sample or AP lie outside
     * the screen are never read ([WeeklyVaultReader.anchorMatches] drops them), so a panel cut by an edge is not a candidate.
     */
    fun topmostAccepted(panels: List<VaultPanel>): VaultPanel? =
        panels.filter { it.accepted }.minByOrNull { it.anchor.mark.y }

    fun color(rgb: MeanColor): VaultColor {
        val r = rgb.red / 255
        val g = rgb.green / 255
        val b = rgb.blue / 255
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        val d = max - min
        val raw = when {
            d == 0.0 -> 0.0
            max == r -> 60 * ((g - b) / d % 6)
            max == g -> 60 * ((b - r) / d + 2)
            else -> 60 * ((r - g) / d + 4)
        }
        return VaultColor((raw + 360) % 360, if (max == 0.0) 0.0 else d / max)
    }
}

data class VaultPanel(
    val anchor: WeeklyVaultAnchor,
    val color: VaultColor?,
    val name: String?,
    val rawNames: List<OcrText>,
    val ap: Int?,
    val accepted: Boolean,
) {
    val reason get() = if (accepted) "accepted" else "vault colour mismatch"
}

/**
 * The first yellow panel is Beginner. Name and displayed campaign AP are log-only evidence, both read by the Rust
 * engine ([WeeklyEngine]) and by nothing else (issue #811 step 3d). The vault is accepted by colour alone. A refusal of
 * one read leaves that value null. The AP read is where a gone engine or an engine error ends the route before the
 * vault is tapped. The name is the engine's text ([WeeklyCrop.VaultName] on JP, [WeeklyCrop.KrVaultName] on KR; no
 * name on another server), not matched against any catalogue, and a log-only read goes unknown and continues (owner,
 * 2026-12-02): any engine failure on it, the Korean recogniser's own included, gives no name and never ends the route.
 * Only a user stop ([ScriptAbortException]) and an interrupt pass through it.
 */
class WeeklyVaultReader @Inject constructor(
    api: IFgoAutomataApi,
    private val loc: WeeklyRouteLocations,
    private val exitManager: ExitManager,
    private val addedTuning: IAddedFeatureTuning = IAddedFeatureTuning.Default,
    private val engine: WeeklyEngine = NoWeeklyEngine,
    private val recorder: WeeklyEngineRecorder = WeeklyEngineRecorder.off(api),
) : IFgoAutomataApi by api {
    companion object {
        const val ANCHOR_SIMILARITY = 0.85
    }

    fun anchorMatches() =
        loc.listArea.findAll(images[Images.WeeklyDailyQuest], addedTuning.weekly.similarity(ANCHOR_SIMILARITY))
            .filter { WeeklyVaultAnchor(it.region.location).fits(loc.scriptArea) }.toList()

    fun anchors() = anchorMatches().sortedBy { it.region.y }.map { WeeklyVaultAnchor(it.region.location) }.take(8)

    private fun <T> diagnostic(read: () -> T): T? = try {
        read()
    } catch (e: ScriptAbortException) {
        throw e
    } catch (e: InterruptedException) {
        throw e
    } catch (e: EngineUnavailableException) {
        throw e
    } catch (_: Exception) {
        null
    }

    /**
     * The engine's read of [image] of [kind], with its record written first; a gone engine, an error answer (through
     * the route's engine, RunEndingWeeklyEngine) or a failed Korean recogniser throws [EngineUnavailableException].
     * The vault panel is accepted by colour and tapped after these reads, so the AP read lets that end the route;
     * the name read does not. An error answer that ends the route has no answer to record: its record has the
     * reason only (`engine` null).
     */
    private fun engineRead(
        image: io.github.lib_automata.Pattern,
        kind: WeeklyCrop,
        value: (EngineWeekly) -> String?,
    ): EngineWeekly {
        val started = System.nanoTime()
        // The route's engine throws from the kind-specific ask; the reason is wanted here to write the record first.
        val why =
            engine.unavailableReason
                ?: try {
                    engine.unavailableReason(kind)
                } catch (e: EngineUnavailableException) {
                    e.reason
                }
        if (why != null) {
            if (recorder.enabled) recorder.record(kind, image, null, why, null, started)
            throw EngineUnavailableException(why)
        }
        // The route's engine throws from the read itself on an error answer: the record is written before it goes on.
        val read = try {
            engine.readWeekly(image, kind)
        } catch (e: EngineUnavailableException) {
            if (recorder.enabled) recorder.record(kind, image, null, e.reason, null, started)
            throw e
        }
        val failure = read.failure(engine.unavailableReason)
        if (recorder.enabled) {
            recorder.record(
                kind,
                image,
                read,
                null,
                if (failure ==
                    null
                ) {
                    value(read)
                } else {
                    null
                },
                started,
            )
        }
        if (failure != null) throw EngineUnavailableException(failure)
        return read
    }

    private fun apOf(image: io.github.lib_automata.Pattern): Int? =
        engineRead(image, WeeklyCrop.VaultAp) { it.apOrNull?.toString() }.apOrNull

    private fun nameKind(): WeeklyCrop? = when (prefs.gameServer) {
        is GameServer.Jp -> WeeklyCrop.VaultName
        is GameServer.Kr -> WeeklyCrop.KrVaultName
        else -> null
    }

    /**
     * The engine's text of the name band, or null (no kind for the server, a refusal, or any engine failure: the
     * record was written first), with the reading for the log. It never throws [EngineUnavailableException].
     */
    private fun nameOf(band: io.github.lib_automata.Pattern): Pair<String?, List<OcrText>> {
        val kind = nameKind() ?: return null to emptyList()
        return try {
            QuestPanelMatch.inkCrop(band).use { crop ->
                val read = engineRead(crop, kind, ::textOf)
                val text = textOf(read)
                text to listOfNotNull(text?.let { OcrText(it, ((read.confidence ?: 0f) * 100).roundToInt()) })
            }
        } catch (_: EngineUnavailableException) {
            // A stop during the Korean recogniser's load leaves only that kind unavailable ("stopped") while the AP
            // read still works: the stop must end the run here, not be swallowed with the name (#813's rule).
            exitManager.throwIfStopped()
            null to emptyList()
        }
    }

    private fun textOf(read: EngineWeekly): String? = read.text.trim().takeIf {
        read.field == EngineWeeklyField.Text &&
            it.isNotEmpty()
    }

    fun read(): List<VaultPanel> {
        val anchors = useSameSnapIn { anchors() }
        return anchors.map { anchor ->
            val color = useColor { anchor.color.getPattern().use { it.meanColor()?.let(WeeklyVaultPolicy::color) } }
            val (name, reads, ap) = useSameSnapIn {
                val (name, reads) = diagnostic { anchor.name.getPattern().use { band -> nameOf(band) } }
                    ?: (null to emptyList())
                val ap = diagnostic { anchor.ap.getPattern().use { image -> apOf(image) } }
                Triple(name, reads, ap)
            }
            VaultPanel(
                anchor,
                color,
                name,
                reads,
                ap,
                color?.yellow == true,
            )
        }
    }
}
