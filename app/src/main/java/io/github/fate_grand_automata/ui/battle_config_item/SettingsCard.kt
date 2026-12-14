package io.github.fate_grand_automata.ui.battle_config_item

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.scripts.enums.SpamEnum
import io.github.fate_grand_automata.ui.prefs.remember

internal const val SETTINGS_CARD_TAG = "settings-card"
internal val SETTINGS_ONE_ROW_MIN_WIDTH = 600.dp
private val EditorHorizontalPadding = 16.dp

@Composable
internal fun SettingsCard(config: BattleConfigCore, navigate: (BattleConfigDestination) -> Unit) {
    Card(
        modifier = Modifier
            .padding(horizontal = EditorHorizontalPadding)
            .padding(bottom = 16.dp)
            .testTag(SETTINGS_CARD_TAG),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        BoxWithConstraints(modifier = Modifier.editorCardTag().fillMaxWidth()) {
            val oneRow = maxWidth + EditorHorizontalPadding * 2 >= SETTINGS_ONE_ROW_MIN_WIDTH
            val tiles: List<@Composable (Modifier) -> Unit> = listOf(
                { m -> config.materials.Materials(m) },
                { m -> SpamTile(config, navigate, m) },
                { m -> ServerSelection(config, m) },
                { m -> PartySelection(config, m) },
                { m -> RaidDelay(config = config, modifier = m) },
                { m -> TurnLimitRetreat(config = config, modifier = m) },
            )
            Column(
                modifier = Modifier.padding(8.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                tiles.chunked(if (oneRow) 6 else 3).forEach { rowTiles ->
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(IntrinsicSize.Min),
                    ) {
                        rowTiles.forEach { tile -> tile(Modifier.weight(1f).fillMaxHeight()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun SpamTile(config: BattleConfigCore, navigate: (BattleConfigDestination) -> Unit, modifier: Modifier) {
    val spam by config.spam.remember()
    val spamEnabled = remember(spam) {
        spam.any { servant ->
            servant.np.spam != SpamEnum.None ||
                servant.skills.any { it.spam != SpamEnum.None }
        }
    }

    SettingsTile(
        label = stringResource(R.string.p_spam_spam),
        icon = Icons.Default.Repeat,
        isSet = spamEnabled,
        onClick = { navigate(BattleConfigDestination.Spam) },
        modifier = modifier,
    ) {
        ConfigSummaryValue(
            stringResource(if (spamEnabled) R.string.config_state_on else R.string.config_state_off),
        )
    }
}
