package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.Serializable

@Serializable
data class AccountDelta(
    val items: Map<Long, Long> = emptyMap(),
    val qp: Long = 0,
    val mana: Long = 0,
    val rarePri: Long = 0,
    val freeStone: Long = 0,
    val chargeStone: Long = 0,
    val svts: Map<Long, Long> = emptyMap(),
    val commandCodes: Map<Long, Long> = emptyMap(),
    val friendPoint: Long = 0,
) {
    val isEmpty get() = items.values.all { it == 0L } &&
        svts.values.all { it == 0L } && commandCodes.values.all { it == 0L } &&
        qp == 0L && mana == 0L && rarePri == 0L && freeStone == 0L && chargeStone == 0L && friendPoint == 0L

    operator fun plus(other: AccountDelta) = AccountDelta(
        (items.keys + other.items.keys).associateWith { (items[it] ?: 0) + (other.items[it] ?: 0) }
            .filterValues { it != 0L },
        qp + other.qp, mana + other.mana, rarePri + other.rarePri,
        freeStone + other.freeStone, chargeStone + other.chargeStone,
        (svts.keys + other.svts.keys).associateWith { (svts[it] ?: 0L) + (other.svts[it] ?: 0L) }
            .filterValues { it != 0L },
        (commandCodes.keys + other.commandCodes.keys).associateWith {
            (commandCodes[it] ?: 0L) +
                (other.commandCodes[it] ?: 0L)
        }
            .filterValues { it != 0L },
        friendPoint = friendPoint + other.friendPoint,
    )

    companion object
}
