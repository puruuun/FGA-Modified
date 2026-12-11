package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.event.StoryChain
import kotlin.test.Test
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class StoryChainTest {
    private val chain69 by lazy { StoryChain.mainChain(WalkFixtures.war9169.oneTime, EventFixtures.kr80476) }
    private val chain92 by lazy { StoryChain.mainChain(WalkFixtures.war9192.oneTime, EventFixtures.kr80534) }

    @Test fun `seventh section part two and the hidden passage are on the main chain`() {
        assertTrue(94098008 in chain69)
        assertTrue(94097611 in chain69)
        assertTrue(94097610 in chain69)
    }

    @Test fun `bonus scenarios are not on the main chain`() {
        listOf(94097901, 94097902, 94097903, 94098004).forEach { assertFalse(it in chain69, "$it") }
        (94143802..94143808).forEach { assertFalse(it in chain92, "$it") }
        assertFalse(94143891 in chain92)
    }

    @Test fun `the epilogue and the final 80534 chapters are on the main chain`() {
        assertTrue(94143712 in chain92)
        assertTrue(94143713 in chain92)
        assertTrue(94143801 in chain92)
        assertTrue(94097625 in chain69)
    }

    @Test fun `every main chain quest is a one-time quest of the war`() {
        assertTrue(WalkFixtures.war9169.oneTime.map { it.id }.containsAll(chain69))
    }
}
