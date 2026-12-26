package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountRouting
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.KotlinCaptureParser
import io.github.fate_grand_automata.scripts.capture.bodyUserId
import io.github.fate_grand_automata.scripts.capture.friendOwner
import io.github.fate_grand_automata.scripts.capture.hasFollowerInfo
import io.github.fate_grand_automata.scripts.capture.update
import io.github.fate_grand_automata.scripts.util.replaceFile
import kotlinx.serialization.json.JsonObject
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.File
import kotlin.test.Test
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

// docs/qa/capture-c2-speed.md, scripts/src/test/java/io/github/fate_grand_automata/scripts/capture/CaptureTimingBodies.kt
class CaptureC2FriendSpeedTest {
    private val now = 1_800_000_100L
    private val warmUp = 5
    private val rounds = 5
    private val friends = 6000

    private fun follower(user: Int, type: Int?, updatedAt: Long) = """{${type?.let {
        "\"type\":$it,"
    } ?: ""}"userId":"$user","userName":"Friend $user","userLv":150,"mainSupportDeckIds":[1],""" +
        """"userSvtLeaderHash":[""" + (1..8).joinToString(",") { deck ->
            """{"supportDeckId":$deck,"classId":$deck,"svtId":${100100 + user % 300},"lv":90,""" +
                """"treasureDeviceLv":1,"skillLv1":10,""" +
                """"skillLv2":9,"skillLv3":8,"appendPassiveSkill":[{"skillId":3001000,"skillLv":10}],""" +
                """"equipTarget1":{"svtId":9400340,"limitCount":4,"lv":100},"updatedAt":$updatedAt}"""
        } + "]}"

    private fun friendTop() = """{"response":[{"nid":"friend","resCode":"00"}],"cache":{"replaced":{"tblFriend":[""" +
        (1..friends).joinToString(",") { """{"userId":"7001","friendId":"${80000 + it}","status":3}""" } +
        """]},"updated":{"otherUserGame":[""" +
        (1..friends).joinToString(",") { follower(80000 + it, null, 1799990000) } +
        """],"userGame":[{"userId":"7001","name":"Probe"}]},"serverTime":1800000050}}"""

    private fun followerList() = """{"response":[{"nid":"follower_list","resCode":"00"}],""" +
        """"cache":{"updated":{"userFollower":[{"followerInfo":[""" +
        (1..20).joinToString(",") { follower(80000 + it * 250, 1, 1799999000) } +
        """]}]},"serverTime":1800000060}}"""

    private fun median(values: List<Double>) = values.sorted()[values.size / 2]

    private fun measure(block: () -> Any?): List<Double> {
        repeat(warmUp) { block() }
        return (1..rounds).map {
            val start = System.nanoTime()
            block()
            (System.nanoTime() - start) / 1e6
        }
    }

    private fun facts(target: String, view: JsonObject) = Triple(
        AccountRouting.bodyUserId(target, view),
        AccountRouting.friendOwner(view),
        FriendRoster.hasFollowerInfo(view),
    )

    @Test fun kotlinFriendTimesOnThePc() {
        val out = System.getenv("FGA_C2_SPEED_OUT")?.let(::File)
        assumeTrue(out != null, "FGA_C2_SPEED_OUT is not set")
        out!!.mkdirs()
        val parser = KotlinCaptureParser()
        val topTarget = "https://${CaptureNames.GAME_HOST}/friend/top"
        val listTarget = "https://${CaptureNames.GAME_HOST}/follower/list"
        val top = friendTop().toByteArray(Charsets.UTF_8)
        val list = followerList().toByteArray(Charsets.UTF_8)
        File(out, "friend-top.json").writeBytes(top)
        File(out, "follower-list.json").writeBytes(list)
        val topView = assertNotNull(parser.parse(topTarget, top, null)).view
        val listView = assertNotNull(parser.parse(listTarget, list, null)).view
        val full = assertNotNull(FriendRoster.update(null, "friend/top", topView, now))
        File(out, "friends.json").outputStream().buffered().use { full.writeTo(it) }
        val merged = assertNotNull(FriendRoster.update(full, "follower/list", listView, now))
        assertTrue(merged != full)
        File(out, "friends-merged.json").outputStream().buffered().use { merged.writeTo(it) }
        val capture = File(out, "kotlin-capture").also { it.mkdirs() }
        val accounts = kotlinAccounts().apply { load(capture) }
        val folder = File(capture, "accounts/7001").also { it.mkdirs() }
        val rosterFile = File(folder, "friends.json")
        fun writeRoster(roster: FriendRoster) {
            val temp = File(folder, "friends.json.tmp")
            temp.outputStream().buffered().use { roster.writeTo(it) }
            replaceFile(temp, rosterFile)
        }
        fun changed(previous: FriendRoster?, next: FriendRoster?) = next != null && next != previous
        val results = linkedMapOf<String, List<Double>>()
        results["friend/top parse and facts"] = measure {
            val view = parser.parse(topTarget, top, null)!!.view
            facts(topTarget, view)
        }
        results["friend/top roster from no roster"] =
            measure { changed(null, FriendRoster.update(null, "friend/top", topView, now)) }
        results["friend/top roster from the full roster"] =
            measure { changed(full, FriendRoster.update(full, "friend/top", topView, now)) }
        results["write friends.json"] = measure { writeRoster(full) }
        results["friend field diagnostic"] = measure { accounts.recordFriendFields(topTarget, topView, now) }
        results["friend/top total, no roster"] = measure {
            val view = parser.parse(topTarget, top, null)!!.view
            facts(topTarget, view)
            val next = FriendRoster.update(null, "friend/top", view, now)
            if (changed(null, next)) writeRoster(next!!)
            accounts.recordFriendFields(topTarget, view, now)
        }
        results["follower/list parse and facts"] = measure {
            val view = parser.parse(listTarget, list, null)!!.view
            facts(listTarget, view)
        }
        results["follower/list merge into the full roster"] =
            measure { changed(full, FriendRoster.update(full, "follower/list", listView, now)) }
        results["follower/list total"] = measure {
            val view = parser.parse(listTarget, list, null)!!.view
            facts(listTarget, view)
            val next = FriendRoster.update(full, "follower/list", view, now)
            if (changed(full, next)) writeRoster(next!!)
            accounts.recordFriendFields(listTarget, view, now)
        }
        results.forEach { (label, values) ->
            println(
                "C2 PC KOTLIN %-42s median %.3f ms rounds %s".format(
                    label,
                    median(values),
                    values.joinToString {
                        "%.3f".format(it)
                    },
                ),
            )
        }
        println(
            "C2 PC KOTLIN friend/top bytes=${top.size} friends.json bytes=${File(
                out,
                "friends.json",
            ).length()} follower/list bytes=${list.size}",
        )
    }
}
