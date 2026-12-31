package io.github.fate_grand_automata.ui.more

import android.content.ClipData
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.GridView
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.capture.FormationGap
import io.github.fate_grand_automata.scripts.capture.FormationResults
import io.github.fate_grand_automata.scripts.capture.Friend
import io.github.fate_grand_automata.scripts.capture.FriendCheck
import io.github.fate_grand_automata.scripts.capture.FriendFilter
import io.github.fate_grand_automata.scripts.capture.decks
import io.github.fate_grand_automata.ui.PlayerNameText
import kotlinx.coroutines.launch

@Composable
internal fun FriendNumber(friend: Friend, prefix: Boolean = false) {
    val code = friend.friendCode?.filter { it.isDigit() }?.takeIf { it.isNotEmpty() }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(1.dp)) {
        val label = when {
            code == null -> stringResource(R.string.friends_view_no_code)
            prefix -> stringResource(R.string.friends_code, friendCodeText(code))
            else -> friendCodeText(code)
        }
        Text(
            label,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(10.sp, 14.sp, .5.sp),
        )
        if (code != null) {
            IconButton(
                onClick = {
                    scope.launch { clipboard.setClipEntry(ClipEntry(ClipData.newPlainText("", code))) }
                },
                modifier = Modifier.size(40.dp).testTag("friends-copy"),
            ) {
                Icon(
                    Icons.Default.ContentCopy,
                    stringResource(R.string.dashboard_copy),
                    Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun OverviewButton(friend: Friend, open: (Friend) -> Unit) {
    OutlinedButton(
        onClick = { open(friend) },
        modifier = Modifier.heightIn(min = 38.dp).testTag("friends-overview-button"),
        contentPadding = PaddingValues(horizontal = 13.dp, vertical = 6.dp),
    ) {
        Icon(Icons.Default.GridView, null, Modifier.size(16.dp))
        Spacer(Modifier.width(6.dp))
        Text(stringResource(R.string.friends_view_all), maxLines = 1)
    }
}

@Composable
internal fun FriendActions(friend: Friend, open: (Friend) -> Unit, prefix: Boolean = true) {
    FlowRow(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        itemVerticalAlignment = Alignment.CenterVertically,
    ) {
        FriendNumber(friend, prefix)
        OverviewButton(friend, open)
    }
}

@Composable
internal fun FormationMatches(
    filter: FriendFilter,
    grandSeats: Int,
    results: FormationResults,
    open: (Friend) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val excluded = if (results.unknown > 0) {
            " · " + stringResource(R.string.friends_view_unknown_count, results.unknown)
        } else {
            ""
        }
        FormationLabel(formationHint(filter, grandSeats) + excluded, Modifier.weight(1f))
        Text(
            stringResource(R.string.friends_view_count, results.matches.size),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.testTag("friend-count"),
        )
    }
    if (results.matches.isEmpty()) {
        Text(stringResource(R.string.friends_no_match), Modifier.padding(8.dp))
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val wide = maxWidth >= 565.dp * LocalDensity.current.fontScale.coerceAtLeast(1f)
        LazyColumn(Modifier.fillMaxSize().testTag("people"), contentPadding = PaddingValues(bottom = 18.dp)) {
            if (wide) {
                stickyHeader {
                    Row(
                        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        FormationLabel(stringResource(R.string.friends_view_friend), Modifier.weight(.80f))
                        FormationLabel(stringResource(R.string.friends_view_code), Modifier.width(158.dp))
                        FormationLabel(stringResource(R.string.friends_view_status), Modifier.weight(1.45f))
                        Spacer(Modifier.width(122.dp))
                    }
                }
            }
            items(results.matches, key = { it.friend.userId }) { gap ->
                val friend = gap.friend
                val (count, reason) = gapLabels(filter, grandSeats, gap)
                Column(Modifier.fillMaxWidth().clickable { open(friend) }.testTag("formation-person")) {
                    if (wide) {
                        Row(
                            Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Column(Modifier.weight(.80f)) {
                                PlayerNameText(
                                    friend.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                FormationLabel(stringResource(R.string.friends2_level_compact, friend.lv))
                            }
                            Box(Modifier.width(158.dp)) { FriendNumber(friend) }
                            Column(Modifier.weight(1.45f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                GapCount(count)
                                FormationLabel(reason)
                            }
                            Box(Modifier.width(122.dp), contentAlignment = Alignment.CenterEnd) {
                                OverviewButton(friend, open)
                            }
                        }
                    } else {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(3.dp),
                        ) {
                            Row(
                                Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                PlayerNameText(
                                    friend.name,
                                    Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                GapCount(count)
                            }
                            FormationLabel(reason)
                            FriendActions(friend, open, prefix = false)
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

@Composable
private fun gapLabels(filter: FriendFilter, grandSeats: Int, gap: FormationGap): Pair<String, String> =
    when (filter.check) {
        FriendCheck.UniqueDecks -> {
            val decks = gap.friend.decks()
            val overlap = if (decks.overlap > 0) {
                " · " + stringResource(
                    R.string.friends_view_overlap,
                    decks.overlap,
                )
            } else {
                ""
            }
            stringResource(R.string.friends_view_unique, decks.uniqueCount) to
                (stringResource(R.string.friends_view_numbers, decks.mainCount, decks.eventCount) + overlap)
        }

        FriendCheck.ClassGaps -> {
            "${positionLabel(filter.position)} ${3 - gap.missing.size}/3" to
                stringResource(
                    R.string.friends_view_missing,
                    stringResource(filter.formation.shortLabel()),
                    gap.missing.joinToString(", "),
                )
        }

        FriendCheck.GrandGaps -> {
            val reason = when {
                filter.position != 0 -> stringResource(R.string.friends_view_seat_empty, seatLabel(filter.position))
                gap.missing.size == grandSeats -> stringResource(R.string.friends_view_grand_empty)
                else -> gap.missing.map { seatLabel(it) }.joinToString(", ")
            }
            "${stringResource(R.string.friends_grand)} ${grandSeats - gap.missing.size}/$grandSeats" to reason
        }

        FriendCheck.None -> "" to ""
    }

@Composable
internal fun FormationLabel(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun GapCount(count: String) {
    Text(count, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
}
