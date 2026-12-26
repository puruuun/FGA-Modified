package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.Serializable
import kotlin.math.ceil

@Serializable
data class AccountSummary(
    val masterName: String,
    val level: Long,
    val ap: Long,
    val apMax: Long,
    val carryOverActPoint: Long,
    val stone: Long,
    val freeStone: Long,
    val chargeStone: Long,
    val fragments: Long,
    val goldenApples: Long,
    val silverApples: Long,
    val bronzeApples: Long,
    val copperApples: Long,
    val bronzeSaplings: Long,
    val tickets: Long,
    val manaPrisms: Long,
    val rarePrisms: Long,
    val qp: Long,
    val snapshotTime: Long,
    val lastUpdateTime: Long,
    val actRecoverAt: Long = 0,
) {
    fun atTime(now: Long) = copy(ap = apAt(apMax, actRecoverAt, now))

    companion object {
        internal fun apAt(max: Long, recover: Long, now: Long) = if (recover <= now) {
            max
        } else {
            (max - ceil((recover.toDouble() - now.toDouble()) / 300.0).toLong()).coerceIn(0, max)
        }
    }
}
