package io.github.fate_grand_automata.capture

import java.nio.ByteBuffer
import java.nio.ByteOrder

internal class MissionRows(private val query: EventQuery) {
    private val seen = HashSet<String>()
    private val values = HashMap<String, LongArray>()

    val stamps get() = values["userEventMissionStamp"]
    val missions get() = stamps ?: values["userEventMission"]
    val missionWidth get() = if (stamps == null) 2 else 3
    val details get() = values["userEventMissionConditionDetail"]
    val quests get() = values["userQuest"]

    fun decode(key: String, reply: ByteArray, offset: Int, length: Int): Boolean {
        val name = key.removePrefix("i64le1.")
        val stamped = name == "userEventMissionStamp"
        if (stamped && (query != EventQuery.RunningMissions || name == key)) {
            throw RustCaptureFailure("unexpected mission timestamps")
        }
        if (!seen.add(if (stamped) "userEventMission" else name)) throw RustCaptureFailure("duplicate mission table")
        if (query != EventQuery.MissionProgress) {
            when (key) {
                "userEvent", "userEventPoint", "userEventRaid", "userEventMission", "userItem", "userBoxGacha" ->
                    return false
            }
            if (query == EventQuery.Running || name == "userEventMission") {
                throw RustCaptureFailure("unexpected running event table")
            }
        }
        val width = when (name) {
            "userEventMission", "userEventMissionConditionDetail" -> 2
            "userQuest", "userEventMissionStamp" -> 3
            else -> throw RustCaptureFailure("unknown mission table")
        }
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
