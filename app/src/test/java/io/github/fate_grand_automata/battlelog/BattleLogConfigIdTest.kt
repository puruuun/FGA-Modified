package io.github.fate_grand_automata.battlelog

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull

@OptIn(ExperimentalSerializationApi::class)
class BattleLogConfigIdTest {
    @TempDir
    lateinit var directory: File

    private val storage get() = FileBattleLogStorage(directory)
    private val index get() = File(directory, "battle-log/index.json")

    private fun oldFormat(entry: BattleLogEntry): String {
        val full = Json { encodeDefaults = true }.encodeToString(entry)
        val parsed = Json.parseToJsonElement(full) as JsonObject
        return JsonObject(parsed - "configId").toString()
    }

    @Test
    fun anOldIndexWithoutConfigIdStillReads() {
        index.parentFile.mkdirs()
        index.writeText("[" + oldFormat(battleLogFixture("old")) + "]")

        val read = assertNotNull(storage.readIndex())

        assertEquals(1, read.size)
        assertEquals("old", read[0].id)
        assertNull(read[0].configId)
    }

    @Test
    fun aConfigIdSurvivesWritingAndReading() {
        storage.writeIndex(listOf(battleLogFixture("new").copy(configId = "cfg-1")))

        assertEquals("cfg-1", assertNotNull(storage.readIndex())[0].configId)
    }

    @Test
    fun anEntryWithoutConfigIdWritesNoKeyForOldAppsToTripOver() {
        storage.writeIndex(listOf(battleLogFixture("plain")))

        assertFalse(index.readText().contains("configId"))
    }

    @Test
    fun aReaderThatKnowsNothingAboutConfigIdReadsANewIndex() {
        storage.writeIndex(listOf(battleLogFixture("new").copy(configId = "cfg-1")))

        val element = Json.parseToJsonElement(index.readText())
        val withoutKey = (element as kotlinx.serialization.json.JsonArray).map {
            JsonObject((it as JsonObject) + ("futureKey" to JsonPrimitive(1)))
        }
        index.writeText(kotlinx.serialization.json.JsonArray(withoutKey).toString())

        assertEquals("new", assertNotNull(storage.readIndex())[0].id)
    }

    @Test
    fun snapshotCarriesTheConfigIdOfTheRun() {
        assertNull(battleLogFixture("snap").configId)
        assertEquals("cfg-9", battleLogFixture("snap", configId = "cfg-9").configId)
    }
}
