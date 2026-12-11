package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.weekly.AtlasWeekly
import io.github.fate_grand_automata.scripts.weekly.RouteQuest
import kotlin.test.Test
import kotlin.test.assertEquals

class EventQuestLevelTest {
    private fun phase(name: String) = checkNotNull(javaClass.getResource("/event/walk/$name")).readText()

    private fun base(id: Int, ap: Int) = RouteQuest(id, 9169, 9169, "c", "s", "q", ap, "event", "repeatLast")

    @Test fun `phase reads recommendLv and bond`() {
        val q = AtlasWeekly.phase(base(94097715, 40), phase("quest-jp-94097715-1.json"))
        assertEquals("90++", q.recommendLv)
        assertEquals(1318, q.bond)
    }

    @Test fun `phase keeps the input level and bond when the file has none`() {
        val json = """{"id":1,"warId":2,"stages":[]}"""
        val q = AtlasWeekly.phase(base(1, 0).copy(warId = 2, recommendLv = "90+", bond = 7), json)
        assertEquals("90+", q.recommendLv)
        assertEquals(7, q.bond)
    }
}
