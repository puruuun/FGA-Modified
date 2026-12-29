package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.battlelog.BattleLogEntry

internal fun BattleLogEntry.captureAccountName(accounts: List<CaptureAccount>): String? =
    accountName ?: accountId?.let { id -> accounts.find { it.id == id }?.displayName }
