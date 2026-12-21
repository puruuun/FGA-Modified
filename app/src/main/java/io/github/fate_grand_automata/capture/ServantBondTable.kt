package io.github.fate_grand_automata.capture

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
import java.io.InputStream

internal const val MASH_SVT_ID = 800100L

sealed interface BondNext {
    data object Capped : BondNext

    data class Points(val value: Long, val percent: Int?) : BondNext
}

@Serializable
private class ExportServantDto(val id: Long = 0, val bondGrowth: List<Long> = emptyList())

@Serializable
private class StoredBondDto(val id: Long = 0, val growth: List<Long> = emptyList())

@Serializable
private class StoredBondTableDto(val version: Int = 0, val servants: List<StoredBondDto> = emptyList())

// owner 2026-12-17
class ServantBondTable(val growth: Map<Long, List<Long>>) {
    fun inLevel(servant: DashboardServant): Long? {
        val level = servant.bond ?: return null
        val points = servant.friendship ?: return null
        if (level < 0) return null
        if (level == 0L) return points.takeIf { it >= 0 }
        val start = growth[servant.id]?.getOrNull(level.toInt() - 1) ?: return null
        return (points - start).takeIf { it >= 0 }
    }

    fun span(servant: DashboardServant): Long? {
        val level = servant.bond ?: return null
        if (level < 0) return null
        val curve = growth[servant.id] ?: return null
        val end = curve.getOrNull(level.toInt()) ?: return null
        val start = if (level == 0L) 0L else curve.getOrNull(level.toInt() - 1) ?: return null
        return (end - start).takeIf { it > 0 }
    }

    fun encode(): String = json.encodeToString(
        StoredBondTableDto.serializer(),
        StoredBondTableDto(
            VERSION,
            growth.entries.sortedBy { it.key }.map { (id, list) -> StoredBondDto(id, list) },
        ),
    )

    companion object {
        const val VERSION = 1

        private val json = Json {
            ignoreUnknownKeys = true
            coerceInputValues = true
        }

        @OptIn(ExperimentalSerializationApi::class)
        fun parse(input: InputStream): ServantBondTable? = try {
            val kept = LinkedHashMap<Long, List<Long>>()
            for (servant in json.decodeToSequence(
                input,
                ExportServantDto.serializer(),
                DecodeSequenceMode.ARRAY_WRAPPED,
            )) {
                if (servant.id > 0 && servant.bondGrowth.isNotEmpty()) kept[servant.id] = servant.bondGrowth
            }
            ServantBondTable(kept)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        } catch (_: IllegalStateException) {
            null
        }

        fun decode(text: String): ServantBondTable? = try {
            val dto = json.decodeFromString(StoredBondTableDto.serializer(), text)
            if (dto.version != VERSION || dto.servants.isEmpty()) {
                null
            } else {
                ServantBondTable(dto.servants.associate { it.id to it.growth })
            }
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }
}

internal fun DashboardServant.bondNext(table: ServantBondTable?): BondNext? = when {
    bond == null -> null

    bondMax -> BondNext.Capped

    else -> table?.inLevel(this)?.let { points ->
        val percent = table.span(this)?.let { span -> (points * 100 / span).toInt().coerceIn(0, 99) }
        BondNext.Points(points, percent)
    }
}

internal fun DashboardServant.bondInLevel(table: ServantBondTable?): Long? = when {
    bond == null -> null
    bondMax -> 0L
    else -> table?.inLevel(this)
}
