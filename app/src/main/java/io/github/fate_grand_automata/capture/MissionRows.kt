package io.github.fate_grand_automata.capture

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class MissionRows {
    private val seen = HashSet<String>()
    private val values = HashMap<String, LongArray>()

    val missions get() = values["userEventMission"]
    val details get() = values["userEventMissionConditionDetail"]
    val quests get() = values["userQuest"]

    fun decode(key: String, reply: ByteArray, offset: Int, length: Int): Boolean {
        val name = key.removePrefix("i64le1.")
        val width = when (name) {
            "userEventMission", "userEventMissionConditionDetail" -> 2
            "userQuest" -> 3
            else -> throw RustCaptureFailure("unknown mission table")
        }
        if (!seen.add(name)) throw RustCaptureFailure("duplicate mission table")
        if (name == key) return false
        if (length < Int.SIZE_BYTES) throw RustCaptureFailure("short mission table")
        val data = ByteBuffer.wrap(reply, offset, length).order(ByteOrder.LITTLE_ENDIAN)
        val count = data.int
        if (count !in 1..65_536 || data.remaining() != count * width * Long.SIZE_BYTES) {
            throw RustCaptureFailure("invalid mission row count")
        }
        values[name] = LongArray(count * width).also { data.asLongBuffer().get(it) }
        return true
    }
}
