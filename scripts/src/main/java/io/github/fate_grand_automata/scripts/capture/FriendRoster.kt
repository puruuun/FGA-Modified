package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromStream
import kotlinx.serialization.json.encodeToStream
import kotlinx.serialization.json.longOrNull
import java.io.InputStream
import java.io.OutputStream

@Serializable
data class FriendSlot(
    val deckId: Long,
    val classId: Int,
    val svtId: Long,
    val lv: Int = 0,
    val np: Int = 0,
    val skills: List<Int> = emptyList(),
    val appends: List<Int?> = List(5) { null },
    val ceId: Long = 0,
    val ceLimitCount: Int = 0,
    val ceLv: Int = 0,
    val ce2Id: Long? = null,
    val ce2LimitCount: Int? = null,
    val ce2Lv: Int? = null,
    val updatedAt: Long = 0,
    val grand: Boolean = false,
) {
    fun hasCe(id: Long) = ceId == id || ce2Id == id

    fun hasCeAtLimit(limit: Int) = (ceId != 0L && ceLimitCount == limit) || (ce2Id != null && ce2LimitCount == limit)
}

@Serializable
data class FriendCe(val id: Long = 0, val limitCount: Int = 0, val lv: Int = 0)

@Serializable
enum class FriendBondEffect { NpCharge, Base, None }

@Serializable
data class FriendGrandSlot(
    val seat: Int,
    val svtId: Long,
    val lv: Int = 0,
    val np: Int = 0,
    val skills: List<Int> = emptyList(),
    val appends: List<Int?> = List(5) { null },
    val ce1: FriendCe = FriendCe(),
    val ce3: FriendCe = FriendCe(),
    val bondCeId: Long? = null,
    val bondEffect: FriendBondEffect = FriendBondEffect.None,
) {
    fun supportSlot() = FriendSlot(
        deckId = 0, classId = seat, svtId = svtId, lv = lv, np = np, skills = skills, appends = appends,
        ceId = ce1.id, ceLimitCount = ce1.limitCount, ceLv = ce1.lv,
        ce2Id = ce3.id.takeIf { it != 0L }, ce2LimitCount = ce3.limitCount, ce2Lv = ce3.lv,
        grand = true,
    )
}

@Serializable
data class Friend(
    val userId: String,
    val name: String = "",
    val lv: Int = 0,
    val friendCode: String? = null,
    val mainDeckIds: List<Long> = emptyList(),
    val eventDeckIds: List<Long> = emptyList(),
    val lastLogin: Long = 0,
    val slots: List<FriendSlot> = emptyList(),
    val grandSlots: List<FriendGrandSlot> = emptyList(),
    val grandKnown: Boolean = false,
    val boardScores: List<Int?> = emptyList(),
) {
    fun isEvent(slot: FriendSlot) = slot.deckId in eventDeckIds && slot.deckId !in mainDeckIds
}

@Serializable
data class FriendRoster(val updatedAt: Long = 0, val friends: Map<String, Friend> = emptyMap()) {
    fun toJson(): String = Json.encodeToString(this)

    @OptIn(ExperimentalSerializationApi::class)
    fun writeTo(out: OutputStream) = Json.encodeToStream(this, out)

    companion object {
        @OptIn(ExperimentalSerializationApi::class)
        fun fromStream(input: InputStream): FriendRoster = Json.decodeFromStream(input)

        private val APPEND_SLOTS = mapOf(3001000L to 1, 3002000L to 2, 3033000L to 4, 3034000L to 5)

        fun fromJson(value: String): FriendRoster = Json.decodeFromString(value)

        fun appendSlot(skillId: Long): Int = APPEND_SLOTS[skillId] ?: 3

        internal fun slot(row: JsonObject): FriendSlot? {
            val svtId = row.long("svtId") ?: return null
            if (svtId == 0L) return null
            val appends = MutableList<Int?>(5) { null }
            (row["appendPassiveSkill"] as? JsonArray)?.mapNotNull { it as? JsonObject }?.forEach { skill ->
                val id = skill.long("skillId") ?: return@forEach
                appends[appendSlot(id) - 1] = skill.long("skillLv")?.toInt()
            }
            val ce = row["equipTarget1"] as? JsonObject
            val ce2 = secondCe(row)
            return FriendSlot(
                deckId = row.long("supportDeckId") ?: 0,
                classId = row.long("classId")?.toInt() ?: 0,
                svtId = svtId,
                lv = row.long("lv")?.toInt() ?: 0,
                np = row.long("treasureDeviceLv")?.toInt() ?: 0,
                skills = (1..3).map { row.long("skillLv$it")?.toInt() ?: 0 },
                appends = appends,
                ceId = ce?.long("svtId") ?: 0,
                ceLimitCount = ce?.long("limitCount")?.toInt() ?: 0,
                ceLv = ce?.long("lv")?.toInt() ?: 0,
                ce2Id = ce2?.long("svtId"),
                ce2LimitCount = ce2?.long("limitCount")?.toInt(),
                ce2Lv = ce2?.long("lv")?.toInt(),
                updatedAt = row.long("updatedAt") ?: 0,
                grand = (row.long("grandSvt") ?: 0) > 0,
            )
        }

        internal fun grandSlot(row: JsonObject): FriendGrandSlot? {
            val support = slot(row) ?: return null
            fun ce(key: String): FriendCe {
                val value = row[key] as? JsonObject
                return FriendCe(
                    value?.long("svtId") ?: 0,
                    value?.long("limitCount")?.toInt() ?: 0,
                    value?.long("lv")?.toInt() ?: 0,
                )
            }
            val bond = (row["equipTarget2"] as? JsonObject)?.long("svtId")?.takeIf { it != 0L }
            val changed = (row["script"] as? JsonObject)?.long("equipTarget2SkillChange") == 1L
            return FriendGrandSlot(
                seat = row.long("grandGraphId")?.toInt() ?: return null,
                svtId =
                support.svtId,
                lv = support.lv, np = support.np, skills = support.skills, appends = support.appends,
                ce1 = ce("equipTarget1"), ce3 = ce("equipTarget3"), bondCeId = bond,
                bondEffect = when {
                    bond == null -> FriendBondEffect.None
                    changed -> FriendBondEffect.NpCharge
                    else -> FriendBondEffect.Base
                },
            )
        }

        private fun secondCe(row: JsonObject): JsonObject? =
            (row["equipTarget2"] as? JsonObject)?.takeIf { (it.long("svtId") ?: 0L) != 0L }

        private fun JsonObject.long(key: String) = (this[key] as? JsonPrimitive)?.longOrNull
    }
}
