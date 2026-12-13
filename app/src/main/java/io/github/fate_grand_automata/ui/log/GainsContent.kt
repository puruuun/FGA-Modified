package io.github.fate_grand_automata.ui.log

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.util.grouped
import java.text.DateFormat
import java.util.Date

/** [loadBattles] reads the per-battle rows of a stored entry; without it the rows already in [gains] are used. */
internal fun LazyListScope.gainsContent(
    gains: RunGains,
    names: GameNameMap,
    loadBattles: (suspend () -> List<BattleGains>?)? = null,
    entryId: String? = null,
) {
    item {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.capture_gains_title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.capture_gains_battles, gains.capturedBattles.toLong().grouped()))
            if (gains.missingBattles > 0) {
                Text(
                    stringResource(R.string.capture_gains_missing, gains.missingBattles.toLong().grouped()),
                    color = MaterialTheme.colorScheme.error,
                )
            }
            ResourceGroups(battleResources(gains), names)
            GainLine(stringResource(R.string.capture_gains_exp), gains.masterExp)
            val bondRows = gains.displayBond()
            if (bondRows.isNotEmpty()) {
                Text(
                    stringResource(R.string.capture_gains_bond),
                    style = MaterialTheme.typography.titleSmall,
                )
            }
            bondRows.forEach { GainLine(names.servant(it.svtId), it.points, max = it.max) }
            BattleBreakdown(gains, names, loadBattles, entryId)
        }
    }
}

@Composable
private fun GainLine(name: String, count: Long?, prefix: String = "+", max: Boolean = false) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(name, Modifier.weight(1f))
        val text = count?.let { "$prefix${it.grouped()}" } ?: stringResource(R.string.capture_gains_unknown)
        Text(if (max) "$text ${stringResource(R.string.capture_gains_bond_max)}" else text)
    }
}

@Composable
private fun BattleBreakdown(
    gains: RunGains,
    names: GameNameMap,
    loadBattles: (suspend () -> List<BattleGains>?)?,
    entryId: String?,
) {
    // Keyed by entry: the two-pane layout reuses this composable when another entry is selected.
    var expanded by rememberSaveable(entryId) { mutableStateOf(false) }
    TextButton(onClick = { expanded = !expanded }) {
        Text(stringResource(if (expanded) R.string.capture_gains_collapse else R.string.capture_gains_breakdown))
    }
    if (!expanded) return
    // Read only while the breakdown is open and dropped with the screen (issue #280). Null = still loading.
    val loaded by produceState<Loaded?>(null, entryId, gains.storedBattleCount) {
        value = Loaded(if (loadBattles == null) gains.battles else loadBattles())
    }
    val battles = loaded?.battles
    if (loaded == null) {
        CircularProgressIndicator(Modifier.padding(8.dp))
    } else if (battles == null) {
        Text(stringResource(R.string.capture_gains_unknown))
    } else {
        battles.forEachIndexed { index, battle ->
            Column(Modifier.padding(vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    stringResource(
                        R.string.capture_gains_battle,
                        (index + 1).toLong().grouped(),
                        battle.questId?.toString() ?: stringResource(R.string.capture_gains_unknown),
                    ),
                    style = MaterialTheme.typography.titleSmall,
                )
                Text(
                    DateFormat.getDateTimeInstance(
                        DateFormat.SHORT,
                        DateFormat.MEDIUM,
                    ).format(Date(battle.time * 1000)),
                )
                ResourceGroups(battleResources(RunGains(items = battle.items, qp = battle.qp)), names)
                GainLine(stringResource(R.string.capture_gains_exp), battle.masterExp)
                battle.displayBond().forEach { GainLine(names.servant(it.svtId), it.points, max = it.max) }
            }
        }
    }
}

private class Loaded(val battles: List<BattleGains>?)
