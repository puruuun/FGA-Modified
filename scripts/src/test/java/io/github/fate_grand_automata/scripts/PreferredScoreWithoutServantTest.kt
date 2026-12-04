package io.github.fate_grand_automata.scripts

import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.scripts.prefs.ISupportPreferences
import io.github.fate_grand_automata.scripts.supportSelection.AppendSkillSelection
import io.github.fate_grand_automata.scripts.supportSelection.CESelection
import io.github.fate_grand_automata.scripts.supportSelection.FriendSelection
import io.github.fate_grand_automata.scripts.supportSelection.NoblePhantasmSelection
import io.github.fate_grand_automata.scripts.supportSelection.PreferredSupportSelection
import io.github.fate_grand_automata.scripts.supportSelection.ServantSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportBoundsFinder
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreSelection
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionGrandChecker
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionResult
import io.github.lib_automata.Region
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.test.Test

/** The class score (#867): with no preferred servant and no CE, the score check alone picks the support. */
class PreferredScoreWithoutServantTest {
    private class Fixture(vararg scoreRows: Boolean) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val prefs = mockk<ISupportPreferences>(relaxed = true)
        val rows = scoreRows.indices.map { SupportBounds(Region(76, 408 + it * 428, 2356, 428)) }
        val preferred: PreferredSupportSelection

        init {
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { prefs.preferredServants } returns emptyList()
            every { prefs.preferredCEs } returns emptyList()
            every { prefs.preferredNoblePhantasms } returns emptyList()
            every { prefs.score62Check } returns true
            every { prefs.grandServant } returns false
            every { prefs.friendsOnly } returns false
            every { prefs.friendNames } returns emptyList()
            val finder = mockk<SupportBoundsFinder>()
            every { finder.all() } returns rows
            val servants = mockk<ServantSelection>()
            every { servants.check(any(), any()) } returns true
            val ces = mockk<CESelection>()
            every { ces.check(any(), any()) } returns true
            val score = mockk<SupportScoreSelection>()
            rows.forEachIndexed { i, row -> every { score.check(row, any(), any()) } returns scoreRows[i] }
            val np = mockk<SupportNpSelection>()
            every { np.check(any(), any(), any()) } returns true
            val noblePhantasm = mockk<NoblePhantasmSelection>()
            every { noblePhantasm.check(any(), any()) } returns true
            preferred = PreferredSupportSelection(
                prefs, api, finder, mockk(relaxed = true), mockk<SupportSelectionGrandChecker>(relaxed = true), servants, ces,
                mockk<FriendSelection>(relaxed = true),
                mockk<AppendSkillSelection>(relaxed = true).also { every { it.enabled } returns false },
                score, np, noblePhantasm, mockk(relaxed = true)
            )
        }
    }

    @Test
    fun `a support with a class score of 62 is taken with no servant and no CE`() {
        val f = Fixture(false, true)
        assertThat(f.preferred.select()).isEqualTo(SupportSelectionResult.Done)
        verify(exactly = 1) { with(f.api) { f.rows[1].region.click(any()) } }
        verify(exactly = 0) { with(f.api) { f.rows[0].region.click(any()) } }
    }

    @Test
    fun `no support is taken when none has a class score of 62`() {
        val f = Fixture(false, false)
        f.preferred.select()
        verify(exactly = 0) { with(f.api) { f.rows[0].region.click(any()) } }
        verify(exactly = 0) { with(f.api) { f.rows[1].region.click(any()) } }
    }
}
