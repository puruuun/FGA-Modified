package io.github.fate_grand_automata.widget

import io.github.fate_grand_automata.scripts.capture.PlayerName
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.captureFeaturesAvailable
import io.github.fate_grand_automata.capture.fullApAt

data class ApWidgetModel(
    val accountId: String,
    val name: String,
    val ap: Long,
    val apMax: Long,
    val fullAt: Long?,
    val dataTime: Long,
    val server: String = "KR",
) {
    val fraction: Float get() = if (apMax <= 0) 0f else (ap.toFloat() / apMax).coerceIn(0f, 1f)
}

fun apWidgetModel(account: CaptureAccount, now: Long): ApWidgetModel {
    val fullAt = fullApAt(account.summary, now)
    return ApWidgetModel(
        accountId = account.id,
        name = PlayerName.plain(account.displayName),
        ap = account.summary.ap,
        apMax = account.summary.apMax,
        fullAt = fullAt,
        dataTime = account.lastUpdateTime,
        server = account.server,
    )
}

sealed interface ApWidgetState {
    data object NoData : ApWidgetState
    data class Data(val models: List<ApWidgetModel>) : ApWidgetState
}

fun apWidgetState(
    captureEnabled: Boolean,
    api: Int,
    accounts: List<CaptureAccount>,
    now: Long,
): ApWidgetState {
    if (!captureFeaturesAvailable(captureEnabled, api) || accounts.isEmpty()) return ApWidgetState.NoData
    return ApWidgetState.Data(accounts.map { apWidgetModel(it, now) })
}

fun apWidgetItemId(accountId: String): Long {
    var hash = -3750763034362895579L
    for (byte in accountId.toByteArray(Charsets.UTF_8)) {
        hash = (hash xor (byte.toLong() and 0xff)) * 1099511628211L
    }
    return hash and Long.MAX_VALUE
}
