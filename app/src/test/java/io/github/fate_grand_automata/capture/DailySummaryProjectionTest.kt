package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFails
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class DailySummaryProjectionTest {
    @TempDir lateinit var folder: File
    private val names = GameNameMap(servantData = mapOf(101L to AtlasBasic(101, type = "normal", rarity = 5)))
    private val tables = linkedMapOf(
        "userQuest" to """[{"questId":1,"data":[[1],null,{"k":"[],{}"}]}]""",
        "userGame" to """[{"qp":42,"stone":5}]""",
        "userItem" to """[{"itemId":100,"num":8}]""",
        "userSvt" to """[{"svtId":101,"id":12,"lv":90,"treasureDeviceLv1":3}]""",
        "userSvtCollection" to """[{"svtId":101,"status":2,"friendshipRank":6}]""",
        "userEquip" to """[{"id":12}]""",
    )
    private fun state() = AccountState(tables, "[]", null, 1, 1797188400).toJson()
    private fun project(text: String) = text.byteInputStream().use(AccountState::readSummaryTables)

    @Test fun summaryProjectionKeepsExactlyTheInputsAndMatchesTheFullRow() {
        val text = state()
        val full = AccountState.fromJson(text)
        val selected = project(text)
        assertEquals(tables.keys, full.rawTables.keys)
        assertEquals(setOf("userGame", "userItem", "userSvt", "userSvtCollection"), selected.rawTables.keys)
        val expected = DailySummaryStore.row(full, names)
        assertEquals(8L, expected.items["100"])
        assertEquals(3L, expected.servants?.star5Np)
        assertEquals(expected, DailySummaryStore.row(selected, names))
    }

    @Test fun invalidSkippedTableIsRejectedAndTheNextReadStillWorks() {
        val valid = state()
        val invalid = valid.replace(tables.getValue("userQuest"), """{"broken":1}""")
        assertFails { project(invalid) }
        assertEquals(1797188400L, project(valid).lastUpdateTime)
    }

    @Test fun historyStillRejectsInvalidDatesAndPreservesFutureVersions() {
        val file = File(folder, "history.json")
        val row = DailySummaryStore.row(project(state()), names)
        assertTrue(DailySummaryStore.write(file, row))
        val valid = file.readText()
        val invalid = valid.replace(row.date, "2026-02-30")
        file.writeText(invalid)
        assertFalse(DailySummaryStore.write(file, row))
        assertEquals(invalid, file.readText())
        val future = """{"version":2,"rows":{"unknown":true}}"""
        file.writeText(future)
        assertEquals(DailySummaryRead.Newer, DailySummaryStore.read(file))
        assertFalse(DailySummaryStore.write(file, row))
        assertEquals(future, file.readText())
        file.writeText(valid)
        assertTrue(DailySummaryStore.write(file, row))
        assertEquals(valid, file.readText())
    }
}
