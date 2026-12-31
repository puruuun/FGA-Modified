package io.github.fate_grand_automata.ui.more

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material3.AssistChip
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.capture.FriendCheck
import io.github.fate_grand_automata.scripts.capture.FriendFilter
import io.github.fate_grand_automata.scripts.capture.FriendFormation

internal fun FriendFormation.shortLabel() = when (this) {
    FriendFormation.Main -> R.string.friends_view_normal
    FriendFormation.Event -> R.string.friends_view_event
    FriendFormation.Grand -> R.string.friends_grand
}

@Composable
internal fun seatLabel(position: Int) = when {
    position == 0 -> stringResource(R.string.friends_view_slot_all)
    position <= 7 -> classLabel(position)
    else -> stringResource(R.string.friends_view_extra, position - 7)
}

@Composable
internal fun positionLabel(position: Int) = if (position == 0) seatLabel(0) else classLabel(position)

@Composable
internal fun formationHint(filter: FriendFilter, grandSeats: Int) = when (filter.check) {
    FriendCheck.UniqueDecks -> stringResource(R.string.friends_view_unique_hint)

    FriendCheck.ClassGaps -> stringResource(
        R.string.friends_view_class_hint,
        stringResource(filter.formation.label()),
        positionLabel(filter.position),
    )

    FriendCheck.GrandGaps -> if (filter.position == 0) {
        stringResource(R.string.friends_view_grand_hint, grandSeats)
    } else {
        stringResource(R.string.friends_view_grand_specific, seatLabel(filter.position))
    }

    FriendCheck.None -> ""
}

@Composable
internal fun FormationChoice(current: FriendFormation, choose: (FriendFormation) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    Box {
        AssistChip(
            onClick = { menu = true },
            label = { Text(stringResource(current.label())) },
            trailingIcon = { Icon(Icons.Default.ArrowDropDown, null, Modifier.size(18.dp)) },
            modifier = Modifier.testTag("formation"),
        )
        DropdownMenu(menu, { menu = false }) {
            FriendFormation.entries.forEach { deck ->
                DropdownMenuItem(
                    text = { Text(stringResource(deck.label())) },
                    onClick = {
                        menu = false
                        choose(deck)
                    },
                    modifier = Modifier.testTag("select-" + deck.name),
                )
            }
        }
    }
}

@Composable
internal fun FormationChecks(filter: FriendFilter, grandSeats: Int, change: (FriendFilter) -> Unit) {
    val grand = filter.formation == FriendFormation.Grand
    FlowRow(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
        @Composable
        fun Option(check: FriendCheck, label: Int, initial: Int = 0) {
            val selected = filter.check == check
            FilterChip(
                selected = selected,
                onClick = {
                    change(
                        filter.copy(
                            check = if (selected) FriendCheck.None else check,
                            position = if (selected) 0 else initial,
                        ),
                    )
                },
                label = { Text(stringResource(label)) },
                modifier = Modifier.testTag("check-" + check.name),
            )
        }
        if (grand) {
            Option(FriendCheck.GrandGaps, R.string.friends_view_grand_filter)
        } else {
            Option(FriendCheck.UniqueDecks, R.string.friends_view_unique_filter)
            Option(FriendCheck.ClassGaps, R.string.friends_view_class_filter, 8)
        }
    }
    if (filter.check == FriendCheck.GrandGaps || filter.check == FriendCheck.ClassGaps) {
        val colors = MaterialTheme.colorScheme
        FlowRow(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp), maxItemsInEachRow = 5) {
            for (i in 0..if (grand) grandSeats else 8) {
                val selected = filter.position == i
                val label = when {
                    !grand -> positionLabel(i)
                    i == 0 -> stringResource(R.string.friends_filter_all)
                    else -> seatLabel(i)
                }
                Surface(
                    selected = selected,
                    onClick = { change(filter.copy(position = i)) },
                    modifier = Modifier.testTag(if (grand) "grand-class-$i" else "class-$i"),
                    shape = MaterialTheme.shapes.small,
                    color = if (selected) colors.primaryContainer else colors.surface,
                    contentColor = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
                    border = if (selected) null else BorderStroke(1.dp, colors.outlineVariant),
                ) {
                    Box(
                        Modifier.heightIn(min = 32.dp).widthIn(min = 46.dp).padding(horizontal = 9.dp, vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(label, style = MaterialTheme.typography.labelLarge)
                    }
                }
            }
        }
    }
    if (filter.check != FriendCheck.None) {
        Text(
            formationHint(filter, grandSeats),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
