package io.github.fate_grand_automata.scripts.supportSelection

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.ScriptLog
import io.github.fate_grand_automata.scripts.ScriptNotify
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

@ScriptScope
class SupportScoreSelection @Inject constructor(
    api: IFgoAutomataApi,
    private val supportPrefs: ISupportPreferences,
    private val reader: ISupportScoreReader,
) : IFgoAutomataApi by api {
    companion object {
        /**
         * Servers whose support list shows Grand scores such as "+62/+16". Elsewhere a +16
         * condition could never pass, so the reader ignores it there (0005 D-10). Add a server
         * here once it ships Grand scores.
         *
         * KR is on before it shows any Grand score (owner decision, 2026-12-04, issue #859): the
         * fork follows JP, so a +16 condition on KR finds no support until Grand supports reach it.
         * The KR frames are to be measured then and the reading adjusted in a patch.
         */
        fun showsGrandScore(server: GameServer): Boolean = server is GameServer.Jp || server is GameServer.Kr

        fun matches(scores: SupportScores, checkClass: Boolean, checkGrand: Boolean): Boolean =
            (!checkClass || scores.classScore == 62) &&
                (!checkGrand || (scores.display == SupportScoreDisplay.Compound && scores.grandScore == 16))
    }

    // One notice per run: this selection is scoped to a single script run.
    private var grandIgnoredNoticeShown = false

    /**
     * Pure read within the caller's snapshot, restricted to this candidate's score number.
     *
     * +16 counts only with Grand Servant on: the game shows +16 only for grand servants, and the settings
     * screen and the support list filter already tie it to Grand Servant. A stored config can still hold +16
     * with Grand Servant off (config copy, import, profile copy); asking for it then would match no support
     * and the run would scroll and refresh without end (#870).
     */
    fun check(bounds: SupportBounds, screen: Int = -1, row: Int = -1): Boolean {
        val checkClass = supportPrefs.score62Check
        val grandRequested = supportPrefs.grandScore16Check && supportPrefs.grandServant
        if (grandRequested && !showsGrandScore(prefs.gameServer)) noticeGrandIgnored()
        val checkGrand = grandRequested && showsGrandScore(prefs.gameServer)
        if (!checkClass && !checkGrand) return true
        val scores = reader.read(bounds, checkClass, checkGrand, screen, row)
        val matched = matches(scores, checkClass, checkGrand)
        messages.log(
            ScriptLog.SupportScoreConditions(
                scores.classScore,
                scores.grandScore,
                checkClass,
                checkGrand,
                scores.display.name,
                matched,
                scores.unknownReason,
            ),
        )
        return matched
    }

    private fun noticeGrandIgnored() {
        if (grandIgnoredNoticeShown) return
        grandIgnoredNoticeShown = true
        messages.log(ScriptLog.GrandScoreIgnored(prefs.gameServer.simple))
        messages.notify(ScriptNotify.GrandScoreNotSupported)
    }
}
