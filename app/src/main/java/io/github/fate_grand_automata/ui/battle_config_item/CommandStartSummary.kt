package io.github.fate_grand_automata.ui.battle_config_item

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.ConditionSlotCore
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.CommandStartLine
import io.github.fate_grand_automata.scripts.models.CommandStartLines
import io.github.fate_grand_automata.scripts.models.StartCardKind
import io.github.fate_grand_automata.scripts.models.StartDirection
import io.github.fate_grand_automata.ui.prefs.remember

// owner 2026-12-16, docs/design/0035-command-start-conditions.md
internal fun kindText(context: Context, kind: StartCardKind) = when (kind) {
    StartCardKind.Any -> context.getString(R.string.command_start_cond_any)
    StartCardKind.Buster -> "B"
    StartCardKind.Arts -> "A"
    StartCardKind.Quick -> "Q"
}

internal fun directionText(context: Context, direction: StartDirection) = context.getString(
    if (direction == StartDirection.AtLeast) {
        R.string.command_start_direction_at_least
    } else {
        R.string.command_start_direction_at_most
    },
)

internal fun lineText(context: Context, line: CommandStartLine) = context.getString(
    if (line.direction == StartDirection.AtLeast) {
        R.string.command_start_line_at_least
    } else {
        R.string.command_start_line_at_most
    },
    kindText(context, line.kind),
    line.count,
)

fun linesText(context: Context, lines: List<CommandStartLine>, combine: CommandStartCombineMode): String {
    val shown = lines.ifEmpty { listOf(CommandStartLine(StartCardKind.Any, StartDirection.AtLeast, 1)) }
    val joiner = " " + context.getString(
        if (combine == CommandStartCombineMode.And) R.string.command_start_join_and else R.string.command_start_join_or,
    ).trim() + " "
    return shown.joinToString(joiner) { lineText(context, it) }
}

internal fun positionText(context: Context, position: Int) =
    context.getString(R.string.command_start_position_label, position)

internal fun conditionSummaryText(context: Context, condition: CommandStartCondition) =
    positionText(context, condition.position) + " " + linesText(context, condition.lines, condition.combine)

internal fun conditionTitleText(context: Context, index: Int, condition: CommandStartCondition) =
    context.getString(R.string.command_start_entry_title, index + 1, conditionSummaryText(context, condition))

@Composable
internal fun conditionTitle(index: Int, condition: CommandStartCondition) =
    conditionTitleText(LocalContext.current, index, condition)

@Composable
internal fun slotCondition(slot: ConditionSlotCore): CommandStartCondition {
    val servant by slot.servant.remember()
    val linesText by slot.lines.remember()
    val cardCount by slot.cardCount.remember()
    val buster by slot.colours.buster.remember()
    val arts by slot.colours.arts.remember()
    val quick by slot.colours.quick.remember()
    val combine by slot.colours.combineMode.remember()
    val savedLines = linesText
    val lines = if (slot.lines.isSet()) {
        CommandStartLines.parse(savedLines)
    } else {
        CommandStartLines.fromLegacy(cardCount, buster, arts, quick)
    }
    return CommandStartCondition(servant.coerceIn(1..3), lines, combine)
}
