package io.github.fate_grand_automata.util.chaldea

import io.github.fate_grand_automata.scripts.models.AutoSkillCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull

class ChaldeaConversion(
    val turns: List<String>,
    val questWaves: Int?,
    val preset: List<Boolean>,
    val ambiguous: Boolean,
) {
    val boundaryCount get() = turns.size - 1

    fun needsUserChoice(): Boolean = ambiguous && boundaryCount > 0

    fun build(wave: List<Boolean> = List(boundaryCount) { true }): String = buildString {
        turns.forEachIndexed { index, turn ->
            if (index > 0) append(if (wave.getOrElse(index - 1) { true }) ",#," else ",")
            append(turn)
        }
    }
}

// https://github.com/Unic31/fgo-converter/blob/c4b6571755d84c9b8817a0b5e2baae250e79678e/src/lib/converter/convert.js
class ChaldeaCommandConverter(private val metadata: ChaldeaMetadata) {
    suspend fun convert(link: String, ignoreEnemyTargeting: Boolean = false): String =
        convert(ChaldeaShare.decode(link), ignoreEnemyTargeting)

    internal suspend fun convert(data: JsonObject, ignoreEnemyTargeting: Boolean = false): String =
        convertTurns(data, ignoreEnemyTargeting, lookUpQuest = false).build()

    suspend fun convertWithBoundaries(link: String, ignoreEnemyTargeting: Boolean = false): ChaldeaConversion =
        convertTurns(ChaldeaShare.decode(link), ignoreEnemyTargeting, lookUpQuest = true)

    private suspend fun convertTurns(
        data: JsonObject,
        ignoreEnemyTargeting: Boolean,
        lookUpQuest: Boolean,
    ): ChaldeaConversion = coroutineScope {
        val team = data.obj("team") ?: fail(ChaldeaImportError.DATA)
        val formation = (team.array("onFieldSvts") ?: fail(ChaldeaImportError.DATA)) +
            (team.array("backupSvts") ?: fail(ChaldeaImportError.DATA))
        if (formation.size != 6) fail(ChaldeaImportError.DATA)
        val ids = formation.mapNotNull { (it as? JsonObject)?.int("svtId") }.distinct()
        if (ids.any { it <= 0 }) fail(ChaldeaImportError.DATA)
        val servants = ids.associateWith { id -> async { metadata.servant(id) } }
        val mc = team.obj("mysticCode")?.int("mysticCodeId")?.takeIf { it > 0 }?.let { id ->
            async { metadata.mysticCode(id) }
        }
        val members = formation.map { element ->
            val share = element as? JsonObject ?: return@map null
            val id = share.int("svtId") ?: return@map null
            Member(share, servants.getValue(id).await())
        }
        val reader = TriggeredSkillReader(metadata, this)
        val effects = mutableMapOf<Int, Deferred<LeaveEffect?>>()
        val reads = members.filterNotNull().associateWith { member ->
            (0..2).map { index ->
                member.skillOrNull(index)?.let { skill ->
                    effects.getOrPut(skill.int("id") ?: -1) { async { readLeaveEffect(reader, skill) } }
                }
            }
        }
        reads.forEach { (member, read) -> member.leaves = read.map { it?.await() } }
        val run = Conversion(data, members, mc?.await(), ignoreEnemyTargeting)
        val turns = run.run()
        val command = turns.joinToString(",#,")
        if (command.isBlank()) fail(ChaldeaImportError.NO_ACTIONS)
        try {
            AutoSkillCommand.parse(command)
        } catch (_: Exception) {
            fail(ChaldeaImportError.UNSUPPORTED)
        }
        val boundaries = turns.size - 1
        val waves = if (lookUpQuest && boundaries > 0) questWaves(data) else null
        val allTurns = waves == 1
        ChaldeaConversion(
            turns = turns,
            questWaves = waves,
            preset = List(boundaries) { !allTurns },
            ambiguous = waves == null || waves < 1 || (waves > 1 && run.attackCount > waves),
        )
    }

    private suspend fun questWaves(data: JsonObject): Int? {
        val quest = data.obj("quest") ?: return null
        val id = quest.int("id")?.takeIf { it > 0 } ?: return null
        val phase = quest.int("phase")?.takeIf { it > 0 } ?: return null
        return try {
            metadata.quest(id, phase)?.array("stages")?.size
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private class Member(share: JsonObject, metadata: JsonObject) {
        val id = share.int("svtId") ?: fail(ChaldeaImportError.DATA)
        private val skills = metadata.array("skills") ?: fail(ChaldeaImportError.METADATA, "$id")
        private val skillIds = share.array("skillIds") ?: fail(ChaldeaImportError.DATA)
        private val noblePhantasms = metadata.array("noblePhantasms")?.filterIsInstance<JsonObject>().orEmpty()
        private val tdId = share.int("tdId")
        var np: JsonObject? = noblePhantasms.firstOrNull { it.int("id") == tdId }
            private set
        var npFlags: Set<String>? = null
        var leaves: List<LeaveEffect?> = emptyList()
        var leave: PendingLeave? = null
        var npLeaveTurns = 0
        var npChangeTurns = 0
        var npUses = 0

        fun skillOrNull(index: Int): JsonObject? {
            val id = (skillIds.getOrNull(index) as? JsonPrimitive)?.intOrNull ?: return null
            return skills.filterIsInstance<JsonObject>().firstOrNull { it.int("id") == id }
        }

        fun revertNp() {
            np = noblePhantasms.firstOrNull { it.int("id") == tdId }
            npFlags = null
        }

        fun changeNp(type: Int, turns: Int) {
            val id = (np?.obj("script")?.array("tdTypeChangeIDs")?.getOrNull(type - 1) as? JsonPrimitive)?.intOrNull
            val next = noblePhantasms.firstOrNull { it.int("id") == id } ?: return
            np = next
            npFlags = null
            npChangeTurns = turns
        }

        fun skill(index: Int): JsonObject {
            val id = (skillIds.getOrNull(index) as? JsonPrimitive)?.intOrNull ?: fail(ChaldeaImportError.DATA)
            return skills.filterIsInstance<JsonObject>().firstOrNull { it.int("id") == id }
                ?: fail(ChaldeaImportError.METADATA, "$id")
        }

        fun singleNp() = npFlags?.contains("attackEnemyOne")
            ?: np?.array("effectFlags")?.any { (it as? JsonPrimitive)?.content == "attackEnemyOne" } == true
    }

    private class Conversion(
        val data: JsonObject,
        members: List<Member?>,
        val mc: JsonObject?,
        val ignoreEnemyTargeting: Boolean,
    ) {
        val front = members.take(3).filterNotNull().toMutableList<Member?>().apply {
            while (size < 3) add(null)
        }
        var back = members.drop(3).toMutableList()
        val delegate = data.obj("delegate")
        val swaps = ArrayDeque(delegate?.array("replaceMemberIndexes").orEmpty())
        val choices = ArrayDeque(delegate?.array("skillActSelectSelections").orEmpty())
        val npTypes = ArrayDeque(delegate?.array("tdTypeChanges").orEmpty())
        var enemy: Int? = null
        val result = StringBuilder()
        val turns = mutableListOf<String>()
        var attackCount = 0

        fun run(): List<String> {
            val actions = data.array("actions") ?: fail(ChaldeaImportError.DATA)
            for (element in actions) {
                val action = element.objectOrFail()
                when (action.text("type")) {
                    "skill" -> skill(action)
                    "attack" -> attack(action)
                    "base" -> Unit
                    else -> fail(ChaldeaImportError.UNSUPPORTED)
                }
            }
            if (result.isNotEmpty()) turns.add(result.toString())
            return turns
        }

        fun replace(index: Int, retreat: Boolean) {
            val previous = front[index]
            val next = back.indexOfFirst { it != null }
            front[index] = if (next >= 0) back[next] else null
            if (next >= 0) back[next] = null
            back = back.filterNotNull().toMutableList<Member?>().apply {
                if (retreat) add(previous)
                while (size < 3) add(null)
            }
        }

        fun applyLeave(member: Member, effect: LeaveEffect?, selected: Int?, action: JsonObject) {
            if (effect == null || (effect.selectIdx != null && effect.selectIdx != selected)) return
            if (effect.onNp) {
                member.npLeaveTurns = effect.turn
                return
            }
            val leaving = if (effect.targetType == "ptOne") {
                val slot = action.obj("options")?.int("playerTarget") ?: fail(ChaldeaImportError.DATA)
                front.getOrNull(slot) ?: fail(ChaldeaImportError.DATA)
            } else {
                member
            }
            val current = leaving.leave
            if (current == null || current.turn >= effect.turn) leaving.leave = PendingLeave(effect.type, effect.turn)
        }

        fun leaveByNp(index: Int, member: Member, np: JsonObject) {
            when {
                member.npLeaveTurns > 0 || np.hasFunction("forceInstantDeath", "self") -> {
                    if (member.id == 605200) {
                        member.npUses++
                        if (member.npUses < 2) return
                    }
                    replace(index, false)
                }

                np.hasFunction("forceInstantDeath", "ptSelfAnotherFirst") -> {
                    val other = (0..2).firstOrNull { it != index && front[it] != null }
                    if (other != null) replace(other, false)
                }

                np.hasFunction("moveToLastSubmember", "self") -> replace(index, true)
            }
        }

        fun endTurn() {
            for (index in 0..2) {
                val member = front[index] ?: continue
                if (member.npLeaveTurns > 0) member.npLeaveTurns--
                if (member.npChangeTurns > 0 && --member.npChangeTurns == 0) member.revertNp()
                val leave = member.leave ?: continue
                leave.turn--
                if (leave.turn <= 0) {
                    member.leave = null
                    replace(index, leave.type == LeaveType.RETREAT)
                }
            }
        }

        fun targetEnemy(action: JsonObject, needsTarget: Boolean) {
            if (ignoreEnemyTargeting) return
            val target = action.obj("options")?.int("enemyTarget") ?: return
            if (needsTarget && target != enemy) {
                if (target !in 0..2) fail(ChaldeaImportError.TARGETING)
                enemy = target
                result.append('t').append(3 - target)
            }
        }

        fun skill(action: JsonObject) {
            val index = action.int("skill")?.takeIf { it in 0..2 } ?: fail(ChaldeaImportError.DATA)
            val position = action.int("svt")
            val member = position?.let { front.getOrNull(it) ?: fail(ChaldeaImportError.DATA) }
            val skill = if (position == null) {
                (mc?.array("skills")?.getOrNull(index) as? JsonObject) ?: fail(ChaldeaImportError.METADATA)
            } else {
                member!!.skill(index)
            }
            targetEnemy(action, skill.hasFunction(target = "enemy"))
            var target = if (skill.targetsAlly()) {
                action.obj("options")?.int("playerTarget")?.let {
                    if (it !in 0..2) fail(ChaldeaImportError.DATA)
                    (it + 1).toString()
                } ?: fail(ChaldeaImportError.DATA)
            } else {
                ""
            }

            if (position == null) {
                if (skill.hasFunction(type = "replaceMember")) {
                    val swap = swaps.removeFirstOrNull() as? JsonArray ?: fail(ChaldeaImportError.DATA)
                    val field = (swap.getOrNull(0) as? JsonPrimitive)?.intOrNull
                        ?.takeIf { it in 0..2 } ?: fail(ChaldeaImportError.DATA)
                    val reserve = (swap.getOrNull(1) as? JsonPrimitive)?.intOrNull
                        ?.takeIf { it in 0..2 } ?: fail(ChaldeaImportError.DATA)
                    if (back[reserve] == null) fail(ChaldeaImportError.DATA)
                    result.append('x').append(field + 1).append(back.take(reserve + 1).count { it != null })
                    val old = front[field]
                    front[field] = back[reserve]
                    back[reserve] = old
                } else {
                    result.append("jkl"[index]).append(target)
                }
                return
            }

            member!!
            var choice = ""
            var selected: Int? = null
            val count = (skill.obj("script")?.array("SelectAddInfo")?.firstOrNull() as? JsonObject)
                ?.array("btn")?.size ?: 0
            if (count > 0) {
                selected = (choices.removeFirstOrNull() as? JsonPrimitive)?.intOrNull
                    ?.takeIf { it in 0 until count } ?: fail(ChaldeaImportError.DATA)
                if (count !in 2..3) fail(ChaldeaImportError.UNSUPPORTED, "Ch$count")
                choice = "[Ch$count${'A' + selected!!}]"
                if ((member.id == 2301100 && index == 1) || (member.id == 204900 && index == 2)) {
                    member.npFlags = setOf(if (selected == 0) "attackEnemyAll" else "attackEnemyOne")
                }
            }
            applyLeave(member, member.leaves.getOrNull(index), selected, action)
            if (skill.hasBuff("tdTypeChange")) {
                val type = (npTypes.removeFirstOrNull() as? JsonPrimitive)?.intOrNull ?: fail(ChaldeaImportError.DATA)
                target = npTypeButton(type, skill.hasBuff("tdTypeChangeQuick")) ?: fail(ChaldeaImportError.DATA)
                member.changeNp(type, npChangeDuration(skill))
            }
            when {
                member.id == 205000 && index == 2 -> {
                    member.npFlags = setOf(if (member.singleNp()) "attackEnemyAll" else "attackEnemyOne")
                }

                member.id == 304800 && index == 2 && member.singleNp() -> member.npFlags = setOf("attackEnemyAll")
            }
            result.append("abcdefghi"[position * 3 + index])
            if (choice.isNotEmpty() && target.isNotEmpty()) {
                result.append('(').append(choice).append(target).append(')')
            } else {
                result.append(choice).append(target)
            }
        }

        fun attack(action: JsonObject) {
            val attacks = action.array("attacks")?.map { it.objectOrFail() } ?: fail(ChaldeaImportError.DATA)
            targetEnemy(
                action,
                attacks.any {
                    it.bool("isTD") != true || front.getOrNull(it.int("svt") ?: -1)?.singleNp() == true
                },
            )
            var beforeNp = 0
            val nps = StringBuilder()
            for (attack in attacks) {
                if (attack.bool("isTD") != true) {
                    if (nps.isEmpty()) beforeNp++
                    continue
                }
                val index = attack.int("svt")?.takeIf { it in 0..2 } ?: fail(ChaldeaImportError.DATA)
                val member = front[index] ?: fail(ChaldeaImportError.DATA)
                val np = member.np ?: fail(ChaldeaImportError.METADATA, "${member.id}")
                nps.append(index + 4)
                leaveByNp(index, member, np)
            }
            if (beforeNp in 1..2) result.append('n').append(beforeNp)
            result.append(nps)
            turns.add(result.toString())
            result.clear()
            attackCount++
            endTurn()
        }
    }
}

private val NP_CHANGE_BUFFS = setOf("tdTypeChangeArts", "tdTypeChangeBuster", "tdTypeChangeQuick")

private fun npChangeDuration(skill: JsonObject) = skill.functions()
    .firstOrNull { f -> f.buffTypes().any { it in NP_CHANGE_BUFFS } }
    ?.array("svals")?.firstOrNull()?.let { it as? JsonObject }?.int("Turn") ?: 0

private fun npTypeButton(type: Int, withQuick: Boolean) = if (withQuick) {
    when (type) {
        1 -> "[Np3B]"
        2 -> "[Np3C]"
        3 -> "[Np3A]"
        else -> null
    }
} else {
    when (type) {
        1 -> "7"
        2 -> "8"
        else -> null
    }
}

private fun JsonObject.hasFunction(type: String? = null, target: String? = null) =
    array("functions").orEmpty().filterIsInstance<JsonObject>().any {
        (type == null || it.text("funcType") == type) && (target == null || it.text("funcTargetType") == target)
    }

private fun JsonObject.targetsAlly() = hasFunction(target = "ptOne") || hasFunction(target = "ptOneOther") ||
    obj("script")?.array("condBranchSkillInfo")?.isNotEmpty() == true
