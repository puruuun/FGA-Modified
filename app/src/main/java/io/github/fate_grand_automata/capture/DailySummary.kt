package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.GameDay
import io.github.fate_grand_automata.scripts.capture.gameDay
import io.github.fate_grand_automata.ui.account.FRUIT_ORDER
import io.github.fate_grand_automata.ui.account.OverviewResources
import io.github.fate_grand_automata.ui.account.RESOURCE_ORDER
import io.github.fate_grand_automata.ui.account.overviewResources
import io.github.fate_grand_automata.ui.account.servantSummary
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

@Serializable
data class DailyServants(val owned: Int, val star5Np: Long, val allNp: Long)

data class DailySummaryValues(
    val resources: Map<String, Long>,
    val fruits: Map<String, Long>,
    val servants: DailyServants?,
)

@Serializable
data class DailySummaryRow(
    val date: String,
    val savedAt: Long,
    val resources: Map<String, Long>,
    val fruits: Map<String, Long>,
    val servants: DailyServants? = null,
) {
    val values get() = DailySummaryValues(resources, fruits, servants)
}

@Serializable
internal data class DailySummaryFile(val version: Int, val rows: List<DailySummaryRow>)

internal sealed interface DailySummaryRead {
    data object Missing : DailySummaryRead
    data class Rows(val rows: List<DailySummaryRow>) : DailySummaryRead
    data object Unreadable : DailySummaryRead
    data object Newer : DailySummaryRead
}

internal fun dailySummaryValues(resources: OverviewResources, servants: List<DashboardServant>?): DailySummaryValues {
    val summary = servants?.let { servantSummary(it, null) }
    return DailySummaryValues(
        resources = resources.resources.associate { it.key to it.count },
        fruits = resources.fruits.associate { (id, count) -> id.toString() to count },
        servants = summary?.let { DailyServants(it.owned, it.star5Np, it.allNp) },
    )
}

internal fun dailySummaryValues(data: DashboardData): DailySummaryValues =
    dailySummaryValues(overviewResources(data), data.servants)

internal fun dailySummaryValues(state: AccountState, names: GameNameMap): DailySummaryValues {
    val tables = DashboardStateTables(state)
    val items = dashboardItems(tables)
    val teapots = dashboardTeapots(heldTeapots(items, names), items, names)
    val resources = dashboardResources(tables.rows("userGame")?.firstOrNull(), items)
    return dailySummaryValues(
        overviewResources(resources, teapots, itemsCaptured = items != null),
        dashboardServants(tables, names),
    )
}

internal fun dailySummaryNames(rows: (list: String, server: String) -> Map<Long, AtlasBasic>): GameNameMap =
    GameNameMap(
        servantData = rows("basic_servant", "JP") + rows("basic_servant", "KR"),
        itemData = rows("nice_item", "JP") + rows("nice_item", "KR"),
    )

internal fun dailySummaryWriter(names: () -> GameNameMap) = DailySummaryWriter { file, state ->
    DailySummaryStore.write(file, DailySummaryStore.row(state, names()))
}

internal object GameDate {
    private val utc = TimeZone.getTimeZone("UTC")

    fun of(epochSeconds: Long): String = gameDay(epochSeconds * 1000).text()

    fun epochDay(date: String): Long? {
        val parts = date.split('-').mapNotNull { it.toIntOrNull() }
        if (parts.size != 3) return null
        val calendar = GregorianCalendar(utc)
        calendar.clear()
        calendar.isLenient = false
        calendar.set(parts[0], parts[1] - 1, parts[2])
        return runCatching { Math.floorDiv(calendar.timeInMillis, DAY_MS) }.getOrNull()
    }

    fun ofEpochDay(day: Long): String {
        val calendar = GregorianCalendar(utc)
        calendar.timeInMillis = day * DAY_MS
        return GameDay(calendar[Calendar.YEAR], calendar[Calendar.MONTH] + 1, calendar[Calendar.DAY_OF_MONTH]).text()
    }

    private fun GameDay.text() = "%04d-%02d-%02d".format(year, month, day)

    private const val DAY_MS = 24L * 60 * 60 * 1000
}

internal object DailySummaryStore {
    const val VERSION = 1
    const val KEEP_DAYS = 35L
    private const val SUFFIX = ".daily-summary.json"
    private val json = Json { ignoreUnknownKeys = true }

    fun file(accountsDirectory: File, id: String) = File(accountsDirectory, id + SUFFIX)

    fun delete(accountsDirectory: File, id: String) {
        val file = file(accountsDirectory, id)
        listOf(file, File(file.parentFile, file.name + ".tmp")).forEach { check(!it.exists() || it.delete()) }
    }

    fun read(file: File): DailySummaryRead {
        if (!file.exists()) return DailySummaryRead.Missing
        return try {
            val tree = json.parseToJsonElement(file.readText()).jsonObject
            val version = (tree["version"] as? JsonPrimitive)?.intOrNull
            when {
                version == null || version < VERSION -> DailySummaryRead.Unreadable

                version > VERSION -> DailySummaryRead.Newer

                else -> json.decodeFromJsonElement(DailySummaryFile.serializer(), tree as JsonObject).rows
                    .takeIf { rows -> rows.all { GameDate.epochDay(it.date) != null } }
                    ?.let { rows -> DailySummaryRead.Rows(rows.sortedBy { GameDate.epochDay(it.date) }) }
                    ?: DailySummaryRead.Unreadable
            }
        } catch (_: SerializationException) {
            DailySummaryRead.Unreadable
        } catch (_: IllegalArgumentException) {
            DailySummaryRead.Unreadable
        }
    }

    fun rows(file: File): List<DailySummaryRow> = (read(file) as? DailySummaryRead.Rows)?.rows.orEmpty()

    fun write(file: File, row: DailySummaryRow): Boolean {
        val rows = when (val read = read(file)) {
            DailySummaryRead.Missing -> emptyList()
            is DailySummaryRead.Rows -> read.rows
            DailySummaryRead.Unreadable, DailySummaryRead.Newer -> return false
        }
        checkNotNull(GameDate.epochDay(row.date))
        val merged = rows.filter { it.date != row.date } + row
        val newest = merged.maxOf { GameDate.epochDay(it.date)!! }
        val kept = merged.filter { GameDate.epochDay(it.date)!! >= newest - KEEP_DAYS }
            .sortedBy { GameDate.epochDay(it.date) }
        writeCaptureFile(file, json.encodeToString(DailySummaryFile.serializer(), DailySummaryFile(VERSION, kept)))
        return true
    }

    fun row(state: AccountState, names: GameNameMap): DailySummaryRow {
        val values = dailySummaryValues(state, names)
        return DailySummaryRow(
            GameDate.of(state.lastUpdateTime),
            state.lastUpdateTime,
            values.resources,
            values.fruits,
            values.servants,
        )
    }
}

data class DailyChange(val key: String, val current: Long?, val change: Long?)

data class DailyChanges(
    val days: Int,
    val baseDate: String?,
    val resources: List<DailyChange>,
    val fruits: List<DailyChange>,
    val servants: List<DailyChange>,
)

internal const val SERVANTS_OWNED = "owned"
internal const val SERVANTS_STAR5_NP = "star5Np"
internal const val SERVANTS_ALL_NP = "allNp"

internal fun dailyChanges(
    current: DailySummaryValues?,
    rows: List<DailySummaryRow>,
    period: Int,
    now: Long,
): DailyChanges {
    val today = GameDate.epochDay(GameDate.of(now))!!
    val dated = rows.mapNotNull { row -> GameDate.epochDay(row.date)?.takeIf { it <= today }?.let { it to row } }
    val target = today - period
    val earlier = dated.filter { it.first <= target }.maxByOrNull { it.first }
    val base = earlier ?: dated.minByOrNull { it.first }
    val days = if (earlier == null && base != null) (today - base.first).toInt() else period
    val before = base?.second?.values
    fun changes(keys: List<String>, now: Map<String, Long>?, then: Map<String, Long>?) =
        keys.filter { now?.containsKey(it) == true || then?.containsKey(it) == true }.map { key ->
            val value = now?.get(key)
            val old = then?.get(key)
            DailyChange(key, value, if (value != null && old != null) value - old else null)
        }
    fun DailyServants.asMap() = mapOf(
        SERVANTS_OWNED to owned.toLong(),
        SERVANTS_STAR5_NP to star5Np,
        SERVANTS_ALL_NP to allNp,
    )
    return DailyChanges(
        days = days,
        baseDate = base?.second?.date,
        resources = changes(RESOURCE_ORDER, current?.resources, before?.resources),
        fruits = changes(FRUIT_ORDER.map { it.toString() }, current?.fruits, before?.fruits),
        servants = changes(
            listOf(SERVANTS_OWNED, SERVANTS_STAR5_NP, SERVANTS_ALL_NP),
            current?.servants?.asMap(),
            before?.servants?.asMap(),
        ),
    )
}
