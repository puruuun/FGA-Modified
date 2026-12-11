package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.fate_grand_automata.scripts.supportSelection.ManualSupportSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportEngineCheck
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionProvider
import io.github.lib_automata.ExitManager
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

@ScriptScope
class Support @Inject constructor(
    private val decider: SupportModeDecider,
    private val loop: SupportSelectionLoop,
    private val supportPrefs: ISupportPreferences,
    private val engineCheck: SupportEngineCheck,
    private val exitManager: ExitManager,
) {
    companion object {
        const val SUPPORT_REGION_TOOL_SIMILARITY = 0.75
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
            engineStop(e.reason)
        }
    }

    /**
     * The same stop before a quest is entered: the battle script asks it before its first tap and before each tap
     * that enters a quest (the quest list, Continue), since either can open the AP refill and spend an apple, so a
     * run with an engine that cannot be used spends nothing (planner, 2026-12-02). [selectSupport] keeps its own
     * check as the last line.
     */
    fun requireEngine() {
        engineCheck.runUnavailableReason()?.let { engineStop(it) }
    }

    /** A stop pressed while the engine loaded is the user's stop; anything else is the engine's. */
    private fun engineStop(reason: String): Nothing {
        exitManager.throwIfStopped()
        throw AutoBattle.BattleExitException(AutoBattle.ExitReason.SupportEngineUnavailable(reason))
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
