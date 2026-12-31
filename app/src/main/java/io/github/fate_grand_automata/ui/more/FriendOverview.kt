package io.github.fate_grand_automata.ui.more

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.scripts.capture.Friend
import io.github.fate_grand_automata.scripts.capture.FriendCheck
import io.github.fate_grand_automata.scripts.capture.FriendFilter
import io.github.fate_grand_automata.scripts.capture.FriendFormation
import io.github.fate_grand_automata.scripts.capture.boardMaximum
import io.github.fate_grand_automata.scripts.capture.boardScore
import io.github.fate_grand_automata.scripts.capture.decks
import io.github.fate_grand_automata.scripts.capture.grandAt
import io.github.fate_grand_automata.scripts.capture.grandSeatCount
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.PlayerNameText
import kotlinx.coroutines.sync.Semaphore

@Composable
internal fun FriendOverview(friend: Friend, names: GameNameMap, filter: FriendFilter, jp: Boolean, back: () -> Unit) {
    BackHandler(onBack = back)
    val decks = remember(friend) { friend.decks() }
    val regularOffset = rememberScrollState()
    val grandOffset = rememberScrollState()
    val requests = remember { Semaphore(4) }
    CappedWidth {
        BoxWithConstraints(Modifier.fillMaxSize().testTag("all-formations")) {
            val narrow = maxWidth < 600.dp
            val margin = if (narrow) 6.dp else 12.dp
            val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
            val available = maxWidth - margin * 2
            Column(Modifier.fillMaxSize()) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = margin, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    IconButton(back, Modifier.testTag("detail-back")) {
                        Icon(Icons.AutoMirrored.Default.ArrowBack, stringResource(R.string.navigate_back))
                    }
                    Column(Modifier.weight(1f)) {
                        PlayerNameText(
                            friend.name,
                            style = MaterialTheme.typography.titleMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        FormationLabel("Lv ${friend.lv} · " + stringResource(R.string.friends_view_all))
                    }
                    if (!narrow) {
                        Text(
                            stringResource(R.string.friends_view_unique, decks.uniqueCount),
                            style = MaterialTheme.typography.labelLarge,
                        )
                        Spacer(Modifier.width(12.dp))
                    }
                    FriendNumber(friend, !narrow)
                }
                HorizontalDivider()
                LazyColumn(
                    Modifier.fillMaxSize().padding(horizontal = margin).testTag("overview"),
                    contentPadding = PaddingValues(bottom = 22.dp),
                ) {
                    FriendFormation.entries.forEach { kind ->
                        val grand = kind == FriendFormation.Grand
                        val columns = if (grand) grandSeatCount(jp) else 9
                        val fit = available / columns
                        val width = if (fit >= 90.dp * scale) fit else 108.dp * scale
                        val offset = if (grand) grandOffset else regularOffset
                        val focus = when {
                            kind != filter.formation -> -1
                            filter.check == FriendCheck.ClassGaps -> filter.position
                            filter.check == FriendCheck.GrandGaps -> filter.position - 1
                            else -> -1
                        }
                        val visible = !grand || friend.grandKnown || friend.grandSlots.isNotEmpty()
                        val section = kind.name
                        stickyHeader(key = "title-$section") {
                            FormationHeader(friend, kind, columns, offset, width, focus, width > fit, visible, narrow)
                        }
                        if (!visible) {
                            item {
                                FormationLabel(
                                    stringResource(R.string.friends_view_no_grand),
                                    Modifier.padding(16.dp),
                                )
                            }
                        } else {
                            items(if (grand) 1 else 3, key = { "group-$section-$it" }) { index ->
                                FormationRow(
                                    friend, kind, index, names, columns, width,
                                    width < 100.dp * scale, focus, offset, requests,
                                )
                            }
                        }
                    }
                    listOf(false, true).forEach { grand ->
                        val section = if (grand) "grand" else "class"
                        stickyHeader(key = "score-header-$section") {
                            Text(
                                stringResource(
                                    if (grand) {
                                        R.string.friends_view_grand_score
                                    } else {
                                        R.string.dashboard_class_score
                                    },
                                ),
                                modifier = Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface)
                                    .padding(horizontal = 6.dp, vertical = 10.dp).testTag("score-title-$section"),
                                style = MaterialTheme.typography.titleSmall,
                            )
                        }
                        item(key = "score-values-$section") { ScoreCells(friend, grand, section) }
                    }
                }
            }
        }
    }
}

@Composable
internal fun formationTitle(kind: FriendFormation) =
    stringResource(if (kind == FriendFormation.Main) R.string.friends_view_normal_title else kind.label())

@Composable
private fun FormationHeader(
    friend: Friend,
    kind: FriendFormation,
    columns: Int,
    offset: ScrollState,
    width: Dp,
    focus: Int,
    scrolls: Boolean,
    visible: Boolean,
    narrow: Boolean,
) {
    val decks = remember(friend) { friend.decks() }
    val grand = kind == FriendFormation.Grand
    val count = when (kind) {
        FriendFormation.Main -> "${decks.mainCount}/3"

        FriendFormation.Event -> "${decks.eventCount}/3"

        FriendFormation.Grand -> if (friend.grandKnown) {
            "${(1..columns).count { friend.grandAt(it) != null }}/$columns"
        } else {
            stringResource(R.string.friends_view_unknown)
        }
    }
    val shared = if (!grand && decks.overlap > 0) {
        val other = if (kind == FriendFormation.Main) FriendFormation.Event else FriendFormation.Main
        stringResource(R.string.friends_view_shared, decks.overlap, formationTitle(other))
    } else {
        ""
    }
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surface).testTag("title-" + kind.name)) {
        Row(
            Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(formationTitle(kind), style = MaterialTheme.typography.titleSmall)
            Text(
                count,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("count-" + kind.name),
            )
            if (narrow && !grand) {
                FormationLabel(stringResource(R.string.friends_view_unique, decks.uniqueCount), Modifier.weight(1f))
            } else if (shared.isNotEmpty()) {
                FormationLabel(shared, Modifier.weight(1f))
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (scrolls && visible) FormationLabel(stringResource(R.string.friends_view_scroll))
        }
        if (shared.isNotEmpty() && narrow) FormationLabel(shared, Modifier.padding(start = 6.dp, bottom = 6.dp))
        if (visible) {
            Row(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
                    .horizontalScroll(offset).testTag("classes-" + kind.name),
            ) {
                repeat(columns) { i ->
                    Text(
                        if (grand) seatLabel(i + 1) else positionLabel(i),
                        Modifier.width(width).padding(vertical = 7.dp),
                        textAlign = TextAlign.Center,
                        style = MaterialTheme.typography.labelMedium,
                        color = if (i ==
                            focus
                        ) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                    )
                }
            }
        }
    }
}

@Composable private fun ScoreCells(friend: Friend, grand: Boolean, section: String) {
    val maximum = boardMaximum(grand)
    val colors = MaterialTheme.colorScheme
    val fontScale = LocalDensity.current.fontScale.coerceAtLeast(1f)
    BoxWithConstraints(Modifier.fillMaxWidth().testTag("scores-" + section)) {
        val cols = if (maxWidth >= 630.dp * fontScale) 9 else 3
        Column(Modifier.fillMaxWidth()) {
            (0..8).chunked(cols).forEach { indices ->
                Row(Modifier.fillMaxWidth()) {
                    for (i in indices) {
                        val value = friend.boardScore(i + 1, grand)
                        val complete = value == maximum
                        val tint = if (complete) colors.primary else colors.onSurface
                        Column(
                            Modifier.weight(1f).testTag("score-" + section + "-" + (i + 1)),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(
                                seatLabel(i + 1),
                                Modifier.fillMaxWidth().background(colors.surfaceContainer).padding(vertical = 7.dp),
                                style = MaterialTheme.typography.labelMedium,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                if (value ==
                                    null
                                ) {
                                    stringResource(R.string.friends_view_unknown)
                                } else {
                                    "$value / $maximum"
                                },
                                Modifier.padding(top = 8.dp),
                                color = tint,
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (complete) FontWeight.SemiBold else FontWeight.Normal,
                            )
                            if (value != null) {
                                Box(
                                    Modifier.fillMaxWidth(.70f).padding(top = 6.dp, bottom = 12.dp).height(4.dp)
                                        .background(colors.surfaceContainerHighest, RoundedCornerShape(2.dp)),
                                ) {
                                    Box(
                                        Modifier.fillMaxHeight().fillMaxWidth(value.toFloat() / maximum)
                                            .background(
                                                if (complete) colors.primary else colors.primary.copy(alpha = .60f),
                                                RoundedCornerShape(2.dp),
                                            ),
                                    )
                                }
                            } else {
                                Spacer(Modifier.height(12.dp))
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}
