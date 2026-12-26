package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.BodyDecoder
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.CaptureView
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.ChaldeaExport
import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.ParsedResponse
import io.github.fate_grand_automata.scripts.capture.ParsedResponseJson
import io.github.fate_grand_automata.scripts.capture.applyParsed
import io.github.fate_grand_automata.scripts.capture.parse
import io.github.fate_grand_automata.scripts.capture.readLogin
import io.github.fate_grand_automata.scripts.capture.reduce
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.io.TempDir
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.util.IdentityHashMap
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md
class CaptureParserReplayTest {
    @TempDir lateinit var directory: File

    private class Response(val target: String, val payload: ByteArray, val encoding: String?)

    private class Harness(private val root: File) {
        var time = 1_800_000_000L
            private set
        private val capture = File(root, "capture")
        val stored = kotlinAccounts().apply { load(capture) }
        private val runSession = CaptureRunSession()
        private val logs = OutsideLogStore(File(root, "outside-log"))
        private val outside =
            CaptureOutsideSession(stored, logs::add, { time }).apply {
                load(capture)
                setRunning(true)
            }
        private val battles = mutableListOf<CapturedBattle?>()
        private val trace = mutableListOf<String>()
        private var started = false

        fun feed(target: String, body: JsonObject, loadPrevious: Boolean, reduce: (AccountState?) -> AccountState?) {
            time += 60
            val now = time
            val server = CaptureNames.server(target)!!
            if (!started && stored.state(server) != null) {
                runSession.start(true, stored.state(server), stored.currentId(server), server)
                started = true
            }
            stored.recordFriendFields(target, body, now)
            stored.recordSupportListShape(target, body, now)
            val rosterId = stored.friendTarget(target, body)
            val rosterChanged = rosterId != null && stored.applyFriends(rosterId, target, body, now)
            val response = stored.apply(target, body, now, loadPrevious, reduce)
            trace += "${CaptureNames.path(target)} roster=$rosterId/$rosterChanged id=${response?.id} " +
                "previous=${response?.previous?.let(
                    ::digest,
                )} next=${response?.next?.let(::digest)} current=${stored.currentId}"
            if (response != null) {
                runSession.collect(target, body, response.previous, response.next, response.id)
                if (CaptureNames.path(target) == "battle/result" && runSession.collectingFor(response.id) &&
                    (runSession.expectedServer == null || server == runSession.expectedServer)
                ) {
                    battles += CapturedBattle.parse(body, response.previous)
                }
                runCatching { outside.collect(target, response) }.onFailure {
                    trace += "outside failed ${it.javaClass.simpleName}"
                }
            }
            stored.save()
        }

        fun result(server: String): Map<String, String> {
            val out = sortedMapOf<String, String>()
            out["trace"] = trace.joinToString("\n")
            out["battles"] = battles.toString()
            out["battleCount"] = battles.size.toString()
            out["runGains"] = runSession.finish(stored.state(server))
                ?.let { it.copy(battles = it.battles.map { battle -> battle.copy(time = 0) }) }.toString()
            out["outsideOpen"] = outside.openEntries.value.map { it.copy(id = "") }.toString()
            for (id in stored.ids.sorted()) {
                out["state $id"] = stored.stateOf(id)?.let { state ->
                    ByteArrayOutputStream().also(state::writeTo).toString(Charsets.UTF_8)
                }.toString()
                out["chaldea $id"] = stored.stateOf(id)?.let(ChaldeaExport::body).toString()
                out["roster $id"] = stored.roster(id)?.toJson().toString()
                out["summary $id"] = stored.summary(id, time).toString()
            }
            outside.setRunning(false)
            stored.save()
            val ids = LinkedHashMap<String, String>()
            val uuid = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
            root.walkTopDown().filter { it.isFile }.sortedBy {
                it.relativeTo(
                    root,
                ).invariantSeparatorsPath
            }.forEach { file ->
                val name = uuid.replace(file.relativeTo(root).invariantSeparatorsPath) {
                    ids.getOrPut(it.value) { "<id${ids.size}>" }
                }
                out["file $name"] = uuid.replace(file.readText()) { ids.getOrPut(it.value) { "<id${ids.size}>" } }
            }
            return out
        }

        private fun digest(state: AccountState): String = MessageDigest.getInstance("SHA-256")
            .digest(state.toJson().toByteArray()).joinToString("") { "%02x".format(it) }.take(16)
    }

    private fun replayWholeBody(root: File, server: String, responses: List<Response>): Map<String, String> {
        val harness = Harness(root)
        for (r in responses) {
            if (CaptureNames.isAccountPath(r.target) || CaptureNames.server(r.target) == null) continue
            val body = runCatching {
                Json.parseToJsonElement(
                    String(BodyDecoder.decode(r.payload, r.encoding), Charsets.UTF_8),
                ) as? JsonObject
            }.getOrNull() ?: continue
            val loadPrevious = CaptureNames.path(r.target) != "login/top" ||
                !BodyDecoder.decodeStream(
                    r.payload,
                    r.encoding,
                ).use { AccountState.readLogin(it, r.target) }.replacesAccount
            harness.feed(r.target, body, loadPrevious) { AccountState.reduce(it, r.target, body, harness.time) }
        }
        return harness.result(server)
    }

    private fun replayParsed(
        root: File,
        server: String,
        responses: List<Response>,
        parser: ICaptureParser = KotlinCaptureParser(),
    ): Map<String, String> {
        val harness = Harness(root)
        for (r in responses) {
            if (CaptureNames.isAccountPath(r.target) || CaptureNames.server(r.target) == null) continue
            val parsed = parser.parse(r.target, r.payload, r.encoding) ?: continue
            harness.feed(r.target, parsed.view, loadPrevious = !parsed.replacesAccount) {
                AccountState.applyParsed(it, r.target, parsed, harness.time)
            }
        }
        return harness.result(server)
    }

    private fun differences(a: Map<String, String>, b: Map<String, String>): List<String> =
        (a.keys + b.keys).filter { a[it] != b[it] }.map { "$it (${a[it]?.length} vs ${b[it]?.length} chars)" }

    private fun kr(path: String) = "https://${CaptureNames.GAME_HOST}/$path"

    private fun rawDeflate(text: String): ByteArray {
        val out = ByteArrayOutputStream()
        DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use { it.write(text.toByteArray()) }
        return out.toByteArray()
    }

    private fun r(path: String, json: String, deflate: Boolean = false) =
        Response(kr(path), if (deflate) rawDeflate(json) else json.toByteArray(), if (deflate) "deflate" else null)

    private val a = "70001"
    private val b = "70002"

    private fun login(id: String, fruit: Int, exp: Int) =
        """{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],
        "cache":{"replaced":{
          "userGame":[{"userId":"$id","name":"Sample $id","exp":$exp,"qp":1000,"mana":1,"rarePri":1,"freeStone":3,"chargeStone":0,"actMax":140,"actRecoverAt":1800000000}],
          "tblUserGame":[{"userId":"$id","friendPoint":5000,"createdAt":5,"flag":0}],
          "userItem":[{"userId":"$id","itemId":100,"num":$fruit},{"userId":"$id","itemId":6001,"num":5}],
          "userSvt":[{"userId":"$id","id":5001,"svtId":100100,"lv":80},{"userId":"$id","id":5002,"svtId":100300,"lv":70}],
          "userSvtCollection":[{"userId":"$id","svtId":100100,"friendship":10,"friendshipRank":5,"friendshipExceedCount":0},
            {"userId":"$id","svtId":100300,"friendship":0,"friendshipRank":9,"friendshipExceedCount":0},
            {"userId":"$id","svtId":100500,"friendship":40,"friendshipRank":2,"friendshipExceedCount":0}],
          "userQuest":[{"userId":"$id","questId":1,"clearNum":1},{"userId":"$id","questId":2,"clearNum":0}],
          "userEquip":[{"userId":"$id","id":3001,"equipId":1}],
          "userEvent":[{"userId":"$id","eventId":80001,"value":1}],
          "userCommandCode":[{"userId":"$id","id":4001,"commandCodeId":1}],
          "otherUserGame":[{"userId":"99","userName":"Other"}]
        },"serverTime":1800000000}}"""

    private fun slot(deck: Int, svt: Int, ce: Int) =
        """{"supportDeckId":$deck,"classId":1,"svtId":$svt,"lv":90,"treasureDeviceLv":1,
        "skillLv1":10,"skillLv2":9,"skillLv3":8,"appendPassiveSkill":[{"skillId":3001000,"skillLv":10}],
        "equipTarget1":{"svtId":$ce,"limitCount":4,"lv":100},"updatedAt":1799990000,"grandSvt":0}"""

    private fun follower(type: Int, user: String, svt: Int) =
        """{"type":$type,"userId":"$user","userName":"Friend $user","userLv":150,
        "mainSupportDeckIds":[1],"eventSupportDeckIds":[2],"userSvtLeaderHash":[${slot(1, svt, 9400340)}],
        "eventUserSvtLeaderHash":{"2":${slot(2, svt + 100, 9400350)}},
        "userSvtGrandHash":[{"grandGraphId":1,"svtId":100100,"lv":120,"equipTarget1":{"svtId":9400340,"limitCount":4,"lv":100},
          "equipTarget2":{"svtId":9400360},"script":{"equipTarget2SkillChange":1}}],
        "userClassBoardInfo":[{"classBoardBaseId":1,"squareIds":[1,2],"releasedClassIds":[1]}]}"""

    private fun deck(vararg svts: String) = """{"svts":[${svts.joinToString(",")}]}"""

    // docs/design/0027-capture-rust.md
    private fun syntheticSequence(): List<Response> = buildList {
        add(r("login/top", login(a, 10, 100), deflate = true))
        add(
            r(
                "login/top",
                """{"response":[{"nid":"login","resCode":"00"}],"cache":{"replaced":{"userItem":[{"userId":"$a","itemId":100,"num":99}]}}}""",
            ),
        )
        add(r("home/top", """{"response":[{"nid":"home","resCode":"00"}]}"""))
        add(
            r(
                "friend/top",
                """{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{
            "tblFriend":[{"userId":"$a","friendId":"80001","status":3},{"userId":"80001","friendId":"$a","status":3},
              {"userId":"$a","friendId":"80002","status":1},{"userId":"80002","friendId":"$a","status":2}]},
            "updated":{"otherUserGame":[${follower(1, "80001", 100200)},${follower(1, "80002", 100400)}],
              "userGame":[{"userId":"$a","name":"Sample $a"}]},"serverTime":1800000050}}""",
                deflate = true,
            ),
        )
        add(
            r(
                "follower/list",
                """{"response":[{"nid":"follower","resCode":"00"}],"cache":{"updated":{"userFollower":[{"userId":"$a",
            "followerInfo":[${follower(
                    1,
                    "80001",
                    100600,
                )},${follower(2, "90001", 100700)}],"expireAt":1800009999}]},"serverTime":1800000060}}""",
            ),
        )
        add(r("battle/setup", """{"cache":{"updated":{"battle":[{"id":null,"questId":94000201}]}}}"""))
        add(
            r(
                "battle/result",
                """{"response":[{"success":{"resultDropInfos":[{"type":2,"objectId":6001,"num":1}],
            "phaseClearQp":100,"firstClearRewardQp":3000,"oldUserGame":[{"userId":"$a","exp":200}],
            "oldUserSvt":[{"id":5009,"svtId":100500}],
            "myDeck":${deck("""{"id":1,"userSvtId":5009}""")}}}],
            "cache":{"updated":{"tblUserGame":[{"userId":"$a","exp":330,"friendPoint":5000,"createdAt":5,"flag":0}],
              "userSvtCollection":[{"userId":"$a","svtId":100500,"friendship":90,"friendshipRank":3,"friendshipExceedCount":0}]}}}""",
            ),
        )
        add(r("battle/setup", """{"cache":{"updated":{"userBattle":[{"id":null,"questId":94000301}]}}}"""))
        add(r("battle/result", """{"response":[{"success":{"phaseClearQp":2}}]}"""))
        add(
            r(
                "battle/result",
                """{"response":[{"success":{"myDeck":${deck("""{"id":1,"userSvtId":5001,"svtId":100100}""")}}}],
            "cache":{"updated":{"battle":[{"id":21,"questId":94000302}]}}}""",
            ),
        )
        add(
            r(
                "battle/result",
                """{"response":[{"success":{"phaseClearQp":1}}],"cache":{"updated":{"userBattle":[{"id":31,"questId":94000402}]}}}""",
            ),
        )
        add(
            r(
                "battle/setup",
                """{"response":[{"nid":"battle_setup","resCode":"00"}],"cache":{"updated":{
            "userQuest":[{"userId":"$a","questId":94000101,"clearNum":0}],
            "battle":[{"id":11,"questId":94000101,"battleInfo":{"myDeck":${deck(
                    """{"id":1,"userSvtId":5001,"svtId":100100,"initPos":0}""",
                    """{"id":2,"userSvtId":7,"svtId":100200,"initPos":1,"isFollowerSvt":true}""",
                )}}}]}}}""",
            ),
        )
        add(
            r(
                "battle/result",
                """{"response":[{"nid":"battle_result","resCode":"00","success":{
            "resultDropInfos":[{"type":2,"objectId":6001,"num":2},{"type":2,"objectId":1,"num":1000},{"type":1,"objectId":2,"num":1}],
            "phaseClearQp":500,"firstClearRewardQp":0,"oldUserGame":[{"userId":"$a","exp":100}],
            "oldUserSvtCollection":[{"svtId":100100,"friendship":30,"friendshipRank":5}],"oldUserSvt":[],
            "myDeck":${deck(
                    """{"id":1,"userSvtId":5001}""",
                    """{"id":2,"userSvtId":7,"svtId":100200,"isFollowerSvt":true}""",
                )},
            "unread":{"x":1}}}],
            "cache":{"updated":{"userGame":[{"userId":"$a","exp":250}],
              "userSvtCollection":[{"userId":"$a","svtId":100100,"friendship":110,"friendshipRank":5,"friendshipExceedCount":0}],
              "userItem":[{"userId":"$a","itemId":6001,"num":7}],
              "userFollower":[{"followerInfo":[${follower(1, "80001", 100800)}]}]},"serverTime":1800000070}}""",
            ),
        )
        add(
            r(
                "present/list",
                """{"response":[{"nid":"present","resCode":"00"}],"cache":{"updated":{"userPresentBox":[
            {"presentId":1,"giftType":2,"objectId":100,"num":2},{"presentId":2,"giftType":2,"objectId":6001,"num":3}]}}}""",
            ),
        )
        add(
            r(
                "present/receive",
                """{"response":[{"nid":"present_receive","resCode":"00"}],"cache":{
            "deleted":{"userPresentBox":[{"presentId":1}]},
            "updated":{"userItem":[{"userId":"$a","itemId":100,"num":12},{"userId":"$a","itemId":6001,"num":8},{"userId":"$a","itemId":6001,"num":9}]}}}""",
            ),
        )
        add(
            r(
                "gacha/draw",
                """{"response":[{"nid":"gacha","resCode":"00"}],"cache":{"updated":{
            "tblUserGame":[{"userId":"$a","friendPoint":4800,"createdAt":5,"flag":0}],"userSvt":[{"userId":"$a","id":5010,"svtId":100100,"lv":1}]}}}""",
            ),
        )
        add(r("item/recover", """{"cache":{"deleted":{"userItem":[{"userId":"$a","itemId":6001}]}}}"""))
        add(r("login/top", login(b, 3, 7)))
        val keys = mapOf(
            "userGame" to "",
            "userItem" to ",\"itemId\":100,\"num\":1",
            "userSvt" to ",\"id\":5001,\"svtId\":100100",
            "userSvtCollection" to ",\"svtId\":100300,\"friendship\":1",
            "userQuest" to ",\"questId\":2,\"clearNum\":3",
            "userEquip" to ",\"id\":3001,\"equipId\":2",
            "userEvent" to ",\"eventId\":80001,\"value\":2",
            "userCommandCode" to ",\"id\":4001,\"commandCodeId\":2",
        )
        for (path in listOf("home/top", "battle/setup", "battle/result")) {
            for (section in listOf(
                "updated",
                "replaced",
                "deleted",
            )) {
                for ((table, key) in keys) {
                    add(r("login/top", login(b, 3, 7)))
                    add(r(path, """{"cache":{"$section":{"$table":[{"userId":"$a"$key}]}}}"""))
                }
            }
        }
    }

    @Test fun syntheticSequenceGivesTheSameResultsThroughTheView() {
        val responses = syntheticSequence()
        val whole = replayWholeBody(File(directory, "a"), "KR", responses)
        val parsed = replayParsed(File(directory, "b"), "KR", responses)
        assertEquals(emptyList(), differences(whole, parsed))
        assertTrue(whole.keys.any { it.endsWith("support-list-shape-kr.json") }, whole.keys.toString())
        assertTrue(whole.keys.any { it.endsWith("friend-fields.json") })
        assertTrue(whole.getValue("roster $a").contains("80001"))
        assertTrue(whole.getValue("battles").contains("CapturedBond"), whole.getValue("battles"))
        assertTrue(
            whole.getValue("runGains").contains("94000201") && whole.getValue("runGains").contains("94000301"),
            whole.getValue("runGains"),
        )
        assertTrue(whole.keys.any { it.endsWith("outside-log.json") })
        assertEquals(2, whole.keys.count { it.startsWith("chaldea ") })
    }

    // docs/design/0027-capture-rust.md
    @Test fun everyViewPathIsNeededBySyntheticSequence() {
        val responses = syntheticSequence()
        val whole = replayWholeBody(File(directory, "whole"), "KR", responses)
        val unused = mutableListOf<String>()
        var n = 0
        for ((api, paths) in CaptureView.TABLE) {
            for (path in paths) {
                val table = CaptureView.TABLE.mapValues { (key, list) -> if (key == api) list - path else list }
                val result = replayParsed(File(directory, "drop${n++}"), "KR", responses, KotlinCaptureParser(table))
                if (differences(whole, result).isEmpty()) unused += "$api $path"
            }
        }
        assertEquals(emptyList(), unused)
    }

    @Test fun localSamplesGiveTheSameResultsThroughTheView() {
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        assumeTrue(samples != null, "FGA_CAPTURE_SAMPLES is not set")
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        val folders = samples!!.walkTopDown().filter {
            it.isDirectory && it.listFiles()?.any { f -> f.name.endsWith(".meta.json") } == true
        }
            .sortedBy { it.path }.toList()
        val failures = mutableListOf<String>()
        for ((index, folder) in folders.withIndex()) {
            val responses =
                folder.listFiles()!!.filter { it.name.endsWith(".meta.json") }.sortedBy { it.name }.map { meta ->
                    val info = Json.parseToJsonElement(meta.readText()).jsonObject
                    fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
                    Triple(
                        field("status"),
                        meta,
                        Response(
                            "https://${hosts.getValue(field("server")!!)}/${field("path")}",
                            File(folder, meta.name.removeSuffix(".meta.json") + ".body").readBytes(),
                            field("contentEncoding"),
                        ),
                    )
                }
            // app/src/main/java/io/github/fate_grand_automata/capture/ProxyServer.kt
            val delivered = responses.filter { (status, _, r) ->
                status?.toIntOrNull() in 200..299 && r.payload.isNotEmpty()
            }.map { it.third }
            val server = folder.parentFile.name
            val whole = replayWholeBody(File(directory, "local$index-a"), server, delivered)
            val parsed = replayParsed(File(directory, "local$index-b"), server, delivered)
            val diff = differences(whole, parsed)
            val files = whole.keys.filter { it.startsWith("file ") }
            println(
                "REPLAY $server/${folder.name} responses=${responses.size} delivered=${delivered.size} " +
                    "results=${whole.size} " +
                    "files=${files.size} accounts=${whole.keys.count { it.startsWith("state ") }} " +
                    "battles=${whole["battleCount"]} " +
                    "supportShape=${files.count { it.contains("support-list-shape") }} " +
                    "friendFields=${files.count { it.contains("friend-fields") }} " +
                    "rosters=${files.count { it.endsWith("friends.json") }} " +
                    "outsideLog=${files.count { it.endsWith("outside-log.json") }} " +
                    "differences=${diff.size}",
            )
            diff.forEach { println("REPLAY   differs: ${it.replace(Regex("[0-9]{5,}"), "<n>")}") }
            if (diff.isNotEmpty()) failures += "$server/${folder.name}"
        }
        println("REPLAY folders=${folders.size} failed=${failures.size}")
        assertEquals(emptyList(), failures)
    }

    private class RecordedResponse(val stem: String, val status: String?, val response: Response)

    private fun recordedFolders(samples: File): List<Pair<File, List<RecordedResponse>>> {
        val hosts = CaptureNames.HOST_SERVERS.entries.associate { (host, server) -> server to host }
        return samples.walkTopDown().filter {
            it.isDirectory && it.listFiles()?.any { f -> f.name.endsWith(".meta.json") } == true
        }
            .sortedBy { it.path }.toList().map { folder ->
                folder to folder.listFiles()!!.filter {
                    it.name.endsWith(
                        ".meta.json",
                    )
                }.sortedBy { it.name }.map { meta ->
                    val info = Json.parseToJsonElement(meta.readText()).jsonObject
                    fun field(key: String) = (info[key] as? JsonPrimitive)?.contentOrNull
                    val stem = meta.name.removeSuffix(".meta.json")
                    RecordedResponse(
                        stem,
                        field("status"),
                        Response(
                            "https://${hosts.getValue(field("server")!!)}/${field("path")}",
                            File(folder, "$stem.body").readBytes(),
                            field("contentEncoding"),
                        ),
                    )
                }
            }
    }

    private class OutputParser(private val outputs: IdentityHashMap<ByteArray, File>) : ICaptureParser {
        var read = 0
            private set
        var missing = 0
            private set

        override fun parse(target: String, payload: ByteArray, contentEncoding: String?): ParsedResponse? {
            val file = outputs.getValue(payload)
            if (!file.isFile) return null.also { missing++ }
            read++
            return ParsedResponseJson.decode(file.readBytes())
        }
    }

    // #879, docs/design/0027-capture-rust.md
    @Test fun localSamplesGiveTheSameResultsWithTheRustOutput() {
        val samples = System.getenv("FGA_CAPTURE_SAMPLES")?.let(::File)
        val rustOut = System.getenv("FGA_CAPTURE_RUST_OUT")?.let(::File)
        assumeTrue(samples != null && rustOut != null, "FGA_CAPTURE_SAMPLES and FGA_CAPTURE_RUST_OUT are not set")
        val failures = mutableListOf<String>()
        val folders = recordedFolders(samples!!)
        for ((index, entry) in folders.withIndex()) {
            val (folder, recorded) = entry
            val server = folder.parentFile.name
            val delivered = recorded.filter { it.status?.toIntOrNull() in 200..299 && it.response.payload.isNotEmpty() }
            val outputs = IdentityHashMap<ByteArray, File>()
            delivered.forEach {
                outputs[it.response.payload] = File(rustOut!!, "$server/${folder.name}/${it.stem}.golden.json")
            }
            val rust = OutputParser(outputs)
            val responses = delivered.map { it.response }
            val kotlin = replayParsed(File(directory, "rust$index-k"), server, responses)
            val fromRust = replayParsed(File(directory, "rust$index-r"), server, responses, rust)
            val diff = differences(kotlin, fromRust)
            val files = kotlin.keys.filter { it.startsWith("file ") }
            println(
                "RUST REPLAY $server/${folder.name} responses=${recorded.size} delivered=${delivered.size} " +
                    "rustOutputs=${rust.read} " +
                    "rustRefused=${rust.missing} results=${kotlin.size} files=${files.size} " +
                    "accounts=${kotlin.keys.count { it.startsWith("state ") }} " +
                    "battles=${kotlin["battleCount"]} rosters=${files.count { it.endsWith("friends.json") }} " +
                    "outsideLog=${files.count { it.endsWith("outside-log.json") }} differences=${diff.size}",
            )
            diff.forEach { println("RUST REPLAY   differs: ${it.replace(Regex("[0-9]{5,}"), "<n>")}") }
            if (diff.isNotEmpty()) failures += "$server/${folder.name}"
        }
        println("RUST REPLAY folders=${folders.size} failed=${failures.size}")
        assertTrue(folders.isNotEmpty())
        assertEquals(emptyList(), failures)
    }

    private class GoldenRoundTrip : ICaptureParser {
        private val kotlin = KotlinCaptureParser()
        override fun parse(target: String, payload: ByteArray, contentEncoding: String?): ParsedResponse? =
            ParsedResponseJson.decode(
                ParsedResponseJson.encode(kotlin.parse(target, payload, contentEncoding)).toByteArray(Charsets.UTF_8),
            )
    }

    // #879, docs/design/0027-capture-rust.md
    @Test fun aLoneSurrogateInAKeptStringStoresTheSameBytes() {
        val name = "Lone\\ud800Name"
        val responses = listOf(
            r("login/top", login(a, 10, 100).replace("\"Sample $a\"", "\"$name\""), deflate = true),
            r("home/top", """{"cache":{"updated":{"userGame":[{"userId":"$a","name":"$name","exp":150}]}}}"""),
            r(
                "friend/top",
                """{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{
                "tblFriend":[{"userId":"$a","friendId":"80001","status":3},{"userId":"80001","friendId":"$a","status":3},
                  {"userId":"$a","friendId":"80002","status":1},{"userId":"80002","friendId":"$a","status":2}]},
                "updated":{"otherUserGame":[${follower(
                    1,
                    "80001",
                    100200,
                ).replace("\"Friend 80001\"", "\"$name\"")},${follower(1, "80002", 100400)}],
                  "userGame":[{"userId":"$a","name":"Sample $a"}]},"serverTime":1800000050}}""",
                deflate = true,
            ),
            r("battle/setup", """{"cache":{"updated":{"battle":[{"id":null,"questId":94000201}]}}}"""),
            r(
                "battle/result",
                """{"response":[{"success":{"phaseClearQp":100,"oldUserGame":[{"userId":"$a","exp":200,"name":"$name"}]}}],
                "cache":{"updated":{"userGame":[{"userId":"$a","exp":330,"name":"$name"}]}}}""",
            ),
        )
        val kotlin = replayParsed(File(directory, "lone-k"), "KR", responses)
        val roundTrip = replayParsed(File(directory, "lone-r"), "KR", responses, GoldenRoundTrip())
        val diff = differences(kotlin, roundTrip)
        diff.forEach { println("LONE SURROGATE differs: $it") }
        assertEquals(listOf("chaldea $a", "outsideOpen", "summary $a"), diff.map { it.substringBefore(" (") }.sorted())
        assertTrue("Lone?Name" in roundTrip.getValue("summary $a") && "Lone\uD800Name" in kotlin.getValue("summary $a"))
        val fileKeys = kotlin.keys.filter { it.startsWith("file ") }
        assertTrue(
            fileKeys.any { it.endsWith("friends.json") } && fileKeys.any { it.contains("account-state") },
            fileKeys.toString(),
        )
        assertTrue(kotlin.getValue("trace").contains("current=$a"))
        assertEquals(emptyList(), diff.filter { it.startsWith("file ") })
        assertEquals(fileKeys.sorted(), roundTrip.keys.filter { it.startsWith("file ") }.sorted())
        assertTrue(
            fileKeys.all {
                kotlin[it]!!.toByteArray(Charsets.UTF_8).contentEquals(roundTrip[it]!!.toByteArray(Charsets.UTF_8))
            },
        )
        assertTrue(fileKeys.any { "Lone?Name" in kotlin.getValue(it) }, "the stored files hold the name as ?")
        val chaldea = "chaldea $a"
        assertTrue(
            kotlin.getValue(chaldea).toByteArray(Charsets.UTF_8).contentEquals(
                roundTrip.getValue(chaldea).toByteArray(Charsets.UTF_8),
            ),
        )
    }
}
