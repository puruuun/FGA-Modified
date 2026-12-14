package io.github.fate_grand_automata.ui.home

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import java.text.DateFormat
import java.util.Date

@Composable
internal fun HomeRecentRunsBlock(modifier: Modifier = Modifier, vm: HomeBlocksViewModel = viewModel()) {
    val state by vm.recent.collectAsState()
    RecentRunsBlockContent(state, modifier)
}

@Composable
internal fun RecentRunsBlockContent(state: RecentRunsState?, modifier: Modifier = Modifier) {
    if (state == null || state.latest.isEmpty()) return
    val format = remember { DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT) }
    Column(modifier.fillMaxWidth().padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(R.string.home_block_recent_title),
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
            modifier = Modifier.padding(horizontal = 4.dp),
        )
        Card(
            Modifier.fillMaxWidth().testTag("home-recent-runs"),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(
                Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                state.latest.forEach { entry -> RecentRunRow(entry, format) }
            }
        }
        if (state.ranking.isNotEmpty()) {
            Text(
                stringResource(R.string.home_block_top_title),
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 4.dp),
            )
            Card(
                Modifier.fillMaxWidth().testTag("home-top-scripts"),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(
                    Modifier.padding(horizontal = 10.dp, vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    state.ranking.forEachIndexed { index, rank ->
                        Row(
                            Modifier.fillMaxWidth().testTag("home-top-script:$index"),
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
    }
}

@Composable
private fun RecentRunRow(entry: BattleLogEntry, format: DateFormat) {
    val completed = entry.completedRuns()
    Column(
        Modifier.fillMaxWidth().testTag("home-recent-run:${entry.id}"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            entry.configName,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            stringResource(
                R.string.home_block_result_separator,
                format.format(Date(entry.endedAt)),
                completed?.let {
                    pluralStringResource(R.plurals.home_block_completed_runs, it, it)
                } ?: entry.reasonText,
            ),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}
