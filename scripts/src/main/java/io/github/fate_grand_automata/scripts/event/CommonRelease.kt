package io.github.fate_grand_automata.scripts.event

import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json

internal enum class Rel { Met, Unmet, Unknown }

data class CommonReleaseRow(val group: Int, val type: String, val condId: Int, val condNum: Long)

@Serializable
internal class CommonReleaseRowDto(
    val condGroup: Int = 0,
    val condType: String = "",
    val condId: Int = 0,
    val condNum: Long = 0,
)

object CommonRelease {
    private val json = Json {
        ignoreUnknownKeys = true
        coerceInputValues = true
    }

    fun parse(text: String): List<CommonReleaseRow>? = runCatching {
        json.decodeFromString<List<CommonReleaseRowDto>>(text).map {
            CommonReleaseRow(it.condGroup, it.condType, it.condId, it.condNum)
        }
    }.getOrNull()?.takeIf { it.isNotEmpty() }

    internal fun evaluate(rows: List<CommonReleaseRow>, row: (CommonReleaseRow) -> Rel): Rel {
        if (rows.isEmpty()) return Rel.Unknown
        val groups = rows.groupBy { it.group }.values.map { g ->
            val rels = g.map(row)
            when {
                rels.any { it == Rel.Unmet } -> Rel.Unmet
                rels.all { it == Rel.Met } -> Rel.Met
                else -> Rel.Unknown
            }
        }
        return when {
            groups.any { it == Rel.Met } -> Rel.Met
            groups.all { it == Rel.Unmet } -> Rel.Unmet
            else -> Rel.Unknown
        }
    }
}
