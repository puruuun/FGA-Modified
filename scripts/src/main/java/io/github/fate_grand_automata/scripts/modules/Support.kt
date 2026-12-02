package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.fate_grand_automata.scripts.supportSelection.ManualSupportSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportEngineCheck
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionProvider
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

@ScriptScope
class Support @Inject constructor(
    private val decider: SupportModeDecider,
    private val loop: SupportSelectionLoop,
    private val supportPrefs: ISupportPreferences,
    private val engineCheck: SupportEngineCheck,
) {
    companion object {
        const val supportRegionToolSimilarity = 0.75
    }

    /**
     * The OCR engine reads the preferred selection's score and NP level conditions alone (issue #811 step 3a).
     * When it cannot be used, at the start or lost on a row, the run ends here, before a support is chosen:
     * not as an unexpected error, and with no refresh, scroll or fallback mode after it (owner, 2026-12-02).
     */
    fun selectSupport(selectionMode: SupportSelectionModeEnum = supportPrefs.selectionMode) {
        try {
            select(selectionMode)
        } catch (e: EngineUnavailableException) {
            throw AutoBattle.BattleExitException(AutoBattle.ExitReason.SupportEngineUnavailable(e.reason))
        }
    }

    private fun select(selectionMode: SupportSelectionModeEnum) {
        if (!loop.select(provider(selectionMode))) {
            if (!loop.select(provider(supportPrefs.fallbackTo))) {
                // give up
                ManualSupportSelection.select()
            }
        }
    }

    /** Checked before the loop's first wait, class tap, refresh or scroll. */
    private fun provider(mode: SupportSelectionModeEnum): SupportSelectionProvider {
        if (mode == SupportSelectionModeEnum.Preferred) {
            engineCheck.unavailableReason()?.let { throw EngineUnavailableException(it) }
        }
        return decider.decide(mode)
    }
}
