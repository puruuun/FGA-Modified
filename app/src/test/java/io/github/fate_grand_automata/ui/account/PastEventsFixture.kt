package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.EventInfoLoader
import io.github.fate_grand_automata.capture.EventInfoLoaders
import io.github.fate_grand_automata.capture.EventInfoRawTables
import io.github.fate_grand_automata.capture.EventMissionSource
import io.github.fate_grand_automata.capture.RecordsKey
import kotlinx.coroutines.flow.flowOf
import java.io.File
import java.io.InputStream

internal class FakeEventSource(val bodies: MutableMap<String, String> = mutableMapOf()) : EventMissionSource {
    val requests: MutableList<String> = java.util.Collections.synchronizedList(mutableListOf<String>())

    override fun open(path: String): InputStream? {
        requests += path
        return bodies[path]?.toByteArray()?.inputStream()
    }
}

internal object PastEventsFixture {
    const val EVENT = """{"id":5,"name":"five","warIds":[11,12],"missions":[""" +
        """{"id":5001,"name":"mission a","dispNo":1},{"id":5002,"name":"mission b","dispNo":2},""" +
        """{"id":5003,"name":"mission c","dispNo":3}],"rewards":[{"groupId":0,"point":100,"gifts":[]},""" +
        """{"groupId":0,"point":300,"gifts":[]}]}"""
    const val WAR_11 = """{"id":11,"priority":1,"longName":"w","spots":[{"id":1,"name":"s","quests":[""" +
        """{"id":101,"name":"free-a","type":"free","consumeType":"ap","consume":20,"afterClear":"repeatLast",""" +
        """"phases":[1],"flags":["displayLoopmark"]}]}]}"""
    const val WAR_12 = """{"id":12,"priority":2,"longName":"w2","spots":[]}"""
    const val LIST =
        """[{"id":5,"name":"five","type":"eventQuest","startedAt":1000,"endedAt":2000,"warIds":[11,12]}]"""

    const val WAR_EXPORT = """[{"id":11,"spots":[{"id":1,"quests":[{"id":101}]}]},{"id":12,"spots":[]}]"""

    const val LIST_PATH = "export/JP/basic_event.json"
    const val WAR_EXPORT_PATH = "export/JP/nice_war.json"
    val LIST_PATHS = listOf(LIST_PATH, WAR_EXPORT_PATH)
    val DETAIL_PATHS = listOf("nice/JP/event/5", "nice/JP/war/11", "nice/JP/war/12")

    fun source() = FakeEventSource(
        mutableMapOf(
            LIST_PATH to LIST,
            WAR_EXPORT_PATH to WAR_EXPORT,
            "nice/JP/event/5" to EVENT,
            "nice/JP/war/11" to WAR_11,
            "nice/JP/war/12" to WAR_12,
        ),
    )

    fun raw() = EventInfoRawTables(
        """[{"eventId":5,"createdAt":777}]""",
        """[{"eventId":5,"groupId":0,"value":150}]""",
        null,
        """[{"missionId":5001,"missionProgressType":5,"updatedAt":1700000000},""" +
            """{"missionId":5002,"missionProgressType":4,"updatedAt":1700100000}]""",
        """[{"questId":101,"clearNum":42,"questPhase":1}]""",
        null,
        1,
    )

    fun loader(dir: File, source: FakeEventSource, scriptRunning: () -> Boolean = { false }): EventInfoLoader =
        EventInfoLoaders.create(dir, source, scriptRunning)

    fun sourceOf(loader: EventInfoLoader) = pastEventsSource(loader, flowOf(RecordsKey(1, "JP")), { raw() }, { 3000 })
}
