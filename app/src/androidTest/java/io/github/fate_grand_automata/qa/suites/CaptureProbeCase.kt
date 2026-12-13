package io.github.fate_grand_automata.qa.suites

import android.os.SystemClock
import android.util.Log
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.capture.RustCaptureNative
import io.github.fate_grand_automata.capture.RustCaptureParser
import io.github.fate_grand_automata.qa.NativeProbe
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.ParsedResponse
import io.github.fate_grand_automata.scripts.capture.ParsedResponseJson
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import java.util.zip.GZIPOutputStream

// #879, docs/design/0027-capture-rust.md
internal fun runCaptureProbeCase(
    test: String,
    runner: io.github.fate_grand_automata.qa.SupportDeviceTestRunner,
): JSONObject {
    if (test == "captureStateTiming") return runCaptureStateProbe(test, runner)
    if (!NativeProbe.loaded) {
        val reason = NativeProbe.skipReason()
        Log.w(CAPTURE_TAG, "$test: skipped, $reason")
        return JSONObject().put("test", test).put("skipped", reason)
    }
    val rust = RustCaptureParser(BuildConfig.NATIVE_READER, RustCaptureNative)
    check(rust.available()) { "the capture engine is unavailable: ${rust.unavailable.value}" }
    val actual = when (test) {
        "captureParseMatchesKotlin" -> matchesKotlin(rust)
        "captureParseTiming" -> timing(rust)
        else -> error("Unknown capture probe $test")
    }
    Log.i(CAPTURE_TAG, "$test: $actual")
    return actual.put("test", test)
}

internal const val CAPTURE_TAG = "FgaCaptureProbe"
internal const val ROUNDS = 5
internal const val BATTLE_ROWS = 60

internal class Body(val name: String, val path: String, val json: String, val encoding: String?) {
    val target = "https://${CaptureNames.GAME_HOST}/$path"
    val payload: ByteArray = encode(json.toByteArray(Charsets.UTF_8), encoding)
}

internal fun encode(bytes: ByteArray, encoding: String?): ByteArray = when (encoding) {
    null -> bytes

    "gzip" -> ByteArrayOutputStream().also { out -> GZIPOutputStream(out).use { it.write(bytes) } }.toByteArray()

    "zlib" -> ByteArrayOutputStream().also { out -> DeflaterOutputStream(out).use { it.write(bytes) } }.toByteArray()

    "deflate" -> ByteArrayOutputStream().also { out ->
        DeflaterOutputStream(out, Deflater(Deflater.DEFAULT_COMPRESSION, true)).use { it.write(bytes) }
    }.toByteArray()

    else -> error(encoding)
}

internal fun home(n: Int) = """{"response":[{"nid":"home","resCode":"00"}],"cache":{"updated":{"userItem":[""" +
    (1..n).joinToString(",") { """{"userId":"7001","itemId":$it,"num":${it * 3}}""" } +
    """]},"serverTime":1800000000}}"""

internal fun login(servants: Int) =
    """{"response":[{"nid":"login","resCode":"00","success":{"addFriendPoint":0}}],"cache":{"replaced":{""" +
        """"userGame":[{"userId":"7001","name":"Probe","exp":100,"qp":1000,"freeStone":3,"actMax":140,""" +
        """"actRecoverAt":1800000000}],""" +
        """"userItem":[{"userId":"7001","itemId":100,"num":10}],"userSvt":[""" +
        (1..servants).joinToString(",") {
            """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it % 400},"lv":${it % 120},"exp":${it * 37},""" +
                """"limitCount":4,""" +
                """"skillLv1":10,"skillLv2":9,"skillLv3":8,"treasureDeviceLv1":1,"hp":${1000 + it},"atk":${900 + it},"createdAt":1700000000}"""
        } +
        """]},"serverTime":1800000000}}"""

internal fun follower(user: Int) =
    """{"userId":"$user","userName":"Friend $user","userLv":150,"mainSupportDeckIds":[1],""" +
        """"userSvtLeaderHash":[""" + (1..8).joinToString(",") { deck ->
            """{"supportDeckId":$deck,"classId":$deck,"svtId":${100100 + user % 300},"lv":90,"treasureDeviceLv":1,""" +
                """"skillLv1":10,""" +
                """"skillLv2":9,"skillLv3":8,"appendPassiveSkill":[{"skillId":3001000,"skillLv":10}],""" +
                """"equipTarget1":{"svtId":9400340,"limitCount":4,"lv":100},"updatedAt":1799990000}"""
        } + "]}"

internal fun friendTop(friends: Int) =
    """{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{"tblFriend":[""" +
        (1..friends).joinToString(",") { """{"userId":"7001","friendId":"${80000 + it}","status":3}""" } +
        """]},"updated":{"otherUserGame":[""" + (1..friends).joinToString(",") { follower(80000 + it) } +
        """],"userGame":[{"userId":"7001","name":"Probe"}]},"serverTime":1800000050}}"""

internal fun battleResult(rows: Int) =
    """{"response":[{"nid":"battle_result","resCode":"00","success":{"battleResult":1,"phaseClearQp":1500,""" +
        """"firstClearRewardQp":0,"resultDropInfos":[""" +
        (1..rows).joinToString(",") {
            """{"type":1,"objectId":${6500 + it},"num":${1 + it % 3},"limitCount":0,"lv":0,"rarity":0,"isRare":false,"originalNum":1}"""
        } +
        """],"oldUserGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000000,"qp":1000,"actMax":140,""" +
        """"actRecoverAt":1800000000}],""" +
        """"oldUserSvtCollection":[""" +
        (1..6).joinToString(",") {
            """{"userId":"7001","svtId":${100100 + it},"friendship":${1000 * it},"friendshipRank":5,"status":1}"""
        } +
        """],"oldUserSvt":[""" +
        (1..6).joinToString(",") {
            """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it},"lv":90,"exp":${it * 37},"limitCount":4}"""
        } +
        """],"myDeck":{"svts":[""" +
        (1..6).joinToString(",") {
            """{"id":$it,"userSvtId":${5000 + it},"userSvtEquipIds":[${9000 + it}],"isFollowerSvt":false,"npcFollowerSvtId":0}"""
        } +
        """]}}}],"cache":{"updated":{"userItem":[""" +
        (1..rows).joinToString(",") { """{"userId":"7001","itemId":${6500 + it},"num":${it * 3}}""" } +
        """],"userSvt":[""" +
        (1..6).joinToString(",") {
            """{"userId":"7001","id":${5000 + it},"svtId":${100100 + it},"lv":90,"exp":${it * 41},"limitCount":4,"hp":${10000 + it},"atk":${9000 + it}}"""
        } +
        """],"userQuest":[{"userId":"7001","questId":94000001,"questPhase":1,"clearNum":10,"challengeNum":10,""" +
        """"isEternalOpen":false,"keyCountRemain":0}],""" +
        """"userGame":[{"userId":"7001","name":"Probe","lv":150,"exp":1000100,"qp":2500,"actMax":140,"actRecoverAt":1800000300}]},"serverTime":1800000000}}"""

private fun same(rust: ParsedResponse?, kotlin: ParsedResponse?): Boolean = rust == kotlin

private fun matchesKotlin(rust: RustCaptureParser): JSONObject {
    val kotlin = KotlinCaptureParser()
    val bodies = listOf(
        Body("identity", "home/top", home(20), null),
        Body("gzip", "home/top", home(20), "gzip"),
        Body("zlib-deflate", "home/top", home(20), "zlib"),
        Body("raw-deflate", "home/top", home(20), "deflate"),
        Body("login-top", "login/top", login(50), "deflate"),
        Body("friend-top", "friend/top", friendTop(20), "deflate"),
        Body("refused", "home/top", """{"cache":{"updated":""", null),
    )
    val results = JSONArray()
    val differ = mutableListOf<String>()
    for (body in bodies) {
        val fromRust = rust.parse(body.target, body.payload, body.encoding?.let { if (it == "zlib") "deflate" else it })
        val fromKotlin =
            kotlin.parse(body.target, body.payload, body.encoding?.let { if (it == "zlib") "deflate" else it })
        val equal = same(fromRust, fromKotlin)
        if (!equal) differ += body.name
        results.put(JSONObject().put("body", body.name).put("parsed", fromRust != null).put("equal", equal))
    }
    check(bodies.single { it.name == "refused" }.let { rust.parse(it.target, it.payload, null) } == null) {
        "the refused body parsed"
    }
    check(differ.isEmpty()) { "Rust and Kotlin differ on $differ" }
    return JSONObject().put("bodies", results)
}

private fun <T> rounds(verify: (T) -> Unit, block: () -> T): List<Double> {
    verify(block())
    return (1..ROUNDS).map { _ ->
        val started = SystemClock.elapsedRealtimeNanos()
        val result = block()
        val millis = (SystemClock.elapsedRealtimeNanos() - started) / 1_000_000.0
        verify(result)
        millis
    }
}

internal fun median(millis: List<Double>): Double = millis.sorted()[millis.size / 2]

private fun timing(rust: RustCaptureParser): JSONObject {
    val kotlin = KotlinCaptureParser()
    val bodies = listOf(
        Body("login-top-5mb", "login/top", login(26_500), "deflate"),
        Body("friend-top-13mb", "friend/top", friendTop(6_000), "deflate"),
        Body("battle-result-typical", "battle/result", battleResult(BATTLE_ROWS), "deflate"),
    )
    val results = JSONArray()
    for (body in bodies) {
        val decoded = body.json.toByteArray(Charsets.UTF_8).size
        val path = CaptureNames.path(body.target)
        val reference = checkNotNull(kotlin.parse(body.target, body.payload, body.encoding))
        val reply =
            checkNotNull(RustCaptureNative.parse(path, body.payload, body.encoding)) { "${body.name}: no reply" }
        val callMs = rounds({ check(it != null && it.contentEquals(reply)) { "${body.name}: reply changed" } }) {
            RustCaptureNative.parse(path, body.payload, body.encoding)
        }
        val decodeMs = rounds({ check(same(it, reference)) { "${body.name}: the decoded reply differs" } }) {
            ParsedResponseJson.decode(reply)
        }
        val decodeStringMs = rounds({ check(same(it, reference)) { "${body.name}: the decoded string differs" } }) {
            ParsedResponseJson.decode(String(reply, Charsets.UTF_8))
        }
        val rustMs = rounds({ check(it != null && same(it, reference)) { "${body.name}: Rust and Kotlin differ" } }) {
            rust.parse(body.target, body.payload, body.encoding)
        }
        val kotlinMs = rounds({ check(same(it, reference)) { "${body.name}: Kotlin changed" } }) {
            kotlin.parse(body.target, body.payload, body.encoding)
        }
        results.put(
            JSONObject().put("body", body.name).put("decodedBytes", decoded).put("payloadBytes", body.payload.size)
                .put("replyBytes", reply.size)
                .put("rustCallMs", JSONArray(callMs)).put("rustCallMedianMs", median(callMs))
                .put("replyDecodeMs", JSONArray(decodeMs)).put("replyDecodeMedianMs", median(decodeMs))
                .put("replyDecodeStringMs", JSONArray(decodeStringMs)).put(
                    "replyDecodeStringMedianMs",
                    median(decodeStringMs),
                )
                .put("rustMs", JSONArray(rustMs)).put("rustMedianMs", median(rustMs))
                .put("kotlinMs", JSONArray(kotlinMs)).put("kotlinMedianMs", median(kotlinMs)),
        )
    }
    return JSONObject().put("bodies", results)
}
