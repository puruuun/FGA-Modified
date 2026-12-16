package io.github.fate_grand_automata.ui.account
import io.github.fate_grand_automata.capture.DashboardData
import io.github.fate_grand_automata.capture.DashboardTeapots
import io.github.fate_grand_automata.capture.STORM_POD_ID
import io.github.fate_grand_automata.capture.SUMMON_TICKET_ID

internal enum class DashboardSection { Overview, Servants, Items, Formations, Collection, PresentBox }

internal val PAST_EVENT_SERVERS = setOf("KR", "JP")

internal fun dashboardSections(data: DashboardData, server: String): List<DashboardSection> = buildList {
    add(DashboardSection.Overview)
    if (!data.servants.isNullOrEmpty()) add(DashboardSection.Servants)
    if (!data.inventory.isNullOrEmpty()) add(DashboardSection.Items)
    add(DashboardSection.Formations)
    if (data.commandCodes != null ||
        !data.classBoards.isNullOrEmpty() ||
        data.summons != null ||
        data.hasQuestRecords ||
        hasPastEvents(data, server)
    ) {
        add(DashboardSection.Collection)
    }
    if (data.presentBox != null || data.hasShopRecords) add(DashboardSection.PresentBox)
}

internal fun hasPastEvents(data: DashboardData, server: String) = data.hasEventRecords && server in PAST_EVENT_SERVERS

internal fun resolveSection(selected: DashboardSection, available: List<DashboardSection>): DashboardSection =
    if (selected in available) selected else DashboardSection.Overview

internal fun sectionOfBlock(blockId: Int): DashboardSection = when (blockId) {
    DashboardBlockId.SERVANTS -> DashboardSection.Servants

    DashboardBlockId.ITEMS -> DashboardSection.Items

    DashboardBlockId.MYSTIC_CODES,
    DashboardBlockId.PARTIES,
    DashboardBlockId.SUPPORT_FORMATION,
    DashboardBlockId.GRAND_FORMATION,
    ->
        DashboardSection.Formations

    DashboardBlockId.COMMAND_CODES,
    DashboardBlockId.CLASS_SCORE,
    DashboardBlockId.SUMMONS,
    DashboardBlockId.QUEST_RECORDS,
    ->
        DashboardSection.Collection

    DashboardBlockId.PRESENT_BOX, DashboardBlockId.SHOP_RECORDS -> DashboardSection.PresentBox

    else -> DashboardSection.Overview
}

internal fun isBlockAddressable(blockId: Int) = sectionOfBlock(blockId) != DashboardSection.Overview

internal val FRUIT_ORDER = listOf(100L, 101L, 104L, 102L)

internal const val TEAPOT_ROW = "teapots"

internal val RESOURCE_ORDER: List<String> = listOf(2L, 16L, SUMMON_TICKET_ID).map { it.toString() } + TEAPOT_ROW +
    listOf(STORM_POD_ID, 3L, 18L, 103L, 1L).map { it.toString() }

internal data class OverviewResource(val key: String, val id: Long?, val iconId: Long?, val count: Long)

internal data class OverviewResources(val fruits: List<Pair<Long, Long>>, val resources: List<OverviewResource>)

internal fun overviewResources(data: DashboardData) =
    overviewResources(data.resources, data.teapots, data.itemsCaptured)

internal fun overviewResources(resources: Map<Long, Long>, teapots: DashboardTeapots?, itemsCaptured: Boolean) =
    OverviewResources(
        fruits = FRUIT_ORDER.mapNotNull { id -> resources[id]?.let { id to it } },
        resources = RESOURCE_ORDER.mapNotNull { key ->
            if (key == TEAPOT_ROW) {
                teapots?.let { OverviewResource(key, null, it.iconId, it.total) }
            } else {
                key.toLong().let { id ->
                    (resources[id] ?: 0L.takeIf { itemsCaptured })?.let { OverviewResource(key, id, id, it) }
                }
            }
        },
    )

internal enum class AgeUnit { JustNow, Minutes, Hours, Days }

internal data class RelativeAge(val unit: AgeUnit, val amount: Int)

internal fun relativeAge(nowSeconds: Long, updatedSeconds: Long): RelativeAge {
    val minutes = ((nowSeconds - updatedSeconds) / 60).coerceAtLeast(0)
    return when {
        minutes < 1 -> RelativeAge(AgeUnit.JustNow, 0)
        minutes < 60 -> RelativeAge(AgeUnit.Minutes, minutes.toInt())
        minutes < 60 * 24 -> RelativeAge(AgeUnit.Hours, (minutes / 60).toInt())
        else -> RelativeAge(AgeUnit.Days, (minutes / (60 * 24)).toInt())
    }
}
