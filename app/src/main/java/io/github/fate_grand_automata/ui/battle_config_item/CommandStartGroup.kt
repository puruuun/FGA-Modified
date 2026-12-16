package io.github.fate_grand_automata.ui.battle_config_item

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.CommandStartSlotsCore
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.CommandStartLine
import io.github.fate_grand_automata.scripts.models.CommandStartLines
import io.github.fate_grand_automata.scripts.models.StartCardKind
import io.github.fate_grand_automata.scripts.models.StartDirection
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.fate_grand_automata.ui.FGASwitchColors
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.StepperPreference
import io.github.fate_grand_automata.ui.prefs.remember

// owner 2026-12-16, docs/design/0035-command-start-conditions.md
internal const val CONDITION_ADD_TAG = "cs-add-condition"
internal const val PRE_COMMAND_TAG = "cs-pre-command"

internal fun conditionTag(index: Int) = "cs-condition-$index"
internal fun conditionHeaderTag(index: Int) = "cs-header-$index"
internal fun conditionPositionTag(index: Int, position: Int) = "cs-position-$index-$position"
internal fun lineKindTag(index: Int, line: Int) = "cs-line-kind-$index-$line"
internal fun lineDirectionTag(index: Int, line: Int) = "cs-line-direction-$index-$line"
internal fun lineMinusTag(index: Int, line: Int) = "cs-line-minus-$index-$line"
internal fun linePlusTag(index: Int, line: Int) = "cs-line-plus-$index-$line"
internal fun lineValueTag(index: Int, line: Int) = "cs-line-value-$index-$line"
internal fun lineRemoveTag(index: Int, line: Int) = "cs-line-remove-$index-$line"
internal fun addLineTag(index: Int) = "cs-add-line-$index"
internal fun combineTag(index: Int, mode: CommandStartCombineMode) = "cs-combine-${mode.name}-$index"
internal fun conditionActionTag(index: Int, action: String) = "cs-$action-$index"

private val AllLines = StartDirection.entries.flatMap { direction ->
    StartCardKind.entries.map { kind -> kind to direction }
}

private fun nextFreeLine(lines: List<CommandStartLine>): CommandStartLine? {
    val free = AllLines.firstOrNull { (kind, direction) -> lines.none { it.kind == kind && it.direction == direction } }
        ?: return null
    return CommandStartLine(free.first, free.second, if (free.second == StartDirection.AtLeast) 1 else 0)
}

private fun Set<Int>.afterMove(from: Int, to: Int) = map {
    when (it) {
        from -> to
        to -> from
        else -> it
    }
}.toSet()

private fun Set<Int>.afterDelete(index: Int) = filter { it != index }.map { if (it > index) it - 1 else it }.toSet()

@Composable
private fun LineRow(
    index: Int,
    position: Int,
    lines: List<CommandStartLine>,
    onChange: (List<CommandStartLine>) -> Unit,
) {
    val context = LocalContext.current
    val line = lines[position]

    fun replace(new: CommandStartLine) = onChange(lines.toMutableList().also { it[position] = new })

    fun clamp(direction: StartDirection, count: Int) = count.coerceIn(
        if (direction == StartDirection.AtLeast) 1 else 0,
        CommandStartLines.countRange.last,
    )
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        var kindMenu by androidx.compose.runtime.remember { mutableStateOf(false) }
        Box {
            AssistChip(
                onClick = { kindMenu = true },
                label = { Text(kindText(context, line.kind)) },
                modifier = Modifier.testTag(lineKindTag(index, position)),
            )
            DropdownMenu(expanded = kindMenu, onDismissRequest = { kindMenu = false }) {
                for (kind in StartCardKind.entries) {
                    val taken = lines.withIndex().any { (i, other) ->
                        i != position && other.kind == kind && other.direction == line.direction
                    }
                    if (taken) continue
                    DropdownMenuItem(
                        text = { Text(kindText(context, kind)) },
                        onClick = {
                            kindMenu = false
                            replace(line.copy(kind = kind))
                        },
                    )
                }
            }
        }
        var directionMenu by androidx.compose.runtime.remember { mutableStateOf(false) }
        Box {
            AssistChip(
                onClick = { directionMenu = true },
                label = { Text(directionText(context, line.direction)) },
                modifier = Modifier.testTag(lineDirectionTag(index, position)),
            )
            DropdownMenu(expanded = directionMenu, onDismissRequest = { directionMenu = false }) {
                for (direction in StartDirection.entries) {
                    val taken = lines.withIndex().any { (i, other) ->
                        i != position && other.kind == line.kind && other.direction == direction
                    }
                    if (taken) continue
                    DropdownMenuItem(
                        text = { Text(directionText(context, direction)) },
                        onClick = {
                            directionMenu = false
                            replace(line.copy(direction = direction, count = clamp(direction, line.count)))
                        },
                    )
                }
            }
        }
        Spacer(Modifier.weight(1f))
        val minimum = if (line.direction == StartDirection.AtLeast) 1 else 0
        OutlinedButton(
            onClick = { replace(line.copy(count = clamp(line.direction, line.count - 1))) },
            enabled = line.count > minimum,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(36.dp).testTag(lineMinusTag(index, position)),
        ) { Text("−") }
        Text(
            line.count.toString(),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(horizontal = 8.dp).testTag(lineValueTag(index, position)),
        )
        OutlinedButton(
            onClick = { replace(line.copy(count = clamp(line.direction, line.count + 1))) },
            enabled = line.count < CommandStartLines.countRange.last,
            contentPadding = PaddingValues(0.dp),
            modifier = Modifier.size(36.dp).testTag(linePlusTag(index, position)),
        ) { Text("+") }
        if (lines.size > 1) {
            IconButton(
                onClick = { onChange(lines.toMutableList().also { it.removeAt(position) }) },
                modifier = Modifier.testTag(lineRemoveTag(index, position)),
            ) {
                Icon(
                    Icons.Default.Close,
                    contentDescription = stringResource(R.string.command_start_remove_condition),
                )
            }
        }
    }
}

@Composable
private fun ConditionCard(
    index: Int,
    count: Int,
    slots: CommandStartSlotsCore,
    expanded: Boolean,
    onToggle: () -> Unit,
    onMoved: (from: Int, to: Int) -> Unit,
    onCopied: () -> Unit,
    onDeleted: () -> Unit,
) {
    val slot = slots.slot(index)
    val condition = slotCondition(slot)
    val shown = condition.lines.ifEmpty { listOf(CommandStartLine(StartCardKind.Any, StartDirection.AtLeast, 1)) }
    var servant by slot.servant.remember()
    var combine by slot.colours.combineMode.remember()
    fun write(lines: List<CommandStartLine>) = slot.lines.set(CommandStartLines.serialize(lines))

    Card(
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp).testTag(conditionTag(index)),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            contentColor = MaterialTheme.colorScheme.onSurface,
        ),
    ) {
        Column(modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.fillMaxWidth().clickable(onClick = onToggle).testTag(conditionHeaderTag(index)),
            ) {
                Text(
                    conditionTitle(index, condition),
                    style = MaterialTheme.typography.titleSmall,
                    modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                )
                Icon(
                    if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore,
                    contentDescription = null,
                )
            }
            if (expanded) {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        for (position in 1..3) {
                            FilterChip(
                                selected = condition.position == position,
                                onClick = { servant = position },
                                label = { Text(stringResource(R.string.command_start_position_label, position)) },
                                modifier = Modifier.testTag(conditionPositionTag(index, position)),
                            )
                        }
                    }
                    shown.forEachIndexed { position, _ ->
                        LineRow(index, position, shown, ::write)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        val addable = nextFreeLine(shown)
                        TextButton(
                            onClick = { addable?.let { write(shown + it) } },
                            enabled = addable != null,
                            modifier = Modifier.testTag(addLineTag(index)),
                        ) { Text(stringResource(R.string.command_start_add_line)) }
                        Spacer(Modifier.weight(1f))
                        if (shown.size >= 2) {
                            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                FilterChip(
                                    selected = combine == CommandStartCombineMode.And,
                                    onClick = { combine = CommandStartCombineMode.And },
                                    label = { Text(stringResource(R.string.command_start_combine_and)) },
                                    modifier = Modifier.testTag(combineTag(index, CommandStartCombineMode.And)),
                                )
                                FilterChip(
                                    selected = combine == CommandStartCombineMode.Or,
                                    onClick = { combine = CommandStartCombineMode.Or },
                                    label = { Text(stringResource(R.string.command_start_combine_or)) },
                                    modifier = Modifier.testTag(combineTag(index, CommandStartCombineMode.Or)),
                                )
                            }
                        }
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = {
                                slots.move(index, index - 1)
                                onMoved(index, index - 1)
                            },
                            enabled = index > 0,
                            modifier = Modifier.testTag(conditionActionTag(index, "up")),
                        ) {
                            Icon(
                                Icons.Default.ArrowUpward,
                                contentDescription = stringResource(R.string.command_start_move_up),
                            )
                        }
                        IconButton(
                            onClick = {
                                slots.move(index, index + 1)
                                onMoved(index, index + 1)
                            },
                            enabled = index < count - 1,
                            modifier = Modifier.testTag(conditionActionTag(index, "down")),
                        ) {
                            Icon(
                                Icons.Default.ArrowDownward,
                                contentDescription = stringResource(R.string.command_start_move_down),
                            )
                        }
                        IconButton(
                            onClick = {
                                slots.copy(index)
                                onCopied()
                            },
                            modifier = Modifier.testTag(conditionActionTag(index, "copy")),
                        ) {
                            Icon(
                                Icons.Default.ContentCopy,
                                contentDescription = stringResource(R.string.command_start_copy),
                            )
                        }
                        Spacer(Modifier.weight(1f))
                        if (count > 1) {
                            IconButton(
                                onClick = {
                                    slots.delete(index)
                                    onDeleted()
                                },
                                modifier = Modifier.testTag(conditionActionTag(index, "delete")),
                            ) {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = stringResource(R.string.command_start_delete),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
}

@Composable
fun CommandStartGroup(config: BattleConfigCore, navigate: (BattleConfigDestination) -> Unit = {}) {
    Card(
        modifier = Modifier.padding(horizontal = 16.dp).padding(bottom = 16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.editorCardTag()) {
            EditorGroupHeader(stringResource(R.string.p_command_start))
            var mode by config.commandStartMode.remember()
            val enabled = mode == CommandStartMode.CardCount
            fun setEnabled(value: Boolean) {
                mode = if (value) CommandStartMode.CardCount else CommandStartMode.Basic
            }
            Preference(
                title = stringResource(R.string.command_start_mode_card_count),
                summary = stringResource(if (enabled) R.string.config_state_on else R.string.command_start_mode_basic),
                onClick = { setEnabled(!enabled) },
            ) {
                Switch(checked = enabled, onCheckedChange = ::setEnabled, colors = FGASwitchColors())
            }
            if (enabled) {
                val slots = config.commandStartSlots
                val count by slots.countFlow().collectAsState(initial = slots.count)
                var expanded by androidx.compose.runtime.remember { mutableStateOf(setOf(0)) }

                SectionLabel(stringResource(R.string.command_start_section_before))
                val preCommand by slots.preCommand.remember()
                Preference(
                    title = stringResource(R.string.command_start_pre_command),
                    summary = preCommand.ifBlank { stringResource(R.string.command_start_pre_command_none) },
                    onClick = { navigate(BattleConfigDestination.SkillMaker(IBattleConfig.PRE_COMMAND_PROFILE)) },
                    modifier = Modifier.testTag(PRE_COMMAND_TAG),
                ) {
                    TextButton(
                        onClick = { navigate(BattleConfigDestination.SkillMaker(IBattleConfig.PRE_COMMAND_PROFILE)) },
                    ) { Text(stringResource(R.string.command_start_pre_command_edit)) }
                }
                Text(
                    stringResource(R.string.command_start_pre_command_note),
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                SectionLabel(stringResource(R.string.command_start_section_conditions))
                Column(modifier = Modifier.padding(horizontal = 12.dp)) {
                    for (index in 0 until count) {
                        ConditionCard(
                            index = index,
                            count = count,
                            slots = slots,
                            expanded = index in expanded,
                            onToggle = { expanded = if (index in expanded) expanded - index else expanded + index },
                            onMoved = { from, to -> expanded = expanded.afterMove(from, to) },
                            onCopied = { expanded = expanded + count },
                            onDeleted = { expanded = expanded.afterDelete(index) },
                        )
                    }
                    TextButton(
                        onClick = {
                            slots.add()
                            expanded = expanded + count
                        },
                        modifier = Modifier.testTag(CONDITION_ADD_TAG),
                    ) { Text(stringResource(R.string.command_start_add_condition)) }
                }

                SectionLabel(stringResource(R.string.command_start_section_otherwise))
                val unlimited = stringResource(R.string.command_start_unlimited)
                val turns = stringResource(R.string.command_start_turns)
                config.commandStartMaxTurns.StepperPreference(
                    title = stringResource(R.string.p_command_start_max_turns),
                    valueRange = 0..99,
                    valueRepresentation = { if (it == 0) unlimited else "$it $turns" },
                )

                var stunEnabled by config.commandStartStunEnabled.remember()
                Preference(
                    title = stringResource(R.string.command_start_stun_title),
                    summary = stringResource(R.string.command_start_stun_summary),
                    onClick = { stunEnabled = !stunEnabled },
                ) {
                    Switch(checked = stunEnabled, onCheckedChange = { stunEnabled = it }, colors = FGASwitchColors())
                }
                if (stunEnabled) {
                    val skipValue = stringResource(R.string.command_start_stun_skip_value)
                    config.commandStartStunSkip.StepperPreference(
                        title = stringResource(R.string.command_start_stun_skip),
                        valueRange = 1..99,
                        valueRepresentation = { skipValue.format(it) },
                    )
                    StunTargetPreference(config.commandStartStunTarget)
                }
            }
        }
    }
}
