package io.github.fate_grand_automata.capture

import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.DecodeSequenceMode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.decodeToSequence
import java.io.InputStream

internal const val MAX_BOND_LEVEL = 15L

internal const val MASH_SVT_ID = 800100L

sealed interface BondNext {
    data object Max : BondNext

    data class Points(val value: Long) : BondNext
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
        if (level < 0 || level >= MAX_BOND_LEVEL) return null
        if (level == 0L) return points.takeIf { it >= 0 }
        val start = growth[servant.id]?.getOrNull(level.toInt() - 1) ?: return null
        return (points - start).takeIf { it >= 0 }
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
    bondMax -> BondNext.Max
    else -> table?.inLevel(this)?.let { BondNext.Points(it) }
}
