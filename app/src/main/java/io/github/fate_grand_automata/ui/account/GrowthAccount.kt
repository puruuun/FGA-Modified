package io.github.fate_grand_automata.ui.account

import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.archive.ArchiveOwner
import io.github.fate_grand_automata.capture.archive.GrowthReport

internal data class GrowthAccount(
    val owner: ArchiveOwner,
    val displayName: String,
    val level: Long?,
    val latest: Long,
    val live: CaptureAccount? = null,
) {
    val server get() = owner.server
    val key get() = "${owner.server}/${owner.code}"
    val id get() = live?.id ?: key
    val exportName get() = displayName.takeUnless { it.isBlank() || it.removePrefix("#") == live?.id }
        ?: "${owner.server} · ${owner.code.takeLast(6)}"

    companion object {
        fun live(account: CaptureAccount): GrowthAccount? {
            val owner = ArchiveOwner.of(account.server, account.id) ?: return null
            return GrowthAccount(owner, account.displayName, account.summary.level, account.lastUpdateTime, account)
        }

        fun list(accounts: List<CaptureAccount>, history: List<GrowthReport>): List<GrowthAccount> {
            val result = accounts.mapNotNull(::live).associateByTo(linkedMapOf()) { it.owner }
            for (file in history) {
                val time = checkNotNull(GameDate.epochDay(file.last)) * 86400L - 5L * 3600
                val existing = result[file.owner]
                if (existing == null || existing.latest < time) {
                    result[file.owner] = existing?.copy(latest = time)
                        ?: GrowthAccount(file.owner, file.name, file.level, time)
                }
            }
            return result.values.sortedByDescending { it.latest }
        }
    }
}
