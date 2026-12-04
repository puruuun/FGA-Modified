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

/** Grand Servant with preferred CEs only (upstream v3088): the grand label decides, no servant is needed. */
class PreferredGrandSelectionTest {
    private class Fixture(grandServant: Boolean, vararg grandRows: Boolean) {
        val api = mockk<IFgoAutomataApi>(relaxed = true)
        val prefs = mockk<ISupportPreferences>(relaxed = true)
        val rows = grandRows.indices.map { SupportBounds(Region(76, 408 + it * 428, 2356, 428)) }
        val grand = mockk<SupportSelectionGrandChecker>()
        val ces = mockk<CESelection>()
        val preferred: PreferredSupportSelection

        init {
            every { api.useSameSnapIn<Any?>(any()) } answers { firstArg<() -> Any?>().invoke() }
            every { prefs.preferredServants } returns emptyList()
            every { prefs.preferredCEs } returns listOf("Black Grail")
            every { prefs.preferredNoblePhantasms } returns emptyList()
            every { prefs.grandServant } returns grandServant
            every { prefs.friendsOnly } returns false
            every { prefs.friendNames } returns emptyList()
            val finder = mockk<SupportBoundsFinder>()
            every { finder.all() } returns rows
            rows.forEachIndexed { i, row -> every { grand.isGrand(row) } returns grandRows[i] }
            val servants = mockk<ServantSelection>()
            every { servants.check(any(), any()) } returns true
            every { ces.check(any(), any()) } returns true
            val score = mockk<SupportScoreSelection>()
            every { score.check(any(), any(), any()) } returns true
            val np = mockk<SupportNpSelection>()
            every { np.check(any(), any(), any()) } returns true
            val noblePhantasm = mockk<NoblePhantasmSelection>()
            every { noblePhantasm.check(any(), any()) } returns true
            preferred = PreferredSupportSelection(
                prefs, api, finder, mockk(relaxed = true), grand, servants, ces, mockk<FriendSelection>(relaxed = true),
                mockk<AppendSkillSelection>(relaxed = true).also { every { it.enabled } returns false },
                score, np, noblePhantasm, mockk(relaxed = true)
            )
        }
    }

    @Test
    fun `grand on with only CEs rejects a non-grand support that has the CE`() {
        val f = Fixture(true, false)
        f.preferred.select()
        verify(exactly = 0) { with(f.api) { f.rows[0].region.click(any()) } }
        verify(exactly = 0) { f.ces.check(any(), any()) }
    }

    @Test
    fun `grand on with only CEs accepts a grand support that has the CE`() {
        val f = Fixture(true, false, true)
        assertThat(f.preferred.select()).isEqualTo(SupportSelectionResult.Done)
        verify(exactly = 1) { with(f.api) { f.rows[1].region.click(any()) } }
        verify(exactly = 0) { with(f.api) { f.rows[0].region.click(any()) } }
    }

    @Test
    fun `grand off never asks the grand check`() {
        val f = Fixture(false, false)
        assertThat(f.preferred.select()).isEqualTo(SupportSelectionResult.Done)
        verify(exactly = 0) { f.grand.isGrand(any()) }
    }
}
