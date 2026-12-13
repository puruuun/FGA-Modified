package io.github.fate_grand_automata.capture

import org.junit.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class EventMissionProgressReaderTest {
    private fun raw(missions: String = "[]", details: String? = null, quests: String? = null, time: Long = 1000) =
        EventMissionRawTables(missions, details, quests, time)

    @Test
    fun missingMissionTableIsNoAccountState() {
        assertNull(eventMissionAccount(null, emptySet()))
    }

    @Test
    fun questPhasesAreReadAsTheFurthestPhasePerQuest() {
        val a = eventMissionAccount(
            raw(
                quests = """[{"questId":20,"clearNum":0,"questPhase":2},{"questId":20,"clearNum":0,"questPhase":3},""" +
                    """{"questId":21,"clearNum":1}]""",
            ),
            setOf(20, 21),
        )
        assertNotNull(a)
        assertEquals(mapOf(20 to 3, 21 to 0), a.progress.questPhases)
    }

    @Test
    fun missionStatesAreReadWithStatesFourAndFive() {
        val a = eventMissionAccount(
            raw(
                """[{"missionId":1,"missionProgressType":4},{"missionId":2,"missionProgressType":5},{"missionId":3,"missionProgressType":3}]""",
            ),
            emptySet(),
        )
        assertNotNull(a)
        assertEquals(mapOf(1 to 4, 2 to 5, 3 to 3), a.progress.missionStates)
        assertEquals(1000L, a.snapshotTime)
    }

    @Test
    fun otherTablesMissingGiveEmptyMapsNotNoState() {
        val a = eventMissionAccount(raw("""[{"missionId":1,"missionProgressType":4}]"""), setOf(5))
        assertNotNull(a)
        assertTrue(a.progress.conditionProgress.isEmpty())
        assertTrue(a.progress.questClears.isEmpty())
    }

    @Test
    fun stringAndNumberFieldsMixed() {
        val a = eventMissionAccount(
            raw(
                missions =
                """[{"missionId":"11","missionProgressType":"4"},{"missionId":12,"missionProgressType":5}]""",
                details =
                """[{"conditionDetailId":"7","progressNum":"9","missionTargetId":1},{"conditionDetailId":8,"progressNum":2}]""",
                quests = """[{"questId":"20","clearNum":"3","questPhase":1},{"questId":21,"clearNum":1}]""",
            ),
            setOf(20, 21),
        )
        assertNotNull(a)
        assertEquals(mapOf(11 to 4, 12 to 5), a.progress.missionStates)
        assertEquals(mapOf(7 to 9, 8 to 2), a.progress.conditionProgress)
        assertEquals(mapOf(20 to 3, 21 to 1), a.progress.questClears)
    }

    @Test
    fun sharedDetailIdTakesTheLargestProgress() {
        val a = eventMissionAccount(
            raw(
                details =
                """[{"conditionDetailId":7,"progressNum":4,"missionTargetId":1},{"conditionDetailId":7,"progressNum":9,"missionTargetId":2},{"conditionDetailId":7,"progressNum":6,"missionTargetId":3}]""",
            ),
            emptySet(),
        )
        assertNotNull(a)
        assertEquals(mapOf(7 to 9), a.progress.conditionProgress)
    }

    @Test
    fun onlyWantedQuestsAreKept() {
        val a = eventMissionAccount(
            raw(quests = """[{"questId":1,"clearNum":5},{"questId":2,"clearNum":6},{"questId":3,"clearNum":0}]"""),
            setOf(2, 3),
        )
        assertNotNull(a)
        assertEquals(mapOf(2 to 6, 3 to 0), a.progress.questClears)
    }

    @Test
    fun rowsWithoutIdsAreSkippedAndDamagedTextKeepsRowsBeforeIt() {
        val a = eventMissionAccount(
            raw(
                """[{"missionProgressType":4},{"missionId":5,"missionProgressType":4},{"missionId":6,"missionProgressType":""",
            ),
            emptySet(),
        )
        assertNotNull(a)
        assertEquals(mapOf(5 to 4), a.progress.missionStates)
    }
}
