package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.ui.WhileScreenVisible
import io.github.fate_grand_automata.ui.exit.stringify
import java.text.DateFormat
import java.util.Date
import kotlin.time.Duration.Companion.milliseconds

@Composable
internal fun HomeRecentRunsBlock(modifier: Modifier = Modifier, vm: HomeBlocksViewModel = viewModel()) =
    WhileScreenVisible {
        val state by vm.recent.collectAsStateWithLifecycle()
        RecentRunsBlockContent(state, modifier)
    }

@Composable
internal fun HomeTopScriptsBlock(modifier: Modifier = Modifier, vm: HomeBlocksViewModel = viewModel()) =
    WhileScreenVisible {
        val state by vm.recent.collectAsStateWithLifecycle()
        TopScriptsBlockContent(state, modifier)
    }

@Composable
internal fun RecentRunsBlockContent(state: RecentRunsState?, modifier: Modifier = Modifier) {
    if (state == null || state.latest.isEmpty()) return
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    HomeSection(stringResource(R.string.home_block_recent_title), modifier) {
        Column(Modifier.fillMaxWidth().testTag("home-recent-runs")) {
            state.latest.forEach { entry -> RecentRunRow(entry, format) }
        }
    }
}

@Composable
internal fun TopScriptsBlockContent(state: RecentRunsState?, modifier: Modifier = Modifier) {
    if (state == null || state.latest.isEmpty() || state.ranking.isEmpty()) return
    HomeSection(stringResource(R.string.home_block_top_title), modifier) {
        Column(Modifier.fillMaxWidth().testTag("home-top-scripts")) {
            state.ranking.forEachIndexed { index, rank ->
                Row(
                    Modifier.fillMaxWidth().padding(vertical = HomeRowPadding).testTag("home-top-script:$index"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        rank.configName,
                        style = MaterialTheme.typography.bodyMedium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        stringResource(
                            R.string.home_block_result_separator,
                            pluralStringResource(R.plurals.home_block_sessions, rank.sessions, rank.sessions),
                            pluralStringResource(R.plurals.home_block_loops, rank.totalRuns, rank.totalRuns),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}

@Composable
private fun RecentRunRow(entry: BattleLogEntry, format: DateFormat) {
    val completed = entry.completedRuns()
    val result = entry.recentRunResult()
    val outcome = completed?.let { pluralStringResource(R.plurals.home_block_completed_runs, it, it) }
        ?: entry.shownReason()
    val date = format.format(Date(entry.endedAt))
    val resultParts = listOfNotNull(
        result.averageTurns?.let { stringResource(R.string.battle_log_card_runs, result.runs, it) }
            ?: stringResource(R.string.home_run_count, result.runs),
        result.totalMs.milliseconds.stringify,
        result.apples?.let { stringResource(R.string.home_run_apples, it) },
    )
    Column(Modifier.fillMaxWidth().padding(vertical = HomeRowPadding).testTag("home-recent-run:${entry.id}")) {
        Text(
            entry.configName,
            style = MaterialTheme.typography.bodyMedium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            outcome?.let { stringResource(R.string.home_block_result_separator, date, it) } ?: date,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Text(
            resultParts.joinToString(" · "),
            modifier = Modifier.testTag("home-recent-run-result:${entry.id}"),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
