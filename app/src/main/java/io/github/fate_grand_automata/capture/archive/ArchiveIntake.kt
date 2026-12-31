package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.DailyObservation
import io.github.fate_grand_automata.capture.OutsideLogEntry
import timber.log.Timber

internal fun interface ArchiveReceiver {
    fun offer(owner: ArchiveOwner, record: ArchiveRecord)
}

internal object ArchiveIntake {
    @Volatile var receiver: ArchiveReceiver? = null

    fun day(id: String, server: String?, data: DailyObservation, counters: (String) -> Map<String, Long>) =
        submit(id, server) { owner ->
            val totals = runCatching { counters(owner.server) }.getOrDefault(emptyMap())
            ArchiveRecord.day(archiveDay(data, totals))
        }

    fun battle(entry: BattleLogEntry) = submit(entry.accountId) { ArchiveRecord.run(entry) }

    fun outside(entry: OutsideLogEntry, server: String? = null) = submit(entry.accountId, server) {
        ArchiveRecord.outside(entry)
    }

    private inline fun submit(id: String?, server: String? = null, make: (ArchiveOwner) -> ArchiveRecord) {
        val sink = receiver ?: return
        if (id.isNullOrBlank()) return
        runCatching {
            val known = server ?: CaptureTracker.accounts.value.firstOrNull { it.id == id }?.server
            val owner = ArchiveOwner.of(known, id) ?: return
            sink.offer(owner, make(owner))
        }.onFailure { Timber.w("Account archive skipped one record (%s)", it.javaClass.simpleName) }
    }
}
