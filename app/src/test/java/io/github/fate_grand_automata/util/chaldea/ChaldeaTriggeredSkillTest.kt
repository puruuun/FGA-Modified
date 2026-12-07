package io.github.fate_grand_automata.util.chaldea

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.zip.GZIPOutputStream
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChaldeaTriggeredSkillTest {
    @TempDir lateinit var cache: File

    private val fixtures = Json.parseToJsonElement(javaClass.getResource("/chaldea/converter-parity.json")!!.readText()).jsonArray
    private fun fixture(name: String) = fixtures.first { it.jsonObject.text("name") == name }.jsonObject

    private fun link(fixture: JsonObject): String {
        val output = ByteArrayOutputStream()
        GZIPOutputStream(output).use { it.write(fixture.getValue("data").toString().toByteArray()) }
        return "https://link.chaldea.center/laplace/share?data=G${Base64.UrlSafe.encode(output.toByteArray())}"
    }

    private fun converter(fixture: JsonObject, skill: suspend (Int) -> JsonObject) = ChaldeaCommandConverter(object : ChaldeaMetadata {
        val metadata = fixture.getValue("metadata").jsonObject
        override suspend fun servant(id: Int) = metadata.getValue("svt-$id").jsonObject
        override suspend fun mysticCode(id: Int) = metadata.getValue("MC-$id").jsonObject
        override suspend fun skill(id: Int) = skill(id)
    })

    private val leaving = fixture("leave-after-np-within-turns-lilith-style")
    private val metadata = leaving.getValue("metadata").jsonObject
    private fun withoutEffects(id: Int) = JsonObject(mapOf("id" to JsonPrimitive(id), "functions" to JsonArray(emptyList())))

    @Test fun `unreadable triggered skills fail the import with the error of the failed read`() = runBlocking {
        val readable = converter(leaving) { metadata.getValue("skill-$it").jsonObject }.convert(link(leaving))
        assertTrue(readable.isNotEmpty())
        val failures = listOf<Pair<Exception, ChaldeaImportError>>(
            IOException("offline") to ChaldeaImportError.NETWORK,
            NoSuchElementException() to ChaldeaImportError.NETWORK,
            ChaldeaImportException(ChaldeaImportError.NETWORK) to ChaldeaImportError.NETWORK,
            ChaldeaImportException(ChaldeaImportError.METADATA, "1") to ChaldeaImportError.METADATA
        )
        for ((failure, error) in failures) {
            assertEquals(error, assertFailsWith<ChaldeaImportException>(failure.toString()) {
                converter(leaving) { throw failure }.convert(link(leaving))
            }.error)
        }
    }

    @Test fun `a triggered skill that is missing deeper in the chain fails the import`() {
        val chain = fixture("trigger-chain-depth-5-followed")
        val chainMetadata = chain.getValue("metadata").jsonObject
        assertEquals(ChaldeaImportError.NETWORK, assertFailsWith<ChaldeaImportException> {
            runBlocking { converter(chain) { if (it == 910003) throw IOException("offline") else chainMetadata.getValue("skill-$it").jsonObject }.convert(link(chain)) }
        }.error)
    }

    @Test fun `cancellation while reading a triggered skill is not swallowed`() {
        assertFailsWith<CancellationException> {
            runBlocking { converter(leaving) { throw CancellationException() }.convert(link(leaving)) }
        }
    }

    @Test fun `each triggered skill is requested once per import even when two party members share it`() = runBlocking {
        val team = leaving.getValue("data").jsonObject.getValue("team").jsonObject
        val onField = team.getValue("onFieldSvts").jsonArray
        val backup = team.getValue("backupSvts").jsonArray
        val twice = JsonObject(team + ("backupSvts" to JsonArray(listOf(backup[0], onField[0], backup[2]))))
        val doubled = JsonObject(leaving + ("data" to JsonObject(leaving.getValue("data").jsonObject + ("team" to twice))))
        val requests = mutableListOf<Int>()
        converter(doubled) { requests.add(it); metadata.getValue("skill-$it").jsonObject }.convert(link(doubled))
        assertTrue(requests.isNotEmpty())
        assertEquals(requests.distinct(), requests)
    }

    @Test fun `skills without a delayed trigger are not requested`() = runBlocking {
        val plain = fixture("np-change-1100900-1")
        val requests = mutableListOf<Int>()
        converter(plain) { requests.add(it); withoutEffects(it) }.convert(link(plain))
        assertEquals(emptyList(), requests)
    }

    @Test fun `skill data is downloaded once and cached by id`() = runBlocking {
        val requests = mutableListOf<Pair<String, Int>>()
        val provider = AtlasChaldeaMetadata(cache) { kind, id -> requests.add(kind to id); """{"id":$id,"functions":[]}""" }
        repeat(2) { assertEquals(891650, provider.skill(891650).int("id")) }
        assertEquals(listOf("skill" to 891650), requests)
        assertTrue(File(cache, "JP-skill-891650.json").exists())
    }

    @Test fun `skill data without functions or with another id is rejected and not cached`() = runBlocking {
        for (body in listOf("""{"id":5}""", """{"id":6,"functions":[]}""")) {
            val provider = AtlasChaldeaMetadata(cache) { _, _ -> body }
            assertEquals(ChaldeaImportError.METADATA, assertFailsWith<ChaldeaImportException> { provider.skill(5) }.error)
        }
        assertEquals(emptyList(), cache.listFiles()!!.toList())
    }

    @Test fun `failed skill download is a network error`() = runBlocking {
        val provider = AtlasChaldeaMetadata(cache) { _, _ -> throw IOException("offline") }
        assertEquals(ChaldeaImportError.NETWORK, assertFailsWith<ChaldeaImportException> { provider.skill(5) }.error)
    }
}
