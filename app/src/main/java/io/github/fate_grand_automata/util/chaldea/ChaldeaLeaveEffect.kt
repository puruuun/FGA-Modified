package io.github.fate_grand_automata.util.chaldea

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

// https://github.com/Unic31/fgo-converter/blob/c4b6571755d84c9b8817a0b5e2baae250e79678e/src/lib/converter/atlasApi.js
internal enum class LeaveType { DEATH, RETREAT }

internal class LeaveEffect(
    val type: LeaveType,
    val turn: Int,
    val targetType: String?,
    val onNp: Boolean,
    val selectIdx: Int?,
)

internal class TriggeredSkillReader(private val metadata: ChaldeaMetadata, private val scope: CoroutineScope) {
    private val reads = mutableMapOf<Int, Deferred<JsonObject>>()

    suspend fun read(id: Int): JsonObject {
        val read = synchronized(reads) {
            reads.getOrPut(id) {
                scope.async {
                    try {
                        metadata.skill(id)
                    } catch (e: ChaldeaImportException) {
                        throw e
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        fail(ChaldeaImportError.NETWORK)
                    }
                }
            }
        }
        return read.await()
    }
}

internal class PendingLeave(val type: LeaveType, var turn: Int)

private enum class Outcome { DEATH, RETREAT, HP_LOSS }

private val TRIGGER_BUFFS = setOf(
    "delayFunction",
    "selfturnendFunction",
    "attackAfterFunction",
    "treasureDeviceAfterFunction",
)
private val REVIVE_BUFFS = setOf("guts", "gutsRatio")
private const val MAX_DEPTH = 5

internal fun JsonObject.functions() = array("functions").orEmpty().filterIsInstance<JsonObject>()

internal fun JsonObject.buffTypes() = array("buffs").orEmpty().filterIsInstance<JsonObject>().mapNotNull {
    it.text("type")
}

internal fun JsonObject.hasBuff(type: String) = functions().any { type in it.buffTypes() }

private fun JsonObject.firstSval() = array("svals")?.firstOrNull() as? JsonObject

internal suspend fun readLeaveEffect(reader: TriggeredSkillReader, skill: JsonObject): LeaveEffect? {
    val functions = skill.functions()
    val drained = functions.any {
        it.text("funcType") == "lossHpPerSafe" && it.text("funcTargetType") == "self" &&
            (it.firstSval()?.int("Value") ?: 0) >= 1000
    }
    for (function in functions) {
        val buffs = function.buffTypes()
        if (buffs.none { it in TRIGGER_BUFFS }) continue
        val sval = function.firstSval() ?: continue
        val triggered = sval.int("Value") ?: continue
        when (val outcome = followTriggered(reader, triggered, 0)) {
            Outcome.DEATH, Outcome.RETREAT -> {
                val turn = sval.int("Turn") ?: continue
                return LeaveEffect(
                    type = if (outcome == Outcome.DEATH) LeaveType.DEATH else LeaveType.RETREAT,
                    turn = turn,
                    targetType = function.text("funcTargetType"),
                    onNp = "treasureDeviceAfterFunction" in buffs,
                    selectIdx = sval.int("ActSelectIndex"),
                )
            }

            Outcome.HP_LOSS -> if (drained) return LeaveEffect(LeaveType.DEATH, 1, "self", false, null)

            null -> Unit
        }
    }
    return null
}

private suspend fun followTriggered(reader: TriggeredSkillReader, skillId: Int, depth: Int): Outcome? {
    if (depth > MAX_DEPTH) return null
    val skill = reader.read(skillId)
    val functions = skill.functions()
    if (functions.any { f ->
            f.text("funcTargetType") == "self" && f.buffTypes().any { it in REVIVE_BUFFS }
        }
    ) {
        return null
    }
    var result: Outcome? = null
    val next = skill.obj("script")?.array("additionalSkillId").orEmpty()
        .mapNotNull { (it as? JsonPrimitive)?.intOrNull }.toMutableList()
    for (function in functions) {
        if (function.text("funcTargetType") == "self") {
            when (function.text("funcType")) {
                "forceInstantDeath" -> return Outcome.DEATH
                "moveToLastSubmember" -> return Outcome.RETREAT
                "lossHp" -> result = Outcome.HP_LOSS
            }
        }
        if (function.buffTypes().any { it in TRIGGER_BUFFS }) function.firstSval()?.int("Value")?.let(next::add)
    }
    for (id in next) {
        val outcome = followTriggered(reader, id, depth + 1)
        if (outcome == Outcome.DEATH || outcome == Outcome.RETREAT) return outcome
        result = result ?: outcome
    }
    return result
}
