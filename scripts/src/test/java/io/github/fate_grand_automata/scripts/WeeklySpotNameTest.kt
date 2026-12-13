package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.modules.QuestPanel
import io.github.fate_grand_automata.scripts.modules.QuestPanelMatch
import io.github.fate_grand_automata.scripts.weekly.MapView
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// docs/design/0009-weekly-mission-route.md
class WeeklySpotNameTest {
    @Test fun `dash look-alikes and ribbon outline symbols do not matter`() {
        assertEquals("未確認座標X-A", QuestPanelMatch.normalizedSpot("未確認座標Ｘ－Ａ"))
        assertEquals("未確認座標X-A", QuestPanelMatch.normalizedSpot("_ 未確認 座標 XーA ,"))
        assertEquals(QuestPanelMatch.normalizedSpot("ヤガ・ディーヴァール"), QuestPanelMatch.normalizedSpot("ヤガ・ディ-ヴァ-ル"))
    }

    private fun panel(name: String?, spot: String?, cells: Double? = 3.0, free: Boolean = true) =
        QuestPanel(free, null, cells, null, name, spotText = spot)

    @Test fun `quest name stays primary and a different readable name is never overridden`() {
        assertEquals("quest-name", QuestPanelMatch.matchBy(panel("屋敷跡", null), "屋敷跡", "未確認座標Ｘ－Ａ", 1))
        assertNull(QuestPanelMatch.matchBy(panel("爆心地", "未確認座標X-A", 3.0), "屋敷跡", "未確認座標Ｘ－Ａ", 1))
    }

    @Test fun `an unreadable name matches only with spot, single free quest, emblem and cells`() {
        assertEquals("spot-name+cells", QuestPanelMatch.matchBy(panel(null, "未確認座標X-A"), "屋敷跡", "未確認座標Ｘ－Ａ", 1))
        assertNull(QuestPanelMatch.matchBy(panel(null, "未確認座標X-B"), "屋敷跡", "未確認座標Ｘ－Ａ", 1), "different spot")
        assertNull(QuestPanelMatch.matchBy(panel(null, null), "屋敷跡", "未確認座標Ｘ－Ａ", 1), "spot unread")
        assertNull(
            QuestPanelMatch.matchBy(panel(null, "未確認座標X-A"), "屋敷跡", "未確認座標Ｘ－Ａ", 2),
            "two free quests at the spot",
        )
        assertNull(QuestPanelMatch.matchBy(panel(null, "未確認座標X-A"), "屋敷跡", "未確認座標Ｘ－Ａ", 0), "unknown free quest count")
        assertNull(
            QuestPanelMatch.matchBy(panel(null, "未確認座標X-A", free = false), "屋敷跡", "未確認座標Ｘ－Ａ", 1),
            "no Free Quest emblem",
        )
        assertNull(
            QuestPanelMatch.matchBy(panel(null, "未確認座標X-A", cells = 9.0), "屋敷跡", "未確認座標Ｘ－Ａ", 1),
            "name far too wide",
        )
        assertNull(
            QuestPanelMatch.matchBy(panel(null, "未確認座標X-A", cells = null), "屋敷跡", "未確認座標Ｘ－Ａ", 1),
            "no ink measured",
        )
        assertNull(QuestPanelMatch.matchBy(panel(null, "未確認座標X-A"), "屋敷跡", "", 1), "no Atlas spot name")
    }

    @Test fun `a spot-scoped name read matches its own quest and never the sibling`() {
        val panel = QuestPanel(true, 21, 4.97, null, "震える霊峰", nameBySpot = true)
        assertEquals("quest-name-spot", QuestPanelMatch.matchBy(panel, "震える霊峰", "エビフ山", 2))
        assertNull(QuestPanelMatch.matchBy(panel, "大江山盗賊団", "エビフ山", 2), "the sibling target must not match")
    }

    @Test fun `spot scope applies only to spots with two or more distinct free quests`() {
        assertEquals(emptyList(), QuestPanelMatch.spotScoped(emptyList()))
        assertEquals(emptyList(), QuestPanelMatch.spotScoped(listOf("豊穣祈願")))
        assertEquals(emptyList(), QuestPanelMatch.spotScoped(listOf("豊穣祈願", "豊穣祈願")))
        assertEquals(listOf("A", "B"), QuestPanelMatch.spotScoped(listOf("A", "B ")))
    }

    @Test fun `a spot icon just inside the gift box zone is tapped on its visible part`() {
        // docs/design/0009-weekly-mission-route.md
        assertFalse(MapView.isTappable(467.0, 566.0, 1280, 720))
        val point = assertNotNull(MapView.visibleTap(467.0, 566.0, 1280, 720))
        assertTrue(point.y < 560 && 566 - point.y <= MapView.MAX_SHIFT)
        assertTrue(MapView.isTappable(point.x, point.y, 1280, 720))
        assertEquals(467.0, point.x)
    }

    @Test fun `the tap fallback gives up beyond thirty pixels and never moves a tappable spot`() {
        assertNull(MapView.visibleTap(467.0, 640.0, 1280, 720), "icon centre 80 px inside the zone")
        assertNull(MapView.visibleTap(640.0, 360.0, 1280, 720), "already tappable")
        assertNull(MapView.visibleTap(Double.NaN, 100.0, 1280, 720))
    }
}
