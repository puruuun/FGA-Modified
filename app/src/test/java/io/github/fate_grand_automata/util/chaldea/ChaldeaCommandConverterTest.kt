package io.github.fate_grand_automata.util.chaldea

import io.github.fate_grand_automata.ui.skill_maker.SkillMakerModel
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.DynamicTest.dynamicTest
import org.junit.jupiter.api.TestFactory
import java.io.ByteArrayOutputStream
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ChaldeaCommandConverterTest {
    private val fixtures = Json.parseToJsonElement(
        javaClass.getResource("/chaldea/converter-parity.json")!!.readText(),
    ).jsonArray
    private val user = fixtures.first().jsonObject
    private val userUrl = javaClass.getResource("/chaldea/user-share-url.txt")!!.readText()
    private val reported = Json.parseToJsonElement(
        javaClass.getResource("/chaldea/reported-target-battle.json")!!.readText(),
    ).jsonObject
    private val reportedUrl = javaClass.getResource("/chaldea/reported-target-share-url.txt")!!.readText()

    private fun converter(fixture: JsonObject = user) = ChaldeaCommandConverter(object : ChaldeaMetadata {
        val metadata = fixture.getValue("metadata").jsonObject
        override suspend fun servant(id: Int) = metadata.getValue("svt-$id").jsonObject
        override suspend fun mysticCode(id: Int) = metadata.getValue("MC-$id").jsonObject
        override suspend fun skill(id: Int) = metadata.getValue("skill-$id").jsonObject
    })

    @TestFactory
    fun `matches reference converter and remains editable by the FGA skill maker`() = fixtures.map { entry ->
        val fixture = entry.jsonObject
        dynamicTest(fixture.text("name")!!) {
            runBlocking {
                val actual = converter(fixture).convert(encode(fixture.getValue("data").toString()))
                assertEquals(fixture.text("expected"), actual)
                assertEquals(actual, SkillMakerModel(actual).toString())
            }
        }
    }

    @Test fun `user supplied link produces exactly the supplied command`() = runBlocking {
        assertEquals(15, ChaldeaShare.decode(userUrl).array("actions")!!.size)
        assertEquals("ghi1x31ih3gt2acbdefj654", converter().convert(userUrl))
    }

    private val himiko = Json.parseToJsonElement(
        javaClass.getResource("/chaldea/ptoneother-himiko.json")!!.readText(),
    ).jsonObject

    private fun himikoWithSkill2(vararg functions: Pair<String, String>): JsonObject {
        val metadata = himiko.getValue("metadata").jsonObject
        val svt = metadata.getValue("svt-2801400").jsonObject
        val skills = svt.getValue("skills").jsonArray.toMutableList()
        skills[1] = JsonObject(
            mapOf(
                "id" to skills[1].jsonObject.getValue("id"),
                "functions" to JsonArray(
                    functions.map { (type, target) ->
                        JsonObject(mapOf("funcType" to JsonPrimitive(type), "funcTargetType" to JsonPrimitive(target)))
                    },
                ),
            ),
        )
        val changed = JsonObject(metadata + ("svt-2801400" to JsonObject(svt + ("skills" to JsonArray(skills)))))
        return JsonObject(himiko + ("metadata" to changed))
    }

    private suspend fun convertHimiko(fixture: JsonObject) =
        converter(fixture).convert(encode(fixture.getValue("data").toString()))

    @Test fun `ptOneOther skill takes the ally target from the share data`() = runBlocking {
        assertEquals(himiko.text("expected"), convertHimiko(himiko))
    }

    @Test fun `skill with only ptAll and ptOneOther functions gets the ally target`() = runBlocking {
        val odysseus = himikoWithSkill2(
            "addStateShort" to "ptAll",
            "addStateShort" to "ptAll",
            "addState" to "ptOneOther",
            "addState" to "ptOneOther",
        )
        assertEquals("ce2f5,#,ab2t34,#,dk2t2", convertHimiko(odysseus))
    }

    @Test fun `skill with ptOne and ptOneOther converts as it did with ptOne alone`() = runBlocking {
        val mash = himikoWithSkill2(
            "addState" to "ptOne",
            "gainNp" to "ptOne",
            "hastenNpturn" to "ptOne",
            "addState" to "ptOneOther",
        )
        val ptOneOnly = himikoWithSkill2("addState" to "ptOne", "gainNp" to "ptOne", "hastenNpturn" to "ptOne")
        assertEquals("ce2f5,#,ab2t34,#,dk2t2", convertHimiko(mash))
        assertEquals(convertHimiko(ptOneOnly), convertHimiko(mash))
    }

    @Test fun `skill with only ptAll and self functions gets no ally target`() = runBlocking {
        val noTarget = himikoWithSkill2("addStateShort" to "ptAll", "gainNp" to "self")
        assertEquals("cef5,#,abt34,#,dk2t2", convertHimiko(noTarget))
    }

    @TestFactory
    fun `ignoring targets removes every enemy command while preserving other actions`() = fixtures.map { entry ->
        val fixture = entry.jsonObject
        dynamicTest("ignore targets: ${fixture.text("name")}") {
            runBlocking {
                val actual = converter(
                    fixture,
                ).convert(encode(fixture.getValue("data").toString()), ignoreEnemyTargeting = true)
                assertEquals(fixture.text("expected")!!.replace(Regex("t[123]"), ""), actual)
                assertTrue('t' !in actual)
                assertEquals(actual, SkillMakerModel(actual).toString())
            }
        }
    }

    @Test fun `reported special enemy slot is rejected when targeting is enabled`() = runBlocking {
        assertEquals(13, ChaldeaShare.decode(reportedUrl).array("actions")!!.size)
        assertEquals(
            ChaldeaImportError.TARGETING,
            assertFailsWith<ChaldeaImportException> {
                converter(reported).convert(reportedUrl)
            }.error,
        )
    }

    @Test fun `reported link imports skills and attacks successfully with targeting ignored`() = runBlocking {
        val command = converter(reported).convert(reportedUrl, ignoreEnemyTargeting = true)
        assertEquals("defab1cgix31hgj54", command)
        assertEquals(reported.text("expectedIgnoringTargets"), command)
        assertTrue('t' !in command)
        assertEquals(command, SkillMakerModel(command).toString())
    }

    @Test fun `ignore option is per import and does not leak into later conversions`() = runBlocking {
        val converter = converter()
        assertEquals("ghi1x31ih3gacbdefj654", converter.convert(userUrl, ignoreEnemyTargeting = true))
        assertEquals("ghi1x31ih3gt2acbdefj654", converter.convert(userUrl))
    }

    @Test fun `all special enemy target values are omitted without dropping enemy skills`() = runBlocking {
        val fixture = fixtures.first { it.jsonObject.text("name") == "enemy-target-reuse-and-change" }.jsonObject
        val data = fixture.getValue("data").jsonObject
        for (target in listOf(-10, -1, 0, 1, 2, 3, 4, 5, 99)) {
            val actions = data.array("actions")!!.map { element ->
                val action = element.jsonObject
                JsonObject(
                    action +
                        ("options" to JsonObject(action.obj("options")!! + ("enemyTarget" to JsonPrimitive(target)))),
                )
            }
            val changed = JsonObject(data + ("actions" to JsonArray(actions)))
            assertEquals("ccc4", converter(fixture).convert(encode(changed.toString()), ignoreEnemyTargeting = true))
        }
    }

    @Test fun `ignoring targets still rejects corrupt links and missing order change data`() = runBlocking {
        assertEquals(
            ChaldeaImportError.DATA,
            assertFailsWith<ChaldeaImportException> {
                converter().convert("https://link.chaldea.center/?data=Gbad", ignoreEnemyTargeting = true)
            }.error,
        )
        val data = JsonObject(user.getValue("data").jsonObject - "delegate")
        assertEquals(
            ChaldeaImportError.DATA,
            assertFailsWith<ChaldeaImportException> {
                converter().convert(encode(data.toString()), ignoreEnemyTargeting = true)
            }.error,
        )
    }

    @Test fun `old gzip unpadded URL safe and zlib links preserve the command`() = runBlocking {
        val json = user.getValue("data").toString()
        for ((prefix, gzip) in listOf("G" to true, "" to true, "D" to false, "Z" to false)) {
            assertEquals(user.text("expected"), converter().convert(encode(json, prefix, gzip).trimEnd('=')), prefix)
        }
    }

    @Test fun `unrelated quest stats equipment and result fields do not affect commands`() = runBlocking {
        val data = user.getValue("data").jsonObject
        val changed = JsonObject(
            data + mapOf(
                "quest" to JsonPrimitive("ignored"),
                "options" to JsonArray(emptyList()),
                "isCritTeam" to JsonPrimitive(true),
                "unrelated" to JsonPrimitive("ignored"),
            ),
        )
        assertEquals(user.text("expected"), converter().convert(encode(changed.toString())))
    }

    @Test fun `invalid URLs and missing or ambiguous data are rejected`() {
        for (link in listOf(
            "",
            "not a link",
            "https://link.chaldea.center/laplace/share",
            "file:///tmp/x?data=abc",
            "https://link.chaldea.center/?data=x&data=y",
            "https://link.chaldea.center/?data=%invalid",
        )) {
            assertEquals(
                ChaldeaImportError.LINK,
                assertFailsWith<ChaldeaImportException> {
                    ChaldeaShare.decode(link)
                }.error,
            )
        }
    }

    @Test fun `corrupt compressed data and incomplete battle structures are rejected`() {
        for (link in listOf(
            "https://link.chaldea.center/?data=Gbad",
            encode("[]"),
            encode("{}"),
            encode("{\"actions\":[{}],\"team\":{}}"),
        )) {
            assertEquals(
                ChaldeaImportError.DATA,
                assertFailsWith<ChaldeaImportException> {
                    ChaldeaShare.decode(link)
                }.error,
            )
        }
    }

    @Test fun `formation only links fail before requesting game data`() = runBlocking {
        val data = JsonObject(user.getValue("data").jsonObject + ("actions" to JsonArray(emptyList())))
        val neverFetch = object : ChaldeaMetadata {
            override suspend fun servant(id: Int): JsonObject = error("Must not fetch")
            override suspend fun mysticCode(id: Int): JsonObject = error("Must not fetch")
            override suspend fun skill(id: Int): JsonObject = error("Must not fetch")
        }
        assertEquals(
            ChaldeaImportError.NO_ACTIONS,
            assertFailsWith<ChaldeaImportException> {
                ChaldeaCommandConverter(neverFetch).convert(encode(data.toString()))
            }.error,
        )
    }

    @Test fun `decompression has a fixed output limit`() {
        val oversized = " ".repeat(ChaldeaShare.MAX_JSON_BYTES + 1)
        assertEquals(
            ChaldeaImportError.DATA,
            assertFailsWith<ChaldeaImportException> {
                ChaldeaShare.decode(encode(oversized))
            }.error,
        )
    }

    @Test fun `unknown actions are rejected rather than silently discarded`() = runBlocking {
        val data = user.getValue("data").jsonObject
        val changed = JsonObject(
            data + (
                "actions" to JsonArray(
                    data.array("actions")!! +
                        JsonObject(mapOf("type" to JsonPrimitive("new-action"))),
                )
                ),
        )
        assertEquals(
            ChaldeaImportError.UNSUPPORTED,
            assertFailsWith<ChaldeaImportException> {
                converter().convert(encode(changed.toString()))
            }.error,
        )
    }

    @Test fun `missing exact skill metadata does not produce a partial command`() = runBlocking {
        val metadata = user.getValue("metadata").jsonObject
        val broken = JsonObject(
            metadata.mapValues { (key, value) ->
                if (key == "svt-101300") JsonObject(value.jsonObject + ("skills" to JsonArray(emptyList()))) else value
            },
        )
        val fixture = JsonObject(user + ("metadata" to broken))
        assertEquals(
            ChaldeaImportError.METADATA,
            assertFailsWith<ChaldeaImportException> {
                converter(fixture).convert(userUrl)
            }.error,
        )
    }

    @Test fun `unsupported choice counts are rejected before saving a command`() = runBlocking {
        val fixture = fixtures.first { it.jsonObject.text("name") == "choice-2-with-target" }.jsonObject
        val metadata = fixture.getValue("metadata").toString().replace("\"btn\":[{},{}]", "\"btn\":[{},{},{},{}]")
        val changed = JsonObject(fixture + ("metadata" to Json.parseToJsonElement(metadata)))
        assertEquals(
            ChaldeaImportError.UNSUPPORTED,
            assertFailsWith<ChaldeaImportException> {
                converter(changed).convert(encode(changed.getValue("data").toString()))
            }.error,
        )
    }

    @Test fun `missing order change choices do not silently turn into a master skill`() = runBlocking {
        val data = JsonObject(user.getValue("data").jsonObject - "delegate")
        assertEquals(
            ChaldeaImportError.DATA,
            assertFailsWith<ChaldeaImportException> {
                converter().convert(encode(data.toString()))
            }.error,
        )
    }

    @Test fun `out of range skill positions do not produce commands for another servant`() = runBlocking {
        val data = user.getValue("data").jsonObject
        val action = JsonObject(data.array("actions")!!.first().jsonObject + ("svt" to JsonPrimitive(6)))
        val changed = JsonObject(data + ("actions" to JsonArray(listOf(action))))
        assertEquals(
            ChaldeaImportError.DATA,
            assertFailsWith<ChaldeaImportException> {
                converter().convert(encode(changed.toString()))
            }.error,
        )
    }

    @Test fun `repeated imports have no party state left over from previous conversions`() = runBlocking {
        val converter = converter()
        repeat(3) { assertEquals(user.text("expected"), converter.convert(userUrl)) }
    }

    @Test fun `only the relevant metadata IDs are requested once per import`() = runBlocking {
        val ids = mutableListOf<String>()
        val provider = object : ChaldeaMetadata {
            override suspend fun servant(id: Int): JsonObject {
                ids.add("svt-$id")
                return user.getValue("metadata").jsonObject.getValue("svt-$id").jsonObject
            }
            override suspend fun mysticCode(id: Int): JsonObject {
                ids.add("MC-$id")
                return user.getValue("metadata").jsonObject.getValue("MC-$id").jsonObject
            }
            override suspend fun skill(id: Int): JsonObject {
                ids.add("skill-$id")
                return user.getValue("metadata").jsonObject.getValue("skill-$id").jsonObject
            }
        }
        assertEquals(user.text("expected"), ChaldeaCommandConverter(provider).convert(userUrl))
        assertEquals(setOf("svt-105600", "svt-106000", "svt-101300", "svt-103600", "MC-210"), ids.toSet())
        assertEquals(5, ids.size)
        assertTrue(ids.none { "equip" in it })
    }

    @Test fun `empty first front slot shifts skills and NP to compacted FGA positions`() = runBlocking {
        val team = user.getValue("data").jsonObject.obj("team")!!
        val onField = team.array("onFieldSvts")!!
        val data = teamWithSlots(
            onField = listOf(JsonNull, onField[0], onField[2]),
            backup = listOf(JsonNull, JsonNull, JsonNull),
            actions = listOf(
                skillAction(svt = 0, skill = 0, enemyTarget = 1),
                skillAction(svt = 1, skill = 2, playerTarget = 0),
                npAction(svt = 0),
            ),
        )
        assertEquals("t2af14", converter().convert(encode(data.toString())))
    }

    @Test fun `empty middle front slot maps second compacted index to the third slot servant`() = runBlocking {
        val team = user.getValue("data").jsonObject.obj("team")!!
        val onField = team.array("onFieldSvts")!!
        val data = teamWithSlots(
            onField = listOf(onField[0], JsonNull, onField[2]),
            backup = listOf(JsonNull, JsonNull, JsonNull),
            actions = listOf(
                skillAction(svt = 1, skill = 2, playerTarget = 0),
                npAction(svt = 1),
            ),
        )
        assertEquals("f15", converter().convert(encode(data.toString())))
    }

    @Test fun `order change reserve index stays bound to raw backup slots`() = runBlocking {
        val data = user.getValue("data").jsonObject
        val team = data.obj("team")!!
        val backup = team.array("backupSvts")!!
        val withEmptyFirstBackup = JsonObject(
            data + ("team" to JsonObject(team + ("backupSvts" to JsonArray(listOf(JsonNull, backup[0], JsonNull))))),
        )
        assertEquals(
            ChaldeaImportError.DATA,
            assertFailsWith<ChaldeaImportException> {
                converter().convert(encode(withEmptyFirstBackup.toString()))
            }.error,
        )

        val targetingRawSlot = JsonObject(
            withEmptyFirstBackup + (
                "delegate" to JsonObject(
                    mapOf(
                        "replaceMemberIndexes" to
                            JsonArray(listOf(JsonArray(listOf(JsonPrimitive(2), JsonPrimitive(1))))),
                    ),
                )
                ),
        )
        assertEquals(user.text("expected"), converter().convert(encode(targetingRawSlot.toString())))
    }

    @Test fun `svt index beyond present members after compaction is rejected with DATA`() = runBlocking {
        val team = user.getValue("data").jsonObject.obj("team")!!
        val onField = team.array("onFieldSvts")!!
        for (actions in listOf(listOf(skillAction(svt = 2, skill = 0)), listOf(npAction(svt = 2)))) {
            val data = teamWithSlots(
                onField = listOf(JsonNull, onField[0], onField[1]),
                backup = listOf(JsonNull, JsonNull, JsonNull),
                actions = actions,
            )
            assertEquals(
                ChaldeaImportError.DATA,
                assertFailsWith<ChaldeaImportException> {
                    converter().convert(encode(data.toString()))
                }.error,
            )
        }
    }

    private fun teamWithSlots(
        onField: List<JsonElement>,
        backup: List<JsonElement>,
        actions: List<JsonObject>,
    ): JsonObject {
        val data = user.getValue("data").jsonObject
        val team = data.obj("team")!!
        return JsonObject(
            data + mapOf(
                "team" to JsonObject(
                    team + mapOf(
                        "onFieldSvts" to JsonArray(onField),
                        "backupSvts" to JsonArray(backup),
                    ),
                ),
                "actions" to JsonArray(actions),
            ),
        )
    }

    private fun skillAction(svt: Int, skill: Int, playerTarget: Int? = null, enemyTarget: Int? = null): JsonObject {
        val options = buildMap {
            if (playerTarget != null) put("playerTarget", JsonPrimitive(playerTarget))
            if (enemyTarget != null) put("enemyTarget", JsonPrimitive(enemyTarget))
        }
        return JsonObject(
            mapOf(
                "type" to JsonPrimitive("skill"),
                "svt" to JsonPrimitive(svt),
                "skill" to JsonPrimitive(skill),
                "options" to JsonObject(options),
            ),
        )
    }

    private fun npAction(svt: Int): JsonObject = JsonObject(
        mapOf(
            "type" to JsonPrimitive("attack"),
            "attacks" to JsonArray(
                listOf(
                    JsonObject(
                        mapOf(
                            "svt" to JsonPrimitive(svt),
                            "isTD" to JsonPrimitive(true),
                        ),
                    ),
                ),
            ),
        ),
    )

    private fun encode(json: String, prefix: String = "G", gzip: Boolean = true): String {
        val output = ByteArrayOutputStream()
        val zip = if (gzip) GZIPOutputStream(output) else DeflaterOutputStream(output)
        zip.use { it.write(json.toByteArray()) }
        return "https://link.chaldea.center/laplace/share?data=$prefix${Base64.UrlSafe.encode(output.toByteArray())}"
    }
}
