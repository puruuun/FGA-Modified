package io.github.fate_grand_automata.ui.account

import android.content.Context
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.capture.archive.ArchiveCounterCatalog
import io.github.fate_grand_automata.capture.archive.ArchiveDay
import io.github.fate_grand_automata.capture.archive.ArchiveDetail
import io.github.fate_grand_automata.capture.archive.archiveDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

internal data class ArchiveSelection(
    val detail: ArchiveDetail = ArchiveDetail.Summary,
    val from: String? = null,
    val to: String? = null,
) {
    fun overlay(archive: List<ArchiveDay>, live: ArchiveDay?): List<ArchiveDay> {
        if (live == null) return archive
        val at = archive.binarySearchBy(live.date) { it.date }
        val old = archive.getOrNull(at)
        if (old != null && old.savedAt > live.savedAt) return archive
        val same = old?.takeIf { it.savedAt == live.savedAt }
        val inside = (from == null || live.date >= from) && (to == null || live.date <= to)
        val item = inside && detail.hasItems
        val row = live.copy(
            values = if (same == null) live.values else same.values + live.values,
            items = if (item) live.items ?: same?.items else null,
            coins = if (item) live.coins ?: same?.coins else null,
            bonds = if (inside && detail.hasBonds) live.bonds ?: same?.bonds else null,
        )
        return archive.toMutableList().apply {
            if (at < 0) add(-at - 1, row) else set(at, row)
        }
    }
}

internal data class ArchiveProfile(val names: GameNameMap, val current: ArchiveDay?)

internal suspend fun loadArchiveProfile(context: Context, account: CaptureAccount?, live: Boolean) =
    withContext(Dispatchers.IO) {
        val directory = File(context.filesDir, "capture/names")
        val cache = GameNames(directory)
        fun rows(table: String) = cache.cachedRows(table, "JP") + cache.cachedRows(table, "KR")
        val items = rows("nice_item")
        val servants = rows("basic_servant")
        val names = GameNameMap(
            items = items.mapNotNull { (k, v) -> v.name?.let { k to it } }.toMap(),
            itemIcons = items.mapNotNull { (k, v) -> v.icon?.let { k to it } }.toMap(),
            servants = servants.mapNotNull { (k, v) -> v.name?.let { k to it } }.toMap(),
            servantData = servants,
            itemData = items,
        )
        val latest = if (!live || account == null) {
            null
        } else {
            runCatching {
                CaptureTracker.snapshot(account.id)
                    ?.takeIf { (id, state) -> id == account.id && state.lastUpdateTime > 0 }
                    ?.let { (_, state) ->
                        archiveDay(state, names, ArchiveCounterCatalog(directory).get(account.server))
                    }
            }.getOrNull()
        }
        ArchiveProfile(names, latest)
    }
