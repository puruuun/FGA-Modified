package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.capture.archive.ArchiveCounterCatalog
import io.github.fate_grand_automata.capture.archive.ArchiveIntake
import io.github.fate_grand_automata.prefs.core.RecentChangePrefsCore
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.GameDay
import io.github.fate_grand_automata.scripts.capture.gameDay
import io.github.fate_grand_automata.ui.account.FRUIT_ORDER
import io.github.fate_grand_automata.ui.account.OverviewResources
import io.github.fate_grand_automata.ui.account.RESOURCE_ORDER
import io.github.fate_grand_automata.ui.account.TEAPOT_ROW
import io.github.fate_grand_automata.ui.account.overviewResources
import io.github.fate_grand_automata.ui.account.servantSummary
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import java.io.File
import java.util.Calendar
import java.util.GregorianCalendar
import java.util.TimeZone

@Serializable
data class DailyServants(val owned: Int, val star5Np: Long, val allNp: Long, val bondSum: Long? = null)

data class DailySummaryValues(
    val resources: Map<String, Long>,
    val fruits: Map<String, Long>,
    val servants: DailyServants?,
    val items: Map<String, Long> = emptyMap(),
    val teapotIcon: Long? = null,
)

@Serializable
data class DailySummaryRow(
    val date: String,
    val savedAt: Long,
    val resources: Map<String, Long>,
    val fruits: Map<String, Long>,
    val servants: DailyServants? = null,
    val items: Map<String, Long> = emptyMap(),
    val teapotIcon: Long? = null,
) {
    val values get() = DailySummaryValues(resources, fruits, servants, items, teapotIcon)
}

@Serializable
internal data class DailySummaryFile(val version: Int, val rows: List<DailySummaryRow>)

internal sealed interface DailySummaryRead {
    data object Missing : DailySummaryRead
    data class Rows(val rows: List<DailySummaryRow>) : DailySummaryRead
    data object Unreadable : DailySummaryRead
    data object Newer : DailySummaryRead
}

internal fun dailySummaryValues(
    resources: OverviewResources,
    servants: List<DashboardServant>?,
    items: Map<Long, Long> = emptyMap(),
): DailySummaryValues {
    val summary = servants?.let { servantSummary(it, null) }
    return DailySummaryValues(
        resources = resources.resources.associate { it.key to it.count },
        fruits = resources.fruits.associate { (id, count) -> id.toString() to count },
        servants = summary?.let {
            DailyServants(it.owned, it.star5Np, it.allNp, servants.orEmpty().sumOf { servant -> servant.bond ?: 0L })
        },
        items = items.mapKeys { it.key.toString() },
        teapotIcon = resources.resources.firstOrNull { it.key == TEAPOT_ROW }?.iconId,
    )
}

internal fun dailySummaryValues(data: DashboardData): DailySummaryValues =
    dailySummaryValues(overviewResources(data), data.servants, data.userItems)

internal class DailyObservation(val state: AccountState, val names: GameNameMap) {
    val tables = DashboardStateTables(state)
    val items = dashboardItems(tables)
    private val teapots = dashboardTeapots(heldTeapots(items, names), items, names)
    private val resources = dashboardResources(tables.rows("userGame")?.firstOrNull(), items)
    val servants = dashboardServants(tables, names, details = false)
    val values = dailySummaryValues(
        overviewResources(resources, teapots, itemsCaptured = items != null),
        servants,
        items.orEmpty(),
    )

    fun row() = DailySummaryRow(
        GameDate.of(state.lastUpdateTime),
        state.lastUpdateTime,
        values.resources,
        values.fruits,
        values.servants,
        values.items,
        values.teapotIcon,
    )
}

internal fun dailySummaryValues(state: AccountState, names: GameNameMap) = DailyObservation(state, names).values

internal class DailySummaryNames(private val rows: (list: String, server: String) -> Map<Long, AtlasBasic>) {
    private var sources: List<Map<Long, AtlasBasic>>? = null
    private var merged = GameNameMap()

    @Synchronized
    fun get(): GameNameMap {
        val next = listOf(
            rows("basic_servant", "JP"),
            rows("basic_servant", "KR"),
            rows("nice_item", "JP"),
            rows("nice_item", "KR"),
        )
        val previous = sources
        if (previous == null || next.indices.any { previous[it] !== next[it] }) {
            merged = GameNameMap(servantData = next[0] + next[1], itemData = next[2] + next[3])
            sources = next
        }
        return merged
    }
}

internal fun dailySummaryWriter(names: () -> GameNameMap): DailySummaryWriter = object : DailySummaryWriter {
    override fun write(file: File, state: AccountState) {
        if (state.lastUpdateTime > 0) DailySummaryStore.write(file, DailySummaryStore.row(state, names()))
    }

    private var counters: ArchiveCounterCatalog? = null

    override fun writeFor(file: File, state: AccountState, id: String, server: String?, saved: File) {
        if (state.lastUpdateTime <= 0) return
        val observation = DailyObservation(state, names())
        DailySummaryStore.write(file, observation.row())
        ArchiveIntake.day(id, server, observation) { region ->
            val namesDir = File(checkNotNull(file.parentFile?.parentFile), "names")
            val catalog = counters?.takeIf { it.directory == namesDir }
                ?: ArchiveCounterCatalog(namesDir).also { counters = it }
            catalog.get(region).read(state, saved)
        }
    }
}

internal object GameDate {
    private val utc = TimeZone.getTimeZone("UTC")
    private val pattern = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

    fun of(epochSeconds: Long): String = gameDay(epochSeconds * 1000).text()

    fun dayOf(epochSeconds: Long): Long = gameDay(epochSeconds * 1000).let {
        checkNotNull(dayNumber(it.year, it.month, it.day))
    }

    fun epochDay(date: String): Long? {
        if (!pattern.matches(date)) return null
        val parts = date.split('-').map { it.toInt() }
        return dayNumber(parts[0], parts[1], parts[2])
    }

    fun ofEpochDay(day: Long): String {
        val calendar = GregorianCalendar(utc)
        calendar.timeInMillis = day * DAY_MS
        return GameDay(calendar[Calendar.YEAR], calendar[Calendar.MONTH] + 1, calendar[Calendar.DAY_OF_MONTH]).text()
    }

    private fun dayNumber(year: Int, month: Int, day: Int): Long? {
        val calendar = GregorianCalendar(utc)
        calendar.clear()
        calendar.isLenient = false
        calendar.set(year, month - 1, day)
        return runCatching { Math.floorDiv(calendar.timeInMillis, DAY_MS) }.getOrNull()
    }

    private fun GameDay.text() = year.toString().padStart(4, '0') + "-" + month.toString().padStart(2, '0') + "-" +
        day.toString().padStart(2, '0')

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
            val text = file.readText()
            val current = try {
                Json.decodeFromString(DailySummaryFile.serializer(), text)
            } catch (_: IllegalArgumentException) {
                null
            }
            if (current != null && current.version == VERSION &&
                json.encodeToString(DailySummaryFile.serializer(), current) == text
            ) {
                return validated(current.rows)
            }
            val tree = json.parseToJsonElement(text).jsonObject
            val version = (tree["version"] as? JsonPrimitive)?.intOrNull
            when {
                version == null || version < VERSION -> DailySummaryRead.Unreadable
                version > VERSION -> DailySummaryRead.Newer
                else -> validated(json.decodeFromJsonElement(DailySummaryFile.serializer(), tree).rows)
            }
        } catch (_: SerializationException) {
            DailySummaryRead.Unreadable
        } catch (_: IllegalArgumentException) {
            DailySummaryRead.Unreadable
        }
    }

    private fun validated(rows: List<DailySummaryRow>): DailySummaryRead {
        if (rows.any { GameDate.epochDay(it.date) == null }) return DailySummaryRead.Unreadable
        return DailySummaryRead.Rows(rows.sortedBy { it.date })
    }

    fun rows(file: File): List<DailySummaryRow> = (read(file) as? DailySummaryRead.Rows)?.rows.orEmpty()

    fun write(file: File, row: DailySummaryRow): Boolean {
        val day = GameDate.epochDay(row.date) ?: return false
        val rows = when (val read = read(file)) {
            DailySummaryRead.Missing -> emptyList()
            is DailySummaryRead.Rows -> read.rows
            DailySummaryRead.Unreadable, DailySummaryRead.Newer -> return false
        }
        val kept = (rows.filter { it.date != row.date } + row)
            .mapNotNull { kept -> GameDate.epochDay(kept.date)?.let { it to kept } }
            .filter { it.first >= day - KEEP_DAYS }
            .sortedBy { it.first }
            .map { it.second }
        writeCaptureFile(file, json.encodeToString(DailySummaryFile.serializer(), DailySummaryFile(VERSION, kept)))
        return true
    }

    fun row(state: AccountState, names: GameNameMap) = DailyObservation(state, names).row()
}

data class DailyChange(val key: String, val current: Long?, val change: Long?)

data class DailyChanges(
    val days: Int,
    val baseDate: String?,
    val items: List<DailyChange>,
    val servants: List<DailyChange>,
    val teapotIcon: Long? = null,
)

internal val DEFAULT_CHANGE_KEYS: List<String> = RESOURCE_ORDER + FRUIT_ORDER.map { it.toString() }

internal const val SERVANTS_OWNED = "owned"
internal const val SERVANTS_STAR5_NP = "star5Np"
internal const val SERVANTS_ALL_NP = "allNp"
internal const val SERVANTS_BOND_SUM = "bondSum"
internal const val SERVANTS_ITEM_TOTAL = "itemTotal"

private val STOCK_GROUPS = setOf(
    InventoryGroup.Grails,
    InventoryGroup.Materials,
    InventoryGroup.Gems,
    InventoryGroup.Pieces,
)

internal fun stockItemTotal(items: Map<String, Long>, names: GameNameMap): Long? {
    if (items.isEmpty() || names.itemData.isEmpty()) return null
    return items.entries.sumOf { (key, count) ->
        val id = key.toLongOrNull() ?: return@sumOf 0L
        val row = names.itemData[id]
        if (count > 0 && inventoryGroup(id, row?.type, row?.name) in STOCK_GROUPS) count else 0L
    }
}

internal fun dailyChanges(
    current: DailySummaryValues?,
    rows: List<DailySummaryRow>,
    period: Int,
    now: Long,
    keys: List<String> = DEFAULT_CHANGE_KEYS,
    itemTotal: (Map<String, Long>) -> Long? = { null },
): DailyChanges {
    val today = GameDate.dayOf(now)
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
    fun DailySummaryValues.lookup() = items + fruits + resources
    fun DailyServants.asMap() = buildMap {
        put(SERVANTS_OWNED, owned.toLong())
        put(SERVANTS_STAR5_NP, star5Np)
        put(SERVANTS_ALL_NP, allNp)
        bondSum?.let { put(SERVANTS_BOND_SUM, it) }
    }
    fun DailySummaryValues.statMap() = buildMap {
        servants?.let { putAll(it.asMap()) }
        itemTotal(items)?.let { put(SERVANTS_ITEM_TOTAL, it) }
    }
    return DailyChanges(
        days = days,
        baseDate = base?.second?.date,
        teapotIcon = current?.teapotIcon ?: before?.teapotIcon,
        items = changes(keys.distinct(), current?.lookup(), before?.lookup()),
        servants = changes(
            listOf(SERVANTS_ALL_NP, SERVANTS_BOND_SUM, SERVANTS_ITEM_TOTAL),
            current?.statMap(),
            before?.statMap(),
        ),
    )
}

internal fun currentSummaryRow(rows: List<DailySummaryRow>, now: Long): DailySummaryRow? {
    val today = GameDate.dayOf(now)
    return rows.mapNotNull { row -> GameDate.epochDay(row.date)?.takeIf { it <= today }?.let { it to row } }
        .maxByOrNull { it.first }?.second
}

internal fun dailyRecentChanges(
    rows: List<DailySummaryRow>,
    period: Int,
    now: Long,
    current: DailySummaryValues? = null,
    keys: List<String> = DEFAULT_CHANGE_KEYS,
    itemTotal: (Map<String, Long>) -> Long? = { null },
): DailyChanges = dailyChanges(
    current ?: currentSummaryRow(rows, now)?.values,
    rows,
    RecentChangePrefsCore.normalize(period),
    now,
    keys,
    itemTotal,
)

internal fun dailyRecentChangesOf(
    rows: List<DailySummaryRow>,
    period: Int,
    now: Long,
    state: AccountState?,
    names: GameNameMap,
    keys: List<String>,
): DailyChanges = dailyRecentChanges(
    rows,
    period,
    now,
    state?.let { runCatching { dailySummaryValues(it, names) }.getOrNull() },
    keys,
    { stockItemTotal(it, names) },
)
