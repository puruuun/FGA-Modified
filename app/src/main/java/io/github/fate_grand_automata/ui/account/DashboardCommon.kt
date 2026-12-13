package io.github.fate_grand_automata.ui.account

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import io.github.fate_grand_automata.ui.log.LocalLogIconLoader
import io.github.fate_grand_automata.ui.log.LogIconLoader
import io.github.fate_grand_automata.util.servantClassRes
import java.io.File
import java.text.DateFormat
import java.util.Date

/**
 * The legacy card ids. They stay as the `dashboard-section:<id>` test tags and as the values of `initialSection`,
 * so callers and tests keep addressing a block even though blocks now live inside navigation sections.
 */
internal object DashboardBlockId {
    const val PROFILE = 0
    const val RESOURCES = 1
    const val STORAGE = 2
    const val SERVANTS = 3
    const val ITEMS = 4
    const val MYSTIC_CODES = 5
    const val RECENT = 6
    const val SUPPORT_FORMATION = 7
    const val GRAND_FORMATION = 8
    const val PRESENT_BOX = 10
    const val COMMAND_CODES = 12
    const val CLASS_SCORE = 13
    const val SUMMONS = 14
    const val PARTIES = 15
    const val QUEST_RECORDS = 16
    const val SHOP_RECORDS = 17
}

internal class DashboardTarget(val blockId: Int, val requester: BringIntoViewRequester)

/** The block `initialSection` asks to see; the block with that id attaches the requester. */
internal val LocalDashboardTarget = staticCompositionLocalOf<DashboardTarget?> { null }

/** A titled group inside a section: a small `primary` title over a thin divider, without a card around it. */
@Composable
internal fun DashboardBlock(
    blockId: Int,
    title: String,
    modifier: Modifier = Modifier,
    actions: (@Composable RowScope.() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    val target = LocalDashboardTarget.current
    Column(
        modifier.fillMaxWidth().testTag("dashboard-section:$blockId")
            .then(
                if (target != null &&
                    target.blockId == blockId
                ) {
                    Modifier.bringIntoViewRequester(target.requester)
                } else {
                    Modifier
                },
            ),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (actions == null) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        } else {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.primary,
                )
                actions()
            }
        }
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        content()
    }
}

internal fun date(seconds: Long): String =
    DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(seconds * 1000))

@Composable internal fun CompactResourceTile(
    kind: String?,
    id: Long,
    name: String,
    iconUrl: String?,
    countText: String?,
    tag: String,
) {
    val summary = listOfNotNull(name, countText).joinToString(", ")
    Surface(
        shape = MaterialTheme.shapes.small,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        modifier = Modifier.widthIn(max = 160.dp).testTag(tag).semantics(mergeDescendants = true) {
            contentDescription = summary
        },
    ) {
        Row(
            Modifier.height(48.dp).padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (kind != null) AtlasIcon(kind, id, iconUrl, size = 32.dp, reserveSpace = false)
            Row(
                Modifier.weight(1f, fill = false),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).widthIn(max = 100.dp),
                )
                if (countText != null) {
                    Text(countText, style = MaterialTheme.typography.bodySmall, maxLines = 1, softWrap = false)
                }
            }
        }
    }
}

/** Per-kind directories prevent mystic code IDs colliding with item IDs. */
@Composable
internal fun AtlasIcon(kind: String, id: Long, url: String?, size: Dp = 40.dp, reserveSpace: Boolean = true) {
    val context = LocalContext.current
    val store = remember(context, kind) { LogIconLoader.files(context, kind) }
    val loader = LocalLogIconLoader.current ?: LogIconLoader.get(context)
    var file by remember(kind, id, url) { mutableStateOf<File?>(null) }
    LaunchedEffect(kind, id, url) { file = store.resolve(id, url) }
    if (file != null || reserveSpace) {
        Box(Modifier.size(size)) {
            if (file != null) {
                AsyncImage(
                    file!!.toURI().toString(),
                    contentDescription = null,
                    imageLoader = loader,
                    modifier = Modifier.fillMaxSize().testTag("dashboard-icon-ready"),
                )
            }
        }
    }
}

internal fun dashboardClassRes(name: String): Int? = servantClassRes(name, matchBeastSubstring = false)

@Composable internal fun dashboardClass(name: String): String = dashboardClassRes(
    name,
)?.let { stringResource(it) } ?: name
