package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

/**
 * Whether the preferred support selection can run: its score and NP level conditions are read by the
 * engine alone (issue #811 step 3a), so with one of them on and the engine unavailable the run stops
 * before the support screen is touched (owner, 2026-12-02). With neither on, no engine is asked.
 *
 * A +16 condition on a server without Grand scores is ignored by [SupportScoreSelection], so it needs
 * no engine either. Likewise a +16 condition with Grand Servant off: the game shows +16 only for grand
 * servants, the screen and the filter tie it to Grand Servant, and the run ignores it (#870).
 */
@ScriptScope
class SupportEngineCheck @Inject constructor(
    private val api: IFgoAutomataApi,
    private val supportPrefs: ISupportPreferences,
    private val scoreEngine: SupportScoreEngine,
    private val npLevelEngine: SupportNpLevelEngine,
) {
    private val readsScore: Boolean
        get() = supportPrefs.score62Check ||
            (
                supportPrefs.grandScore16Check && supportPrefs.grandServant &&
                    SupportScoreSelection.showsGrandScore(api.prefs.gameServer)
                )

    /** Why a condition that is on cannot be read, or null when every one can (or none is on). Loads the engine. */
    fun unavailableReason(): String? {
        if (readsScore) scoreEngine.unavailableReason?.let { return it }
        if (supportPrefs.npLevelCheck) npLevelEngine.unavailableReason?.let { return it }
        return null
    }

    /**
     * As [unavailableReason], for a run whose support selection can use the preferred mode: its mode, or its
     * fallback when the mode can fall back (the manual mode never does); null without asking any engine otherwise,
     * since the conditions are read only there.
     */
    fun runUnavailableReason(): String? {
        val mode = supportPrefs.selectionMode
        val usesPreferred = mode == SupportSelectionModeEnum.Preferred ||
            (mode != SupportSelectionModeEnum.Manual && supportPrefs.fallbackTo == SupportSelectionModeEnum.Preferred)
        return if (usesPreferred) unavailableReason() else null
    }
}
