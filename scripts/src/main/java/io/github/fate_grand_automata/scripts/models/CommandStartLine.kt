package io.github.fate_grand_automata.scripts.models

import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode

enum class StartCardKind(val code: String) {
    Any("Any"),
    Buster("B"),
    Arts("A"),
    Quick("Q"),
}

enum class StartDirection(val code: String) {
    AtLeast(">="),
    AtMost("<="),
}

data class CommandStartLine(val kind: StartCardKind, val direction: StartDirection, val count: Int) {
    fun valueIn(counts: CardColourCounts, total: Int) = when (kind) {
        StartCardKind.Any -> total
        StartCardKind.Buster -> counts.buster
        StartCardKind.Arts -> counts.arts
        StartCardKind.Quick -> counts.quick
    }

    fun isMetBy(counts: CardColourCounts, total: Int, unknown: Int) = when (direction) {
        StartDirection.AtLeast -> valueIn(counts, total) >= count
        StartDirection.AtMost -> valueIn(counts, total) + unknown <= count
    }

    override fun toString() = "${kind.code}${direction.code}$count"
}

object CommandStartLines {
    val countRange = 0..5
    const val MAX_LINES = 8

    private val entry = Regex("^(Any|B|A|Q)(>=|<=)(\\d)$")

    fun parse(text: String): List<CommandStartLine> = text.split(';').mapNotNull { raw ->
        val match = entry.matchEntire(raw.trim()) ?: return@mapNotNull null
        val kind = StartCardKind.entries.first { it.code == match.groupValues[1] }
        val direction = StartDirection.entries.first { it.code == match.groupValues[2] }
        val count = match.groupValues[3].toInt()
        val allowed = if (direction == StartDirection.AtLeast) 1..5 else countRange
        if (count !in allowed) null else CommandStartLine(kind, direction, count)
    }

    fun serialize(lines: List<CommandStartLine>) = lines.joinToString(";") { it.toString() }

    fun fromLegacy(cardCount: Int, buster: Int, arts: Int, quick: Int): List<CommandStartLine> {
        fun line(kind: StartCardKind, value: Int) =
            CommandStartLine(kind, StartDirection.AtLeast, value.coerceIn(countRange)).takeIf { value > 0 }
        return listOfNotNull(
            line(StartCardKind.Any, cardCount),
            line(StartCardKind.Buster, buster),
            line(StartCardKind.Arts, arts),
            line(StartCardKind.Quick, quick),
        )
    }
}

data class CommandStartCondition(
    val position: Int,
    val lines: List<CommandStartLine>,
    val combine: CommandStartCombineMode,
) {
    val fieldSlot get() = FieldSlot.list[position.coerceIn(1..3) - 1]
    val hasAtMost get() = lines.any { it.direction == StartDirection.AtMost }
}

fun CommandStartCondition.matches(counts: CardColourCounts, total: Int, unknown: Int): Boolean {
    if (lines.isEmpty()) return total >= 1
    return when (combine) {
        CommandStartCombineMode.And -> lines.all { it.isMetBy(counts, total, unknown) }
        CommandStartCombineMode.Or -> lines.any { it.isMetBy(counts, total, unknown) }
    }
}
