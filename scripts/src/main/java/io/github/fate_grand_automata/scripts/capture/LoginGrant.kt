package io.github.fate_grand_automata.scripts.capture

import kotlinx.serialization.Serializable

@Serializable
data class LoginTopServant(val svtId: Long, val friendPoint: Long)

@Serializable
data class LoginBreakdown(
    val at: Long = 0,
    val friend: Long = 0,
    val follow: Long = 0,
    val recommend: Long = 0,
    val normal: LoginTopServant? = null,
    val event: LoginTopServant? = null,
    val grand: LoginTopServant? = null,
) {
    val total get() = friend + follow + recommend
}
