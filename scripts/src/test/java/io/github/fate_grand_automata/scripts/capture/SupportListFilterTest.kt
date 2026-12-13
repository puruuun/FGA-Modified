package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.test.assertTrue

class SupportListFilterTest {
    private fun slot(svt: Long, deck: Int, cls: Int, ce: Long = 0, ce2: Long = 0) =
        """{"supportDeckId":$deck,"classId":$cls,"svtId":$svt,"lv":90,"equipTarget1":{"svtId":$ce,"limitCount":4,"lv":100},"equipTarget2":{"svtId":$ce2}}"""

    private fun hash(set: Map<Pair<Int, Int>, String> = emptyMap()): List<String> =
        (1..3).flatMap { d -> (0..8).map { c -> set[d to c] ?: slot(0, d, c) } }

    private fun friend(
        id: String,
        type: Int = 1,
        main: Map<Pair<Int, Int>, String> = emptyMap(),
        event: Map<Pair<Int, Int>, String> = emptyMap(),
        grand: List<String> = emptyList(),
    ) = """{"type":$type,"userId":"$id","userName":"fictional $id","mainSupportDeckIds":[1,2,3],""" +
        """"eventSupportDeckIds":[4,5,6],""" +
        """"userSvtLeaderHash":[${hash(main).joinToString(",")}],""" +
        """"eventUserSvtLeaderHash":[${hash(event).joinToString(",")}],""" +
        """"userSvtGrandHash":[${grand.joinToString(",")}],"extra":1.50}"""

    private fun body(vararg friends: String) =
        """{"response":[{"resCode":"00"}],"cache":{"updated":{"userFollower":[{"userId":"me","other":7,"followerInfo":[${friends.joinToString(
            ",",
        )}]}],"other":[1,2]},"serverTime":99}}"""

    private val criteria = SupportListCriteria(setOf(100L, 200L))

    private fun run(
        text: String,
        c: SupportListCriteria = criteria,
        encoding: String? = null,
        wire: ByteArray = text.toByteArray(),
    ) = SupportListFilter.apply(wire, encoding, c)

    private fun infos(r: SupportListFiltered, encoding: String? = null): JsonArray {
        val root = Json.parseToJsonElement(String(BodyDecoder.decode(r.wire, encoding))).jsonObject
        return root["cache"]!!.jsonObject["updated"]!!.jsonObject["userFollower"]!!.jsonArray[0].jsonObject[
            "followerInfo",
        ]!!.jsonArray
    }

    private fun gzip(text: String) =
        ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(text.toByteArray()) } }.toByteArray()

    private fun hit(svt: Long = 100, deck: Int = 1, cls: Int = 1, ce: Long = 0, ce2: Long = 0) =
        mapOf((deck to cls) to slot(svt, deck, cls, ce, ce2))

    private fun ids(r: SupportListFiltered, encoding: String? = null) =
        infos(r, encoding).map { it.jsonObject["userId"]!!.jsonPrimitive.content }

    @Test fun nonFriendsAreFilteredLikeFriends() {
        val r = run(
            body(
                friend("f1"),
                friend("n1", type = 2),
                friend("f2", main = hit()),
                friend("n2", type = 2, main = hit()),
            ),
        )!!
        assertEquals(listOf("f2", "n2"), ids(r))
        assertEquals(SupportListCounts(4, 2, 2, 2), r.counts)
    }

    @Test fun followerMatchingInOneDeckClassOrOtherHashStaysWhole() {
        val inEvent = friend("ev", event = hit(200, deck = 3, cls = 8))
        val grandOnly = friend("gr", grand = listOf(realGrand(100)))
        val oneClass = friend("cl", main = hit(100, deck = 3, cls = 0))
        val r = run(body(friend("none"), inEvent, grandOnly, oneClass))!!
        assertEquals(listOf("ev", "gr", "cl"), ids(r))
        assertEquals(listOf(inEvent, grandOnly, oneClass).map { Json.parseToJsonElement(it) }, infos(r).toList())
    }

    @Test fun emptySlotNeverMatches() {
        val c = SupportListCriteria(setOf(0L, 100L))
        // #740
        assertEquals(listOf("e1"), ids(run(body(friend("e1"), friend("e2")), c)!!))
        assertEquals(listOf("a"), ids(run(body(friend("a", main = hit(100)), friend("empty")), c)!!))
    }

    @Test fun nothingToRemoveIsUnchanged() {
        assertNull(run(body(friend("a", main = hit()), friend("n", type = 2, event = hit(200)))))
    }

    @Test fun whenNobodyMatchesTheFirstFollowerStaysWithoutServantsAndOtherKeysStay() {
        val r = run(body(friend("a", main = hit(300)), friend("b", type = 2, main = hit(400))))!!
        assertEquals(listOf("a"), ids(r))
        assertEquals(SupportListCounts(2, 0, 2, 0, placeholderKept = true), r.counts)
        val a = infos(r).single().jsonObject
        val leader = a["userSvtLeaderHash"]!!.jsonArray
        assertEquals(SupportListFilter.blankSlot(Json.parseToJsonElement(slot(300, 1, 1)).jsonObject), leader[1])
        assertTrue(leader.all { it.jsonObject["svtId"]!!.jsonPrimitive.content == "0" })
        val expected = Json.parseToJsonElement(friend("a", main = hit(300))).jsonObject
        assertEquals(expected - "userSvtLeaderHash", a - "userSvtLeaderHash")
        val text = String(r.wire)
        assertTrue(text.contains(""""userFollower":[{"userId":"me","other":7,"followerInfo":[{"type":1,"userId":"a""""))
        assertTrue(text.contains(""""serverTime":99"""))
    }

    @Test fun aSingleJudgedFollowerThatIsAlreadyEmptyLeavesTheResponseUnchanged() {
        val npc = friend("npc", type = 3, main = hit(500))
        val noHash = """{"type":4,"userId":"fixed"}"""
        for (text in listOf(body(friend("a")), body(npc, friend("a"), noHash))) {
            assertNull(run(text), text)
            assertNull(SupportListFilter.filter(Json.parseToJsonElement(text).jsonObject, criteria), text)
        }
    }

    @Test fun twoJudgedFollowersThatAreBothEmptyKeepTheFirst() {
        val r = run(body(friend("a"), friend("b", type = 2)))!!
        assertEquals(listOf("a"), ids(r))
        assertEquals(Json.parseToJsonElement(friend("a")), infos(r).single())
        assertEquals(SupportListCounts(2, 0, placeholderKept = true), r.counts)
    }

    @Test fun keyedLeaderAndEventContainersAreBlankedInThePlaceholder() {
        val kept = """{"type":1,"userId":"k","userSvtLeaderHash":{"1":${slot(300, 1, 1)},"2":${slot(0, 1, 2)}},""" +
            """"eventUserSvtLeaderHash":{"9":${slot(301, 4, 0)}},"userSvtGrandHash":{}}"""
        val r = run(body(kept, friend("b", main = hit(400))))!!
        val out = infos(r).single().jsonObject
        val leader = out["userSvtLeaderHash"]!!.jsonObject
        assertEquals(listOf("1", "2"), leader.keys.toList())
        assertEquals(SupportListFilter.blankSlot(Json.parseToJsonElement(slot(300, 1, 1)).jsonObject), leader["1"])
        assertEquals(Json.parseToJsonElement(slot(0, 1, 2)), leader["2"])
        assertEquals(
            SupportListFilter.blankSlot(Json.parseToJsonElement(slot(301, 4, 0)).jsonObject),
            out["eventUserSvtLeaderHash"]!!.jsonObject["9"],
        )
        assertEquals(Json.parseToJsonElement("{}"), out["userSvtGrandHash"])
        assertTrue(r.counts.placeholderKept)
    }

    @Test fun otherTypesAreKeptUnchangedEvenWhenEveryFriendAndNonFriendIsRemoved() {
        val npc = friend("npc", type = 3)
        val noHash = """{"type":4,"userId":"fixed"}"""
        val r = run(body(friend("a"), npc, friend("b", type = 2), noHash))!!
        // #740
        assertEquals(listOf("a", "npc", "fixed"), ids(r))
        assertEquals(listOf(friend("a"), npc, noHash).map { Json.parseToJsonElement(it) }, infos(r).toList())
        assertEquals(SupportListCounts(4, 2, placeholderKept = true), r.counts)
        assertNull(run(body(npc, noHash)))
    }

    @Test fun missingOrNonIntegerTypeIsKept() {
        val missing = """{"userId":"m","userSvtLeaderHash":[]}"""
        val text = """{"type":"1","userId":"s"}"""
        val dec = """{"type":1.5,"userId":"d"}"""
        val nul = """{"type":null,"userId":"n"}"""
        val r = run(body(friend("a", main = hit(300)), missing, text, dec, nul))!!
        assertEquals(listOf("a", "m", "s", "d", "n"), ids(r))
        assertEquals(listOf(missing, text, dec, nul).map { Json.parseToJsonElement(it) }, infos(r).drop(1))
        assertNull(run(body(missing, text, dec, nul)))
    }

    @Test fun grandSlotsUseCe1AndCe3WhileBondCeStaysOut() {
        fun grand(svt: Long, e1: Long, e2: Long, e3: Long) = realGrand(svt, ce1 = e1, bond = e2, ce3 = e3)
        val c = SupportListCriteria(setOf(100L), setOf(7L))
        val r = run(
            body(
                friend("ce1", grand = listOf(grand(100, 7, 0, 0))),
                friend("ce3", grand = listOf(grand(100, 0, 0, 7))),
                friend("bond", grand = listOf(grand(100, 0, 7, 0))),
                friend("svt", grand = listOf(grand(999, 7, 0, 0))),
            ),
            c,
        )!!
        assertEquals(listOf("ce1", "ce3"), ids(r))
    }

    @Test fun normalSlotsUseCe1AndCe2() {
        val c = SupportListCriteria(setOf(100L), setOf(7L))
        val r = run(
            body(
                friend("c1", main = hit(ce = 7)),
                friend("c2", main = hit(ce2 = 7)),
                friend("no", main = hit(ce = 8, ce2 = 9)),
                friend("wrongSvt", main = hit(999, ce = 7)),
            ),
            c,
        )!!
        assertEquals(listOf("c1", "c2"), ids(r))
    }

    @Test fun hashKeyedByDeckIsReadAndBlankedKeepingItsKeys() {
        val keyed =
            """{"type":1,"userId":"a","userSvtLeaderHash":{"z":${slot(
                999,
                1,
                1,
            )},"a":${slot(100, 1, 2)},"m":${slot(0, 1, 3)}}}"""
        val r = run(body(keyed, friend("b")))!!
        val hash = infos(r)[0].jsonObject["userSvtLeaderHash"]!!.jsonObject
        assertEquals(listOf("z", "a", "m"), hash.keys.toList())
        assertEquals("0", hash["z"]!!.jsonObject["svtId"]!!.jsonPrimitive.content)
        assertEquals(Json.parseToJsonElement(slot(100, 1, 2)), hash["a"])
        assertEquals(Json.parseToJsonElement(slot(0, 1, 3)), hash["m"])
    }

    @Test fun everyOtherKeyIsKeptInOrderWithNumbersAsRead() {
        val r = run(body(friend("a", main = hit()), friend("b")))!!
        val text = String(r.wire)
        assertTrue(
            text.startsWith(
                """{"response":[{"resCode":"00"}],"cache":{"updated":{"userFollower":[{"userId":"me","other":7,"followerInfo":[{"type":1,"userId":"a","userName":"fictional a","mainSupportDeckIds":[1,2,3]""",
            ),
        )
        assertTrue(text.endsWith("""}]}],"other":[1,2]},"serverTime":99}}"""))
        assertTrue(text.contains(""""extra":1.50"""))
        val odd = run(
            body(friend("a", main = hit()), friend("b")).replace(
                """"other":[1,2]""",
                """"other":[1e5,-0,12345678901234567890]""",
            ),
        )!!
        assertTrue(String(odd.wire).contains(""""other":[1e5,-0,12345678901234567890]"""))
    }

    @Test fun aSignKeyIfPresentIsKept() {
        val r = run(body(friend("a", main = hit()), friend("b")).dropLast(1) + ""","sign":"keep-me"}""")!!
        assertTrue(String(r.wire).endsWith(""","sign":"keep-me"}"""))
    }

    @Test fun noCriteriaIsUnchanged() {
        assertNull(run(body(friend("a")), SupportListCriteria(emptySet())))
    }

    @Test fun unknownShapeAndInvalidJsonAreUnchanged() {
        assertNull(run("""{"cache":{"updated":{"userFollower":"x"}}}"""))
        assertNull(run("""{"cache":{}}"""))
        assertNull(run("[1,2]"))
        assertNull(run("not json"))
        assertNull(run(body(friend("a")).dropLast(5)))
    }

    @Test fun unknownEncodingIsUnchanged() {
        assertNull(run(body(friend("a")), encoding = "br"))
        assertNull(run(body(friend("a")), encoding = "gzip, br"))
    }

    @Test fun bodyOverTheWireLimitIsUnchanged() {
        val pad = " ".repeat(SupportListFilter.MAX_WIRE_BYTES)
        assertNull(run(body(friend("a")) + pad))
    }

    @Test fun decodedBodyOverTheLimitIsUnchanged() {
        val text = body(friend("a")) + " ".repeat(SupportListFilter.MAX_DECODED_BYTES)
        val gz = gzip(text)
        assertTrue(gz.size < SupportListFilter.MAX_WIRE_BYTES)
        assertNull(run("", encoding = "gzip", wire = gz))
    }

    @Test fun gzipAndBothDeflateFlavoursAreEncodedAgain() {
        val text = body(friend("a", main = hit()), friend("b"))
        val g = run("", encoding = "gzip", wire = gzip(text))!!
        assertEquals(1, infos(g, "gzip").size)
        for (raw in listOf(false, true)) {
            val d = Deflater(Deflater.DEFAULT_COMPRESSION, raw)
            val wire = ByteArrayOutputStream().also { o ->
                DeflaterOutputStream(o, d).use { it.write(text.toByteArray()) }
            }.toByteArray()
            d.end()
            val r = run("", encoding = "deflate", wire = wire)!!
            assertEquals(1, infos(r, "deflate").size)
            val zlibHeader = (r.wire[0].toInt() and 0x0F) == 8 &&
                (((r.wire[0].toInt() and 0xFF) shl 8) or (r.wire[1].toInt() and 0xFF)) % 31 == 0
            assertEquals(!raw, zlibHeader)
        }
    }

    @Test fun followerWithoutAnyReadableSlotHashLeavesEverythingUnchanged() {
        val good = friend("a", main = hit())
        for (type in listOf(1, 2)) {
            for (shape in listOf(
                """{"type":$type,"userId":"x"}""",
                """{"type":$type,"userId":"x","userSvtLeaderHash":null,"eventUserSvtLeaderHash":"s","userSvtGrandHash":5}""",
            )) {
                assertNull(run(body(good, friend("b"), shape)), shape)
            }
        }
        val empty = """{"type":1,"userId":"x","userSvtLeaderHash":[]}"""
        assertEquals(listOf("a"), ids(run(body(good, empty))!!))
    }

    @Test fun invalidUtf8IsUnchanged() {
        val bytes = body(friend("a", main = hit()), friend("b")).toByteArray()
        val marker = "fictional a".toByteArray()
        val at = String(bytes, Charsets.ISO_8859_1).indexOf("fictional a")
        val broken = bytes.copyOf().also { it[at + marker.size - 1] = 0xFF.toByte() }
        assertNull(run("", wire = broken))
    }

    @Test fun loneSurrogateEscapeIsUnchanged() {
        val text = body(friend("a", main = hit()), friend("b")).replace("fictional a", """x\ud800y""")
        assertNull(run(text))
        assertNull(run(text.replace("""\ud800""", """\udc00""")))
        assertNotNull(run(text.replace("""\ud800""", """😀""")))
    }

    @Test fun duplicateKeysAreUnchanged() {
        val text = body(friend("a", main = hit()), friend("b"))
        assertNull(run(text.replace(""""serverTime":99""", """"serverTime":99,"serverTime":100""")))
        assertNull(run(text.replace(""""type":1,""", """"type":1,"type":2,""")))
        assertNotNull(run(text))
    }

    @Test fun headersBoundToTheOriginalBodyAreNotRewritten() {
        for (name in listOf("ETag", "etag", "Content-MD5", "Digest", "Trailer")) {
            val raw = "HTTP/1.1 200 OK\r\nContent-Length: 5\r\n$name: v\r\n\r\n".toByteArray()
            assertNull(SupportListFilter.rewriteHead(raw, 1), name)
        }
    }

    @Test fun rewriteHeadReplacesLengthAndDropsChunkedKeepingOtherHeaders() {
        val raw =
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nTransfer-Encoding: chunked\r\ncontent-length: 5\r\nContent-Encoding: gzip\r\n\r\n"
                .toByteArray()
        val head = String(assertNotNull(SupportListFilter.rewriteHead(raw, 42)))
        assertEquals(
            "HTTP/1.1 200 OK\r\nContent-Type: application/json\r\nContent-Encoding: gzip\r\nContent-Length: 42\r\n\r\n",
            head,
        )
        assertNull(SupportListFilter.rewriteHead("HTTP/1.1 200 OK\r\nA: b\r\n".toByteArray(), 1))
    }

    private val limitKeys =
        listOf("dispLimitCount", "imageLimitCount", "commandCardLimitCount", "iconLimitCount", "portraitLimitCount")

    private fun realSlot(
        svt: Long,
        deck: Int,
        cls: Int,
        ce: Long = 0,
        jp: Boolean = false,
        user: Long = 555,
        at: Long = 1708036772,
        rich: Boolean = false,
    ): String {
        val parts = mutableListOf<String>()
        parts += if (rich) {
            """"afterTransformSvtInfo":{"svtId":5,"lv":3,"addSkills":[1]}"""
        } else {
            """"afterTransformSvtInfo":null"""
        }
        parts += limitKeys.map { """"$it":4""" }
        parts += """"battleVoice":2,"grandSvt":1"""
        if (jp) parts += """"transformVal":5"""
        parts += """"randomLimitCountTargets":[1,2],"classPassive":[{"id":3}]"""
        parts +=
            """"equipTarget1":{"userId":9,"userSvtId":8,"svtId":$ce,"limitCount":4,"lv":100,"exp":7,"hp":1,"atk":2,"skillId1":3,"skillLv1":4,"skillId2":0,"skillLv2":0,"skillId3":0,"skillLv3":0,"addSkills":[1],"updatedAt":12}"""
        parts +=
            """"commandCode":[{"id":1}],"commandCardParam":[1,2,3,4,5],"appendPassiveSkill":[{"skillId":1}],"script":${if (rich) """{"a":"b","n":1}""" else "{}"},"eventSvtPoint":5,"imagePartsGroupInfo":[1]"""
        parts +=
            """"userId":$user,"supportDeckId":$deck,"classId":$cls,"userSvtId":42,"svtId":$svt,"limitCount":4,"lv":90,"exp":10,"hp":11,"atk":12,"adjustHp":1,"adjustAtk":2"""
        parts +=
            """"skillId1":1,"skillId2":2,"skillId3":3,"skillLv1":10,"skillLv2":10,"skillLv3":10,"treasureDeviceId":5,"treasureDeviceLv":5,"exceedCount":1,"updatedAt":$at"""
        return "{" + parts.joinToString(",") + "}"
    }

    private fun equip(ce: Long, limit: Int = 4, lv: Int = 100) = if (ce == 0L) {
        """{"userId":0,"userSvtId":0,"svtId":0,"limitCount":0,"lv":0,"exp":0,"hp":0,"atk":0,"skillId1":0,"skillLv1":0,"skillId2":0,"skillLv2":0,"skillId3":0,"skillLv3":0,"addSkills":[],"updatedAt":0}"""
    } else {
        """{"userId":9,"userSvtId":8,"svtId":$ce,"limitCount":$limit,"lv":$lv,"exp":7,"hp":1,"atk":2,"skillId1":3,"skillLv1":4,"skillId2":0,"skillLv2":0,"skillId3":0,"skillLv3":0,"addSkills":[],"updatedAt":12}"""
    }

    private fun realGrand(
        svt: Long,
        ce1: Long = 0,
        bond: Long = 0,
        ce3: Long = 0,
        graph: Long = 10001,
        npCharge: Boolean = false,
    ): String {
        val parts = mutableListOf<String>()
        parts += """"afterTransformSvtInfo":null"""
        parts += limitKeys.map { """"$it":4""" }
        parts += """"battleVoice":0,"grandSvt":1,"transformVal":0"""
        parts += """"randomLimitCountTargets":[],"classPassive":[3,4]"""
        parts += """"equipTarget1":${equip(ce1)},"equipTarget2":${equip(bond, lv = 80)},"equipTarget3":${equip(ce3)}"""
        parts += """"commandCode":[],"commandCardParam":[1,2,3,4,5],"appendPassiveSkill":[{"skillId":1,"skillLv":10}]"""
        parts +=
            """"script":{${if (npCharge) """"equipTarget2SkillChange":1,""" else ""}"isSetClassBoardBaseIds":[]},"eventSvtPoint":0,"imagePartsGroupInfo":[]"""
        parts += """"grandGraphId":$graph,"isSetClassBoardBaseIds":[]"""
        parts +=
            """"userId":555,"userSvtId":43,"svtId":$svt,"limitCount":4,"lv":120,"exp":10,"hp":11,"atk":12,"adjustHp":1,"adjustAtk":2"""
        parts +=
            """"skillId1":1,"skillId2":2,"skillId3":3,"skillLv1":10,"skillLv2":10,"skillLv3":10,"treasureDeviceId":5,"treasureDeviceLv":5,"exceedCount":1,"updatedAt":1708036772"""
        return "{" + parts.joinToString(",") + "}"
    }

    private fun serverEmptySlot(
        deck: Int,
        cls: Int,
        jp: Boolean = false,
        user: Long = 555,
        at: Long = 1708036772,
    ): String {
        val parts = mutableListOf<String>()
        parts += """"afterTransformSvtInfo":null"""
        parts += limitKeys.map { """"$it":1""" }
        parts += """"battleVoice":0,"grandSvt":0"""
        if (jp) parts += """"transformVal":0"""
        parts += """"randomLimitCountTargets":[],"classPassive":[]"""
        parts += """"equipTarget1":${equip(0)}"""
        parts +=
            """"commandCode":[],"commandCardParam":[0,0,0,0,0],"appendPassiveSkill":[],"script":{},"eventSvtPoint":0,"imagePartsGroupInfo":[]"""
        parts +=
            """"userId":$user,"supportDeckId":$deck,"classId":$cls,"userSvtId":0,"svtId":0,"limitCount":0,"lv":0,"exp":0,"hp":0,"atk":0,"adjustHp":0,"adjustAtk":0"""
        parts +=
            """"skillId1":0,"skillId2":0,"skillId3":0,"skillLv1":0,"skillLv2":0,"skillLv3":0,"treasureDeviceId":0,"treasureDeviceLv":0,"exceedCount":0,"updatedAt":$at"""
        return "{" + parts.joinToString(",") + "}"
    }

    private fun canonical(text: String) = Json.parseToJsonElement(text).toString()

    private fun realHash(set: Map<Pair<Int, Int>, String>) =
        (1..3).flatMap { d -> (0..8).map { c -> set[d to c] ?: serverEmptySlot(d, c) } }

    private fun realFollower(
        id: String,
        type: Int = 1,
        main: Map<
            Pair<
                Int,
                Int,
                >,
            String,
            > = emptyMap(),
        event: Map<
            Pair<
                Int,
                Int,
                >,
            String,
            > = emptyMap(),
        grand: List<String> = emptyList(),
    ) = """{"type":$type,"userId":"$id","mainSupportDeckIds":[1,2,3],"eventSupportDeckIds":[4,5,6],""" +
        """"userSvtLeaderHash":[${realHash(main).joinToString(",")}],""" +
        """"eventUserSvtLeaderHash":[${realHash(
            event,
        ).joinToString(",")}],"userSvtGrandHash":[${grand.joinToString(",")}]}"""

    private fun slotsOf(follower: kotlinx.serialization.json.JsonElement, key: String) =
        follower.jsonObject[key]!!.jsonArray

    @Test fun blankFormOfAFilledSlotEqualsTheServersEmptySlotFieldForField() {
        val f =
            realFollower("a", main = mapOf((1 to 1) to realSlot(100, 1, 1), (3 to 2) to realSlot(999, 3, 2, ce = 5)))
        val r = run(body(f))!!
        val blanked = slotsOf(infos(r)[0], "userSvtLeaderHash")[2 * 9 + 2]
        assertEquals(canonical(serverEmptySlot(3, 2)), blanked.toString())
    }

    @Test fun afterTransformSvtInfoBecomesNullAndScriptBecomesEmptyWhateverTheFilledSlotHeld() {
        val f = realFollower(
            "a",
            main = mapOf((1 to 1) to realSlot(100, 1, 1), (2 to 3) to realSlot(999, 2, 3, rich = true)),
        )
        val blanked = slotsOf(infos(run(body(f))!!)[0], "userSvtLeaderHash")[9 + 3].jsonObject
        assertEquals("null", blanked["afterTransformSvtInfo"].toString())
        assertEquals("{}", blanked["script"].toString())
        assertEquals(canonical(serverEmptySlot(2, 3)), blanked.toString())
    }

    @Test fun jpOnlyKeysAreBlankedByTheTypeRule() {
        val keep = realSlot(100, 1, 1, jp = true)
        val jpOther = realSlot(999, 1, 2, jp = true, user = 77, at = 5)
        val f = realFollower("a", main = mapOf((1 to 1) to keep, (1 to 2) to jpOther))
        val out = infos(run(body(f))!!)[0]
        assertEquals(
            canonical(serverEmptySlot(1, 2, jp = true, user = 77, at = 5)),
            slotsOf(out, "userSvtLeaderHash")[2].toString(),
        )
        assertEquals("0", slotsOf(out, "userSvtLeaderHash")[2].jsonObject["transformVal"].toString())
    }

    private fun firstFollower(r: kotlinx.serialization.json.JsonObject) =
        r["cache"]!!.jsonObject["updated"]!!.jsonObject[
            "userFollower",
        ]!!.jsonArray[0].jsonObject["followerInfo"]!!.jsonArray[0].jsonObject

    @Test fun aKeptFollowersNonMatchingGrandEntriesAreRemovedAndTheMatchingOneIsTheReceivedObject() {
        val grand = listOf(
            realGrand(100, ce1 = 7),
            realGrand(999, ce3 = 8, bond = 9, graph = 10002, npCharge = true),
            realGrand(998, graph = 10003),
        )
        val f = realFollower(
            "a",
            main = mapOf((1 to 1) to realSlot(100, 1, 1), (1 to 2) to realSlot(999, 1, 2)),
            grand = grand,
        )
        val root = Json.parseToJsonElement(body(f, realFollower("b"))).jsonObject
        val before = firstFollower(root)
        val out = firstFollower(SupportListFilter.filter(root, criteria)!!.first)
        val list = out["userSvtGrandHash"]!!.jsonArray
        assertEquals(1, list.size)
        assertSame(before["userSvtGrandHash"]!!.jsonArray[0], list[0])
        assertEquals("0", out["userSvtLeaderHash"]!!.jsonArray[2].jsonObject["svtId"]!!.toString())
    }

    @Test fun aKeptFollowersGrandListKeyedBySeatKeepsOnlyTheMatchingKeys() {
        val keyed =
            """{"type":1,"userId":"a","userSvtLeaderHash":[${realSlot(
                100,
                1,
                1,
            )},${realSlot(999, 1, 2)}],"userSvtGrandHash":{"1":${realGrand(999)},"2":${realGrand(100)}}}"""
        val root = Json.parseToJsonElement(body(keyed, realFollower("b"))).jsonObject
        val out = firstFollower(SupportListFilter.filter(root, criteria)!!.first)
        val hash = out["userSvtGrandHash"]!!.jsonObject
        assertEquals(listOf("2"), hash.keys.toList())
        assertSame(firstFollower(root)["userSvtGrandHash"]!!.jsonObject["2"], hash["2"])
    }

    @Test fun nonMatchingGrandEntriesAloneAreRemovedFromTheKeptFollowers() {
        val a = realFollower(
            "a",
            main = mapOf((1 to 1) to realSlot(100, 1, 1)),
            grand = listOf(realGrand(999), realGrand(998, ce1 = 7)),
        )
        val b =
            realFollower("b", type = 2, main = mapOf((2 to 3) to realSlot(200, 2, 3)), grand = listOf(realGrand(997)))
        val r = run(body(a, b))!!
        assertEquals(listOf("a", "b"), ids(r))
        for (info in infos(r)) assertEquals(JsonArray(emptyList()), info.jsonObject["userSvtGrandHash"])
        assertEquals(SupportListCounts(2, 2, 5, 2), r.counts)
        assertNull(
            run(
                body(
                    realFollower(
                        "a",
                        main = mapOf((1 to 1) to realSlot(100, 1, 1)),
                        grand = listOf(realGrand(100), realGrand(200)),
                    ),
                ),
            ),
        )
    }

    @Test fun aFollowerWhoseOnlyMatchIsAGrandEntryStaysWithItsNormalSlotsBlankedAndOnlyThatGrandEntry() {
        val grand = listOf(realGrand(999), realGrand(100))
        val f = realFollower(
            "a",
            main = mapOf((1 to 1) to realSlot(999, 1, 1)),
            event = mapOf((2 to 2) to realSlot(998, 2, 2)),
            grand = grand,
        )
        val root = Json.parseToJsonElement(body(f, realFollower("b"))).jsonObject
        val (filtered, counts) = SupportListFilter.filter(root, criteria)!!
        val out = firstFollower(filtered)
        assertEquals(canonical(serverEmptySlot(1, 1)), out["userSvtLeaderHash"]!!.jsonArray[1].toString())
        assertEquals(canonical(serverEmptySlot(2, 2)), out["eventUserSvtLeaderHash"]!!.jsonArray[9 + 2].toString())
        val list = out["userSvtGrandHash"]!!.jsonArray
        assertEquals(1, list.size)
        assertSame(firstFollower(root)["userSvtGrandHash"]!!.jsonArray[1], list[0])
        assertEquals(SupportListCounts(2, 1, 4, 1), counts)
    }

    @Test fun aFollowerWithNoMatchAnywhereIsRemovedGrandEntriesAndAll() {
        val gone = realFollower(
            "gone",
            main = mapOf((1 to 1) to realSlot(999, 1, 1)),
            grand = listOf(realGrand(998), realGrand(997)),
        )
        val stays = realFollower("stays", main = mapOf((1 to 1) to realSlot(100, 1, 1)), grand = listOf(realGrand(996)))
        val r = run(body(gone, stays))!!
        assertEquals(listOf("stays"), ids(r))
        assertEquals(SupportListCounts(2, 1, 5, 1), r.counts)
        assertEquals(JsonArray(emptyList()), infos(r)[0].jsonObject["userSvtGrandHash"])
    }

    @Test fun anOddGrandEntryLeavesTheWholeResponseUnchanged() {
        val c = SupportListCriteria(setOf(100L), setOf(7L))
        val changing =
            realFollower("ok", main = mapOf((1 to 1) to realSlot(100, 1, 1, ce = 7), (1 to 2) to realSlot(999, 1, 2)))
        val gone = realFollower("gone", main = mapOf((1 to 1) to realSlot(998, 1, 1)))
        assertNotNull(
            run(
                body(
                    changing,
                    gone,
                    realFollower(
                        "g",
                        main = mapOf((1 to 1) to realSlot(100, 1, 1, ce = 7)),
                        grand = listOf(realGrand(100)),
                    ),
                ),
                c,
            ),
        )
        val odd = listOf(
            "5",
            "null",
            realGrand(100).replace(
                """"svtId":100,"limitCount":4,"lv":120""",
                """"svtId":"100","limitCount":4,"lv":120""",
            ),
            realGrand(100).replace(
                """"svtId":100,"limitCount":4,"lv":120""",
                """"svtId":1.5,"limitCount":4,"lv":120""",
            ),
            realGrand(100).replace(""""equipTarget1":${equip(0)}""", """"equipTarget1":"x""""),
            realGrand(100).replace(""""equipTarget1":${equip(0)}""", """"equipTarget1":{"svtId":"7"}"""),
        )
        for (entry in odd) {
            assertTrue(entry != realGrand(100), entry)
            val g = realFollower(
                "g",
                main = mapOf((1 to 1) to realSlot(100, 1, 1, ce = 7)),
                grand = listOf(realGrand(999), entry),
            )
            assertNull(run(body(changing, gone, g), c), entry)
        }
    }

    @Test fun grandEntriesOfAFriendOnlyListsNonFriendLeaveWithIt() {
        val c = SupportListCriteria(friendsOnly = true)
        val friend = realFollower("f", grand = listOf(realGrand(999)))
        val other = realFollower("o", type = 2, grand = listOf(realGrand(100)))
        val r = run(body(friend, other), c)!!
        assertEquals(listOf("f"), ids(r))
    }

    @Test fun matchingAndAlreadyEmptySlotsStayTheOriginalObjects() {
        val f = realFollower(
            "a",
            main = mapOf((2 to 4) to realSlot(100, 2, 4), (2 to 5) to realSlot(999, 2, 5)),
            event = mapOf((1 to 0) to realSlot(200, 1, 0)),
        )
        val root = Json.parseToJsonElement(body(f, realFollower("b"))).jsonObject
        fun follower(r: kotlinx.serialization.json.JsonObject) = r["cache"]!!.jsonObject["updated"]!!.jsonObject[
            "userFollower",
        ]!!.jsonArray[0].jsonObject["followerInfo"]!!.jsonArray[0].jsonObject
        val before = follower(root)
        val out = follower(SupportListFilter.filter(root, criteria)!!.first)
        for (key in listOf("userSvtLeaderHash", "eventUserSvtLeaderHash")) {
            val was = before[key]!!.jsonArray
            val now = out[key]!!.jsonArray
            for (i in was.indices) {
                val blanked = was[i].jsonObject["svtId"]!!.jsonPrimitive.content == "999"
                if (blanked) {
                    assertEquals("0", now[i].jsonObject["svtId"]!!.jsonPrimitive.content)
                } else {
                    assertSame(
                        was[i],
                        now[i],
                        "$key $i",
                    )
                }
            }
        }
        assertEquals(before["mainSupportDeckIds"], out["mainSupportDeckIds"])
        assertEquals(before["userId"], out["userId"])
    }

    @Test fun aCeSvtIdThatIsNotAPlainIntegerLeavesEverythingUnchanged() {
        val c = SupportListCriteria(setOf(100L), setOf(7L))
        val ok =
            realFollower("ok", main = mapOf((1 to 1) to realSlot(100, 1, 1, ce = 7), (1 to 2) to realSlot(999, 1, 2)))
        for (bad in listOf("\"7\"", "7.5", "null", "true", "[7]")) {
            val slot = realSlot(100, 1, 1, ce = 8).replace(
                """"equipTarget1":{"userId":9,"userSvtId":8,"svtId":8""",
                """"equipTarget1":{"userId":9,"userSvtId":8,"svtId":$bad""",
            )
            assertNull(run(body(ok, realFollower("x", main = mapOf((1 to 1) to slot))), c), bad)
        }
        val notObject = realSlot(100, 1, 1).replace(""""equipTarget1":{""", """"equipTarget1":"x","unused":{""")
        assertNull(run(body(ok, realFollower("y", main = mapOf((1 to 1) to notObject))), c))
        val unread = realSlot(999, 1, 3).replace(
            """"svtId":0,"limitCount":4,"lv":100""",
            """"svtId":"9400000","limitCount":4,"lv":100""",
        )
        assertNotNull(run(body(ok, realFollower("z", main = mapOf((1 to 3) to unread))), c))
    }

    @Test fun aMissingOrNullCeTargetHasNoCeAndTheSlotIsBlanked() {
        val c = SupportListCriteria(setOf(100L), setOf(7L))
        val ok = realFollower("ok", main = mapOf((1 to 1) to realSlot(100, 1, 1, ce = 7)))
        val noTarget = realSlot(100, 1, 2).replace(Regex(""""equipTarget1":\{[^}]*\[[^\]]*\][^}]*\},"""), "")
        val nullTarget = realSlot(100, 1, 3).replace(
            Regex(""""equipTarget1":\{[^}]*\[[^\]]*\][^}]*\},"""),
            """"equipTarget1":null,""",
        )
        assertTrue("equipTarget1" !in noTarget && """"equipTarget1":null""" in nullTarget)
        val f = realFollower(
            "a",
            main = mapOf((1 to 1) to realSlot(100, 1, 1, ce = 7), (1 to 2) to noTarget, (1 to 3) to nullTarget),
        )
        val out = slotsOf(infos(run(body(f, ok), c)!!)[0], "userSvtLeaderHash")
        assertEquals("0", out[2].jsonObject["svtId"]!!.toString())
        assertEquals("0", out[3].jsonObject["svtId"]!!.toString())
        assertEquals("100", out[1].jsonObject["svtId"]!!.toString())
    }

    @Test fun aKeptFollowerKeepsAll27SlotsInOrder() {
        val f = realFollower(
            "a",
            main =
            mapOf((1 to 1) to realSlot(100, 1, 1), (2 to 2) to realSlot(999, 2, 2), (3 to 8) to realSlot(998, 3, 8)),
        )
        val out = infos(run(body(f))!!)[0]
        val slots = slotsOf(out, "userSvtLeaderHash")
        assertEquals(27, slots.size)
        assertEquals(
            (1..3).flatMap { d -> (0..8).map { c -> d to c } },
            slots.map {
                it.jsonObject[
                    "supportDeckId",
                ]!!.jsonPrimitive.content.toInt() to it.jsonObject["classId"]!!.jsonPrimitive.content.toInt()
            },
        )
        assertEquals(27, slotsOf(out, "eventUserSvtLeaderHash").size)
    }

    @Test fun servantAndCeBothHaveToMatchInOneSlot() {
        val c = SupportListCriteria(setOf(100L), setOf(7L))
        val both = realSlot(100, 1, 1, ce = 7)
        val servantOnly = realSlot(100, 1, 2, ce = 8)
        val ceOnly = realSlot(999, 1, 3, ce = 7)
        val f = realFollower("a", main = mapOf((1 to 1) to both, (1 to 2) to servantOnly, (1 to 3) to ceOnly))
        val out = slotsOf(infos(run(body(f), c)!!)[0], "userSvtLeaderHash")
        assertEquals(Json.parseToJsonElement(both), out[1])
        assertEquals(canonical(serverEmptySlot(1, 2)), out[2].toString())
        assertEquals(canonical(serverEmptySlot(1, 3)), out[3].toString())
        val none = realFollower("x", main = mapOf((1 to 2) to servantOnly, (1 to 3) to ceOnly))
        assertEquals(listOf("a"), ids(run(body(f, none), c)!!))
    }

    @Test fun countsFollowersAndFilledSlotsBeforeAndAfter() {
        val a = realFollower(
            "a",
            main = mapOf((1 to 1) to realSlot(100, 1, 1), (1 to 2) to realSlot(999, 1, 2)),
            event = mapOf((1 to 1) to realSlot(998, 1, 1)),
        )
        val b = realFollower("b", type = 2, main = mapOf((1 to 1) to realSlot(997, 1, 1)))
        val npc = realFollower("n", type = 3, main = mapOf((1 to 1) to realSlot(996, 1, 1)))
        val r = run(body(a, b, npc))!!
        assertEquals(SupportListCounts(3, 2, 4, 1), r.counts)
        assertEquals(listOf("a", "n"), ids(r))
    }

    @Test fun otherTypesKeepTheirNonMatchingSlots() {
        val npc = realFollower("n", type = 3, main = mapOf((1 to 1) to realSlot(996, 1, 1)))
        val a = realFollower(
            "a",
            main = mapOf((1 to 1) to realSlot(100, 1, 1)),
            event = mapOf((1 to 2) to realSlot(999, 1, 2)),
        )
        val r = run(body(a, npc))!!
        assertEquals(Json.parseToJsonElement(npc), infos(r)[1])
    }

    @Test fun aSlotThatIsNotAnObjectOrHasNoIntegerSvtIdLeavesEverythingUnchanged() {
        val good = realFollower("a", main = mapOf((1 to 1) to realSlot(999, 1, 1)))
        for (bad in listOf(
            "5",
            "null",
            "\"x\"",
            """{"supportDeckId":1}""",
            """{"svtId":"100"}""",
            """{"svtId":1.5}""",
            """{"svtId":null}""",
        )) {
            val f = """{"type":1,"userId":"x","userSvtLeaderHash":[$bad]}"""
            assertNull(run(body(good, f)), bad)
        }
    }

    @Test fun nothingToChangeIsUnchangedEvenWithFilledSlots() {
        val f = realFollower("a", main = mapOf((1 to 1) to realSlot(100, 1, 1), (1 to 2) to realSlot(200, 1, 2)))
        assertNull(run(body(f, realFollower("b", type = 2, event = mapOf((2 to 2) to realSlot(100, 2, 2))))))
    }

    private fun follow(r: SupportListFiltered, id: String) =
        infos(r).first { it.jsonObject["userId"]!!.jsonPrimitive.content == id }.jsonObject

    private fun noServants(f: kotlinx.serialization.json.JsonObject) =
        listOf("userSvtLeaderHash", "eventUserSvtLeaderHash").all { key ->
            f[key]!!.jsonArray.all { it.jsonObject["svtId"]!!.jsonPrimitive.content == "0" }
        }

    @Test fun aFollowWithNoMatchStaysBlankedAtItsPositionAndTypesOneAndTwoAreFiltered() {
        val missed = realFollower("s", type = 5, main = mapOf((1 to 1) to realSlot(300, 1, 1)))
        val r = run(
            body(
                realFollower("a", main = mapOf((1 to 1) to realSlot(100, 1, 1))),
                realFollower("n", type = 2, main = mapOf((1 to 1) to realSlot(300, 1, 1))),
                missed,
            ),
        )!!
        assertEquals(listOf("a", "s"), ids(r))
        assertEquals(canonical(serverEmptySlot(1, 1)), slotsOf(infos(r)[1], "userSvtLeaderHash")[1].toString())
        assertTrue(noServants(follow(r, "s")))
        assertEquals(SupportListCounts(3, 1, 3, 1, followsBlanked = 1), r.counts)
    }

    @Test fun aFollowWithAMatchKeepsItsMatchingSlotsAndBlanksTheRest() {
        val keep = realSlot(100, 1, 1)
        val f = realFollower("s", type = 5, main = mapOf((1 to 1) to keep, (1 to 2) to realSlot(300, 1, 2)))
        val r = run(body(f, realFollower("x", main = mapOf((1 to 1) to realSlot(300, 1, 1)))))!!
        assertEquals(listOf("s", "x"), ids(r))
        val leader = slotsOf(infos(r)[0], "userSvtLeaderHash")
        assertEquals(Json.parseToJsonElement(keep), leader[1])
        assertEquals(canonical(serverEmptySlot(1, 2)), leader[2].toString())
        assertEquals(SupportListCounts(2, 1, 3, 1, placeholderKept = true), r.counts)
    }

    @Test fun threeAndTenFollowsWithMixedMatchesAllStayInOrder() {
        for (n in listOf(3, 10)) {
            val follows = (0 until n).map { i ->
                realFollower("s$i", type = 5, main = mapOf((1 to 1) to realSlot(if (i % 2 == 0) 100 else 300, 1, 1)))
            }
            val text = body(
                realFollower("a", main = mapOf((1 to 1) to realSlot(100, 1, 1))),
                *follows.toTypedArray(),
                realFollower("z", type = 2, main = mapOf((1 to 1) to realSlot(300, 1, 1))),
            )
            val r = run(text)!!
            assertEquals(listOf("a") + (0 until n).map { "s$it" }, ids(r))
            assertEquals(n, infos(r).count { it.jsonObject["type"]!!.jsonPrimitive.content == "5" })
            assertEquals((0 until n).filter { it % 2 == 1 }.size, r.counts.followsBlanked)
            assertEquals(1 + n - r.counts.followsBlanked, r.counts.followersAfter)
        }
    }

    @Test fun friendsOnlyNeverLeavesAFollowOut() {
        val c = SupportListCriteria(setOf(100L), friendsOnly = true)
        val r = run(
            body(
                friend("f", main = hit()),
                friend("n", type = 2, main = hit()),
                friend("s", type = 5, main = hit()),
                friend("t", type = 5, main = hit(300)),
            ),
            c,
        )!!
        assertEquals(listOf("f", "s", "t"), ids(r))
        assertTrue(noServants(follow(r, "t")))
        assertEquals(SupportListCounts(4, 2, 4, 2, followsBlanked = 1), r.counts)
    }

    @Test fun noTypeOneOrTwoMatchKeepsThePlaceholderEvenWithFollowsPresent() {
        val first = friend("a", main = hit(300))
        val r = run(body(friend("s", type = 5, main = hit()), first, friend("b", type = 2, main = hit(300))))!!
        assertEquals(listOf("s", "a"), ids(r))
        assertTrue(r.counts.placeholderKept)
        assertTrue(noServants(follow(r, "a")))
        assertEquals(SupportListCounts(3, 1, 3, 1, placeholderKept = true), r.counts)
    }

    @Test fun aListOfOnlyFollowsNeedsNoPlaceholder() {
        val r = run(body(friend("s", type = 5, main = hit(300)), friend("t", type = 5, main = hit(301))))!!
        assertEquals(listOf("s", "t"), ids(r))
        assertEquals(false, r.counts.placeholderKept)
        assertEquals(SupportListCounts(2, 0, 2, 0, followsBlanked = 2), r.counts)
    }

    @Test fun aFollowWithGrandEntriesOnJpStaysWhetherOrNotItMatches() {
        val grandOn = SupportListCriteria(setOf(100L), grandServant = true)
        val hit = realFollower(
            "h",
            type = 5,
            main = mapOf((1 to 1) to realSlot(300, 1, 1)),
            grand = listOf(realGrand(100), realGrand(998, graph = 10002)),
        )
        val miss =
            realFollower("m", type = 5, main = mapOf((1 to 1) to realSlot(100, 1, 1)), grand = listOf(realGrand(999)))
        val r = run(
            body(
                realFollower("a", main = mapOf((1 to 1) to realSlot(300, 1, 1)), grand = listOf(realGrand(100))),
                hit,
                miss,
            ),
            grandOn,
        )!!
        assertEquals(listOf("a", "h", "m"), ids(r))
        assertEquals(
            listOf(Json.parseToJsonElement(realGrand(100))),
            follow(r, "h")["userSvtGrandHash"]!!.jsonArray.toList(),
        )
        assertEquals(0, follow(r, "m")["userSvtGrandHash"]!!.jsonArray.size)
        assertTrue(noServants(follow(r, "m")))
        assertEquals(1, r.counts.followsBlanked)
    }

    @Test fun anUnknownShapeInsideAFollowPassesTheResponseUnchanged() {
        val odd = realFollower("s", type = 5, main = mapOf((1 to 1) to realSlot(300, 1, 1))).replace(
            """"svtId":300""",
            """"svtId":"300"""",
        )
        assertNull(run(body(realFollower("a", main = mapOf((1 to 1) to realSlot(300, 1, 1))), odd)))
        val oddGrand = realFollower("s", type = 5, main = mapOf((1 to 1) to realSlot(300, 1, 1))).replace(
            """"userSvtGrandHash":[]""",
            """"userSvtGrandHash":5""",
        )
        assertNull(run(body(realFollower("a", main = mapOf((1 to 1) to realSlot(100, 1, 1))), oddGrand)))
    }

    @Test fun typesThreeFourAndSevenArePassedAsReceived() {
        val t3 = friend("t3", type = 3, main = hit(500))
        val t7 = friend("t7", type = 7, main = hit(501))
        val t4 = """{"type":4,"userId":"t4"}"""
        val r = run(body(friend("a", main = hit(300)), t3, t4, t7, friend("k", main = hit())))!!
        assertEquals(listOf("t3", "t4", "t7", "k"), ids(r))
        assertEquals(listOf(t3, t4, t7).map { Json.parseToJsonElement(it) }, infos(r).toList().subList(0, 3))
        assertNull(run(body(t3, t4, t7)))
    }

    @Test fun countsOfAListWithTypesOneTwoFiveAndThree() {
        val npc = friend("npc", type = 3, main = hit(500))
        val r = run(
            body(
                friend("f", main = hit()),
                friend("n", type = 2, main = hit(300)),
                friend("s", type = 5, main = hit(300)),
                npc,
            ),
        )!!
        assertEquals(listOf("f", "s", "npc"), ids(r))
        assertEquals(SupportListCounts(4, 2, 3, 1, followsBlanked = 1), r.counts)
    }
}
