package io.github.fate_grand_automata.capture.archive

import io.github.fate_grand_automata.battlelog.BattleLogBond
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.capture.GameDate
import io.github.fate_grand_automata.capture.OutsideLogEntry
import io.github.fate_grand_automata.scripts.capture.AccountDelta
import io.github.fate_grand_automata.scripts.capture.LoginBreakdown
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.scripts.capture.SourceDelta
import kotlinx.serialization.Serializable
import java.security.MessageDigest
import java.util.UUID

private fun code(value: String): String = MessageDigest.getInstance("SHA-256")
    .digest(value.toByteArray()).take(16).joinToString("") { (it.toInt() and 255).toString(16).padStart(2, '0') }

@Serializable
@ConsistentCopyVisibility
internal data class ArchiveOwner private constructor(val server: String, val code: String) {
    init {
        require((server == "KR" || server == "JP") && code.matches(Regex("[0-9a-f]{32}")))
    }
    companion object {
        fun of(server: String?, id: String?): ArchiveOwner? {
            if ((server != "KR" && server != "JP") || id.isNullOrBlank()) return null
            return ArchiveOwner(server, code("account-archive/1/$server/$id"))
        }
    }
}

@Serializable
internal data class ArchiveRun(
    val startedAt: Long,
    val endedAt: Long,
    val timesRan: Int,
    val refills: Int,
    val ceDrops: Int,
    val wipes: Int,
    val retreats: Int,
    val minTurns: Int,
    val avgTurns: Double,
    val maxTurns: Int,
    val materials: Map<String, Int>?,
    val bond: BattleLogBond?,
    val gains: RunGains?,
    val runLimit: Int?,
    val refillLimit: Int,
    val refillEnabled: Boolean,
    val averageTime: Long,
)

@Serializable
internal data class ArchiveOutside(
    val startedAt: Long,
    val endedAt: Long,
    val sources: List<SourceDelta>,
    val total: AccountDelta,
    val fruitUsed: Map<Long, Long>,
    val logins: List<LoginBreakdown>,
)

@Serializable
@ConsistentCopyVisibility
internal data class ArchiveRecord private constructor(
    val date: String,
    val key: String,
    val day: ArchiveDay? = null,
    val run: ArchiveRun? = null,
    val outside: ArchiveOutside? = null,
    val revision: String? = null,
    val legacy: Boolean = false,
    private val imported: Boolean = false,
) {
    init {
        require(GameDate.epochDay(date) != null)
        require(listOfNotNull(day, run, outside).size == 1)
        if (day != null) {
            require(key == date && day.date == date && revision?.length == 36)
            require(day.savedAt >= 0 && GameDate.of(day.savedAt) == date)
        } else {
            require(eventId.matches(key) && revision == null && !legacy)
        }
    }
    val group: String get() = when {
        day != null -> "days"
        run != null -> "runs-" + date.takeLast(2)
        else -> "outside-" + date.takeLast(2)
    }
    val stamp: Long get() = day?.savedAt ?: run?.endedAt ?: checkNotNull(outside).endedAt

    val missingBattles: Boolean get() = run?.gains?.let {
        it.storedBattleCount > 0 && it.battles.size != it.storedBattleCount
    } == true

    fun forImport() = if (day != null && !legacy) copy(imported = true) else this

    fun updatesDay(previous: Long?) = previous == null ||
        (!legacy && (stamp > previous || (!imported && stamp == previous)))

    fun replaces(previous: ArchiveRecord): Boolean = when {
        day != null -> revision != previous.revision && updatesDay(previous.stamp)

        previous.missingBattles ->
            run?.gains?.battles?.size == previous.run?.gains?.storedBattleCount &&
                !missingBattles

        else -> false
    }

    fun weight(): Int {
        day?.let {
            return 32 + it.values.size + it.items.orEmpty().size + it.coins.orEmpty().size +
                it.bonds.orEmpty().size * 2
        }
        run?.gains?.let { gains ->
            return 32 + gains.items.size + gains.bond.size + gains.battles.sumOf { 4 + it.items.size + it.bond.size }
        }
        outside?.let { period ->
            return 32 + period.logins.size +
                period.sources.sumOf { 4 + it.delta.items.size + it.delta.svts.size + it.delta.commandCodes.size }
        }
        return 32
    }

    fun project(part: String): ArchiveRecord {
        val row = checkNotNull(day)
        return copy(
            imported = false,
            day = when (part) {
                "summary" -> row.copy(items = null, coins = null, bonds = null)
                "items" -> row.copy(values = emptyMap(), bonds = null)
                "bonds" -> row.copy(values = emptyMap(), items = null, coins = null)
                else -> error("Unknown account archive part")
            },
        )
    }

    companion object {
        private val eventId = Regex("[0-9a-f]{32}")

        fun day(day: ArchiveDay) = ArchiveRecord(day.date, day.date, day = day, revision = UUID.randomUUID().toString())

        fun legacy(day: ArchiveDay) = day(day).copy(legacy = true)

        fun run(entry: BattleLogEntry): ArchiveRecord = with(entry) {
            val start = endedAt - totalTime.coerceAtLeast(0)
            return ArchiveRecord(
                GameDate.of(start / 1000),
                code("run/$id"),
                run = ArchiveRun(
                    start, endedAt, timesRan, timesRefilled, ceDropCount, wipeWithdrawCount,
                    turnLimitRetreatCount, minTurnsPerRun, averageTurnsPerRun, maxTurnsPerRun, materials, bond,
                    gains?.copy(startHoldings = null), runLimit, refillLimit, refillEnabled, averageTimePerRun,
                ),
            )
        }

        fun outside(entry: OutsideLogEntry): ArchiveRecord = with(entry) {
            require(accountId == period.accountId)
            val safe = period.sources.map { it.copy(source = it.source.copy(path = null)) }
            return ArchiveRecord(
                GameDate.of(startedAt / 1000),
                code("outside/$id"),
                outside = ArchiveOutside(startedAt, endedAt, safe, period.total, period.fruitUsed, period.logins),
            )
        }
    }
}
