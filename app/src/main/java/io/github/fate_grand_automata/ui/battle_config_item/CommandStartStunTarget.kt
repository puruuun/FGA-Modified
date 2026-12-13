package io.github.fate_grand_automata.ui.battle_config_item

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.Pref
import io.github.fate_grand_automata.scripts.models.EnemyTarget
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.ui.skill_maker.SkillMakerEnemyTarget

private val MinTargetWidth = 440.dp
internal const val STUN_DIALOG_SURFACE_TAG = "stun_dialog_surface"
internal const val STUN_DIALOG_ACTIONS_TAG = "stun_dialog_actions"

@Composable
internal fun StunTargetPreference(pref: Pref<String>) {
    var code by pref.remember()
    var open by rememberSaveable { mutableStateOf(false) }
    val known = EnemyTarget.fromCode(code) != null
    Preference(
        title = stringResource(R.string.command_start_stun_target),
        summary = if (known) "t$code" else stringResource(R.string.command_start_stun_target_none),
        onClick = { open = true },
    )
    if (open) {
        StunTargetDialog(
            selected = code.takeIf { known },
            onSelect = {
                code = it
                open = false
            },
            onClear = {
                code = ""
                open = false
            },
            onDismiss = { open = false },
        )
    }
}

@Composable
private fun StunTargetDialog(
    selected: String?,
    onSelect: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(
            shape = MaterialTheme.shapes.extraLarge,
            modifier = Modifier.fillMaxWidth(0.95f).testTag(STUN_DIALOG_SURFACE_TAG),
        ) {
            Column {
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val contentWidth = maxOf(maxWidth, MinTargetWidth)
                    Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                        Box(Modifier.width(contentWidth)) {
                            SkillMakerEnemyTarget(selected = selected, onSelect = onSelect, compact = true)
                        }
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth().padding(8.dp).testTag(STUN_DIALOG_ACTIONS_TAG),
                    horizontalArrangement = Arrangement.End,
                ) {
                    TextButton(onClick = onClear) { Text(stringResource(R.string.command_start_stun_target_none)) }
                    TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) }
                }
            }
        }
    }
}
