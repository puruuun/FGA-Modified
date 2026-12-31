package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.OutsideLogRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import java.util.concurrent.CancellationException

internal data class ArchiveLogs(
    val dates: List<String> = emptyList(),
    val records: List<ArchiveRecord> = emptyList(),
    val damaged: Boolean = false,
)

internal fun retainedHistory(
    account: CaptureAccount,
    names: GameNameMap,
    latest: ArchiveDay?,
    battles: BattleLogRepository,
) = flow {
    val id = account.id
    if (latest != null) emit(ArchiveRecord.day(latest))
    for (row in CaptureTracker.dailySummaryRows(id)) {
        if (row.date != latest?.date) emit(ArchiveRecord.legacy(archiveLegacyDay(row, names)))
    }
    for (entry in battles.entries.first()) {
        if (entry.accountId != id) continue
        val gains = entry.gains
        val full = if (gains != null && gains.storedBattleCount > 0 && gains.battles.isEmpty()) {
            val detail = battles.battles(entry.id)
            if (detail?.size == gains.storedBattleCount) entry.copy(gains = gains.copy(battles = detail)) else entry
        } else {
            entry
        }
        emit(ArchiveRecord.run(full))
    }
    for (entry in OutsideLogRepository.entries.value) {
        if (entry.accountId == id && entry.period.accountId == id) emit(ArchiveRecord.outside(entry))
    }
}

internal class ArchiveLogReader(private val owner: ArchiveOwner, private val date: String?) {
    private val dates = sortedSetOf<String>(reverseOrder())
    private val records = linkedMapOf<Pair<String, String>, ArchiveRecord>()
    private var damaged = false

    fun markDamaged() {
        damaged = true
    }

    fun safely(block: () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            damaged = true
        }
    }

    fun month(dir: ArchiveFolder, month: String) {
        if (date == null) {
            for (name in dir.names()) {
                val day = EVENT.matchEntire(name)?.groupValues?.get(1) ?: continue
                addDate("$month-$day")
            }
            return
        }
        val reader = ArchiveMonth(dir, owner, month)
        for (part in listOf("runs-", "outside-")) {
            safely {
                reader.all(part + date.takeLast(2)).forEach(::add)
            }
        }
    }

    fun pending(name: String, read: () -> ArchiveRecord?) {
        val parsed = PENDING.matchEntire(name)?.groupValues ?: return
        val stamp = parsed[1] + "-" + parsed[2]
        if (date == null) {
            addDate(stamp)
        } else if (stamp == date) {
            safely { read()?.let(::add) }
        }
    }

    private fun addDate(value: String) {
        if (GameDate.epochDay(value) != null) dates.add(value) else damaged = true
    }

    private fun add(record: ArchiveRecord) {
        check(record.date == date && record.day == null)
        val key = record.group to record.key
        val previous = records[key]
        if (previous == null || record.replaces(previous)) records[key] = record
    }

    fun finish() = ArchiveLogs(dates.toList(), records.values.sortedByDescending { it.stamp }, damaged)

    companion object {
        private val EVENT = Regex("(?:runs|outside)-([0-9]{2})-[0-9]{13}-[0-9a-f-]{36}[.]gz")
        private val PENDING = Regex("([0-9]{4}-[0-9]{2})[.](?:runs|outside)-([0-9]{2})[.][0-9a-f]{32}[.]pending")
    }
}
