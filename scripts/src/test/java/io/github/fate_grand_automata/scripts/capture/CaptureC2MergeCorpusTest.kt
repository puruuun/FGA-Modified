package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.jupiter.api.Assumptions.assumeTrue
import java.io.ByteArrayOutputStream
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

// docs/design/0027-capture-rust.md, #952
class CaptureC2MergeCorpusTest {
    private val folder = File(requireNotNull(System.getProperty("fga.captureC2Merge")) { "fga.captureC2Merge" })
    private val full = Json { encodeDefaults = true }

    private fun category(previous: AccountState?, next: AccountState?) = when {
        next == null -> "none"
        next === previous -> "unchanged"
        else -> "new"
    }

    private fun battleJson(battle: CapturedBattle?): JsonElement = if (battle == null) {
        JsonNull
    } else {
        buildJsonObject {
            put(
                "drops",
                battle.drops?.let { drops ->
                    JsonObject(
                        drops.entries.associate {
                            it.key.toString() to
                                JsonPrimitive(it.value)
                        },
                    )
                }
                    ?: JsonNull,
            )
            put(
                "bond",
                battle.bond?.let { rows ->
                    JsonArray(
                        rows.map { row ->
                            buildJsonObject {
                                put("slot", row.slot)
                                put("svtId", row.svtId)
                                put("oldRank", row.oldRank)
                                put("newRank", row.newRank)
                                put("cap", row.cap)
                                put("gained", row.gained)
                                put("initPos", row.initPos)
                            }
                        },
                    )
                } ?: JsonNull,
            )
        }
    }

    private fun routing(case: MergeCase, parsed: ParsedResponse?): String {
        if (CaptureNames.isAccountPath(case.target)) return "not-parsed-account-path"
        if (CaptureNames.server(case.target) == null) return "not-parsed-no-server"
        if (parsed == null) return "dropped-parse-refused"
        if (CaptureNames.path(case.target) == "friend/top") return "dropped-friend-top"
        val own = AccountRouting.bodyUserId(case.target, parsed.view)
        if (own == AccountRouting.CONFLICT) return "dropped-conflict"
        val id = own ?: if (case.previous != null) "7001" else return "dropped-no-account"
        if (!id.matches(Regex("[a-zA-Z0-9_-]+"))) return "dropped-unsafe-id"
        return "applied"
    }

    private fun effectiveLoadPrevious(case: MergeCase, parsed: ParsedResponse?) =
        case.loadPrevious ?: !(parsed?.replacesAccount ?: false)

    private fun parseOf(case: MergeCase) =
        KotlinCaptureParser().parse(case.target, case.body.toByteArray(Charsets.UTF_8), null)

    private fun golden(case: MergeCase): Pair<String, ByteArray?> {
        val previous = case.previous?.let { AccountState.fromJson(it) }
        val parsed = parseOf(case)
        val seen = if (effectiveLoadPrevious(case, parsed)) previous else null
        val tree = runCatching { Json.parseToJsonElement(case.body) as? JsonObject }.getOrNull()
        val reduced = tree?.let { runCatching { AccountState.reduce(seen, case.target, it, case.now) } }
        val applied = parsed?.let { runCatching { AccountState.applyParsed(seen, case.target, it, case.now) } }
        val skipped = CaptureNames.path(case.target) == "friend/top"
        val viaParser = when {
            skipped -> "skipped"
            parsed == null -> "refused"
            applied!!.isFailure -> "error"
            else -> category(seen, applied.getOrNull())
        }
        val viaReduce = when {
            skipped -> "skipped"
            reduced == null -> "refused"
            reduced.isFailure -> "error"
            else -> category(seen, reduced.getOrNull())
        }
        val next = if (skipped) null else applied?.getOrNull()
        val sameState = reduced?.getOrNull() == next
        val path = CaptureNames.path(case.target)
        val login = CaptureNames.classify(case.target) == CaptureNames.ApiPath.Login
        val isNew = viaParser == "new"
        val view = parsed?.view
        val out = buildJsonObject {
            put("routing", routing(case, parsed))
            put("result", viaParser)
            put("reduceResult", viaReduce)
            put(
                "reduceSameState",
                skipped || (reduced != null && sameState && (reduced.isFailure == applied?.isFailure)),
            )
            put(
                "facts",
                if (view == null) {
                    JsonNull
                } else {
                    buildJsonObject {
                        put(
                            "userId",
                            buildJsonObject {
                                when (val id = AccountRouting.bodyUserId(case.target, view)) {
                                    null -> put("kind", "none")

                                    AccountRouting.CONFLICT -> put("kind", "conflict")

                                    else -> {
                                        put("kind", "one")
                                        put("id", id)
                                    }
                                }
                            },
                        )
                        put("friendOwner", AccountRouting.friendOwner(view))
                        put("hasFollowerInfo", FriendRoster.hasFollowerInfo(view))
                        put("replacesAccount", parsed.replacesAccount)
                    }
                },
            )
            put("newLogin", next != null && next.rawLoginResponse !== seen?.rawLoginResponse)
            put(
                "summary",
                if (isNew) {
                    full.encodeToJsonElement(
                        AccountSummary.serializer(),
                        AccountSummary.from(next!!, case.now),
                    )
                } else {
                    JsonNull
                },
            )
            val delta = if (isNew && seen != null) AccountDelta.between(seen, next) else null
            put("delta", delta?.let { full.encodeToJsonElement(AccountDelta.serializer(), it) } ?: JsonNull)
            put(
                "period",
                if (delta != null && !delta.isEmpty && !login) {
                    full.encodeToJsonElement(
                        OutsidePeriod.serializer(),
                        OutsidePeriod("7001", case.now).add(ChangeSource.of(case.target), delta, case.now),
                    )
                } else {
                    JsonNull
                },
            )
            put(
                "loginGrant",
                if (login && isNew) {
                    buildJsonObject {
                        put("friendPoints", LoginGrant.friendPoints(next!!.rawLoginResponse))
                        put(
                            "breakdown",
                            LoginGrant.breakdown(next.rawLoginResponse, case.now)?.let {
                                full.encodeToJsonElement(LoginBreakdown.serializer(), it)
                            }
                                ?: JsonNull,
                        )
                    }
                } else {
                    JsonNull
                },
            )
            val captured = if (path == "battle/result" && view != null) CapturedBattle.parse(view, seen) else null
            val gains = if (path == "battle/result" && view != null) BattleGains.parse(view, seen, case.now) else null
            put("capturedBattle", battleJson(captured))
            put("battleGains", gains?.let { full.encodeToJsonElement(BattleGains.serializer(), it) } ?: JsonNull)
            put(
                "runGains",
                gains?.let {
                    full.encodeToJsonElement(RunGains.serializer(), RunGains.start(seen).add(it).finish(next ?: seen))
                }
                    ?: JsonNull,
            )
        }
        val nextBytes = if (isNew) {
            val stream = ByteArrayOutputStream().also { next!!.writeTo(it) }.toByteArray()
            assertEquals(next!!.toJson(), String(stream, Charsets.UTF_8), case.name)
            stream
        } else {
            null
        }
        return out.toString() to nextBytes
    }

    private fun metaText(case: MergeCase) = buildJsonObject {
        put("target", case.target)
        put("now", case.now)
        put("loadPrevious", effectiveLoadPrevious(case, parseOf(case)))
        put("covers", JsonArray(case.covers.map { JsonPrimitive(it) }))
    }.toString()

    private fun files(): Map<String, ByteArray> {
        val out = LinkedHashMap<String, ByteArray>()
        for (case in MergeCases.all) {
            case.previous?.let { out["${case.name}.prev.json"] = it.toByteArray(Charsets.UTF_8) }
            out["${case.name}.body"] = case.body.toByteArray(Charsets.UTF_8)
            out["${case.name}.meta.json"] = metaText(case).toByteArray(Charsets.UTF_8)
            val (goldenText, next) = golden(case)
            out["${case.name}.golden.json"] = goldenText.toByteArray(Charsets.UTF_8)
            next?.let { out["${case.name}.next.json"] = it }
        }
        return out
    }

    @Test fun writeCorpus() {
        assumeTrue(System.getenv("FGA_C2_CORPUS_WRITE") == "1", "FGA_C2_CORPUS_WRITE is not set")
        folder.mkdirs()
        folder.listFiles { f -> f.isFile && f.name != ".gitattributes" }!!.forEach { assertTrue(it.delete(), it.path) }
        val files = files()
        files.forEach { (name, bytes) -> File(folder, name).writeBytes(bytes) }
        val results = files.keys.filter { it.endsWith(".golden.json") }.map { File(folder, it).readText() }
        fun count(result: String) = results.count { it.contains("\"result\":\"$result\"") }
        println(
            "C2 MERGE CORPUS cases=${MergeCases.all.size} new=${count(
                "new",
            )} unchanged=${count("unchanged")} none=${count("none")} " +
                "error=${count("error")} refused=${count("refused")} files=${files.size}",
        )
    }

    @Test fun corpusMatchesTheKotlinMerge() {
        val expected = files()
        val onDisk = folder.walkTopDown().filter {
            it.isFile &&
                !(it.name == ".gitattributes" && it.parentFile == folder)
        }
            .associate { it.relativeTo(folder).invariantSeparatorsPath to it.readBytes() }
        val problems = ArrayList<String>()
        (expected.keys - onDisk.keys).sorted().forEach { problems += "missing file $it" }
        (onDisk.keys - expected.keys).sorted().forEach { problems += "stale file $it" }
        for ((name, bytes) in expected) {
            val disk = onDisk[name] ?: continue
            if (!disk.contentEquals(bytes)) problems += "differs: $name"
        }
        assertTrue(problems.isEmpty(), "${problems.size} problems, first: ${problems.take(15)}")
    }

    @Test fun loadPreviousFollowsReplacesAccountUnlessTheNameSaysOtherwise() {
        for (case in MergeCases.all) {
            val parsed = parseOf(case)
            val effective = effectiveLoadPrevious(case, parsed)
            if (case.loadPrevious != null) {
                assertTrue("load-previous-false" in case.name && !effective, case.name)
            } else {
                assertEquals(!(parsed?.replacesAccount ?: false), effective, case.name)
            }
        }
    }

    @Test fun everyRoutingOutcomeHasACase() {
        val seen = MergeCases.all.map { routing(it, parseOf(it)) }.toSet()
        assertEquals(
            setOf(
                "applied",
                "dropped-conflict",
                "dropped-friend-top",
                "dropped-no-account",
                "dropped-unsafe-id",
                "dropped-parse-refused",
                "not-parsed-account-path",
                "not-parsed-no-server",
            ),
            seen,
        )
    }

    @Test fun everyMergeAndValueQuirkHasACase() {
        val covered = MergeCases.all.flatMap { it.covers }.toSet()
        assertEquals((1..15).toSet() - covered, emptySet())
        assertTrue(21 in covered)
    }

    @Test fun caseNamesAreUniqueAndFolderSafe() {
        val names = MergeCases.all.map { it.name }
        assertEquals(names.size, names.toSet().size)
        assertTrue(
            names.all { Regex("[a-z0-9]+(-[a-z0-9]+)*").matches(it) && it.length <= 80 },
            names.filter {
                it.length >
                    80
            }.toString(),
        )
    }

    @Test fun everyResultKindAndBothHostsAreCovered() {
        val results = files().filterKeys { it.endsWith(".golden.json") }.values.map { String(it, Charsets.UTF_8) }
        for (kind in listOf("new", "unchanged", "none", "refused", "skipped")) {
            assertTrue(results.any { it.contains("\"result\":\"$kind\"") }, kind)
        }
        assertTrue(MergeCases.all.any { it.target.startsWith(MergeCases.KR) })
        assertTrue(MergeCases.all.any { it.target.startsWith(MergeCases.JP) })
    }
}
