package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.ScriptLog
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

@ScriptScope
class SupportNpSelection @Inject constructor(
    api: IFgoAutomataApi,
    private val supportPrefs: ISupportPreferences,
    private val reader: SupportNpLevelReader,
) : IFgoAutomataApi by api {
    /** [screen] and [row] only name the reader's diagnostics record. */
    fun check(bounds: SupportBounds, screen: Int = -1, row: Int = -1): Boolean {
        if (!supportPrefs.npLevelCheck) return true
        val required = supportPrefs.minimumNpLevel
        val read = reader.readLevel(bounds, screen, row)
        val detected = read.level
        val matched = required in 1..5 && detected != null && detected in required..5
        messages.log(ScriptLog.SupportNpLevel(required, detected, matched, read.unknownReason))
        return matched
    }
}
