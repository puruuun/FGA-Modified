package io.github.fate_grand_automata.scripts.capture

import kotlin.test.Test
import kotlin.test.assertEquals

class ArchiveSummaryInputTest {
    @Test fun fileFallbackReturnsCoinBalanceLoginAndFriendPointsWithoutQuestHistory() {
        val saved = AccountState(
            mapOf(
                "userLogin" to """[{"totalLoginCount":33}]""",
                "userSvtCoin" to """[{"svtId":100100,"num":5}]""",
                "tblUserGame" to """[{"friendPoint":104}]""",
                "userQuest" to """[{"questId":32}]""",
            ),
            "[]",
            snapshotTime = 10,
            lastUpdateTime = 12,
        )
        val loaded = saved.toJson().byteInputStream().use(AccountState::readSummaryTables)
        assertEquals(setOf("userLogin", "userSvtCoin", "tblUserGame"), loaded.rawTables.keys)
        assertEquals(
            5,
            loaded.tables["userSvtCoin"]!!.single().let {
                (it as kotlinx.serialization.json.JsonObject)["num"].toString().toInt()
            },
        )
    }
}
