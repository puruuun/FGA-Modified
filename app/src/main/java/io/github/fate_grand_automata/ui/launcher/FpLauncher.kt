package io.github.fate_grand_automata.ui.launcher

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.scripts.modules.FpBannerReturn
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.ui.FGASwitchColors
import io.github.fate_grand_automata.ui.Stepper

@Composable
fun fpLauncher(prefs: IPreferences, modifier: Modifier = Modifier): ScriptLauncherResponseBuilder {
    var shouldLimit by remember { mutableStateOf(prefs.shouldLimitFP) }
    var rollLimit by remember { mutableStateOf(prefs.limitFP) }
    var autoSell by remember { mutableStateOf(prefs.fpAutoSell) }
    var bannerPosition by remember { mutableStateOf(prefs.fpBannerPosition.coerceIn(FpBannerReturn.POSITIONS)) }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(top = 5.dp),
    ) {
        Text(
            stringResource(R.string.p_script_mode_fp),
            style = MaterialTheme.typography.titleLarge,
        )

        HorizontalDivider(
            modifier = Modifier
                .padding(5.dp)
                .padding(bottom = 16.dp),
        )

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
            modifier = Modifier
                .fillMaxWidth()
                .clickable { shouldLimit = !shouldLimit },
        ) {
            Text(
                stringResource(R.string.p_roll_limit),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.secondary,
            )

            Switch(
                checked = shouldLimit,
                onCheckedChange = { shouldLimit = it },
                colors = FGASwitchColors(),
            )
        }

        Box(
            modifier = Modifier.align(Alignment.End),
        ) {
            Stepper(
                value = rollLimit,
                onValueChange = { rollLimit = it },
                valueRange = 1..999,
                enabled = shouldLimit,
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 8.dp))
        Text(stringResource(R.string.fp_sell_title), style = MaterialTheme.typography.titleMedium)
        if (!prefs.fpSellStableBuild) {
            Text(stringResource(R.string.fp_sell_safety), style = MaterialTheme.typography.bodySmall)
        }
        fpSellSwitch(R.string.fp_auto_sell, prefs.fpAutoSell) {
            prefs.fpAutoSell = it
            autoSell = it
        }
        Text(
            stringResource(R.string.fp_sell_warning),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.error,
            fontWeight = FontWeight.Bold,
        )
        if (autoSell) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(R.string.fp_banner_position),
                    style = MaterialTheme.typography.bodyLarge,
                    modifier = Modifier.weight(1f),
                )
                Stepper(
                    value = bannerPosition,
                    onValueChange = {
                        bannerPosition = it
                        prefs.fpBannerPosition = it
                    },
                    valueRange = FpBannerReturn.POSITIONS,
                )
            }
            Text(stringResource(R.string.fp_banner_position_summary), style = MaterialTheme.typography.bodySmall)
        }
        if (!prefs.fpSellStableBuild) {
            fpSellSwitch(R.string.fp_sell_dry_run, prefs.fpSellDryRun) { prefs.fpSellDryRun = it }
        }
    }

    // Keep the sale options with the FP launch controls.
    return ScriptLauncherResponseBuilder(
        canBuild = { true },
        build = {
            ScriptLauncherResponse.FP(
                if (shouldLimit) rollLimit else null,
            )
        },
    )
}

@Composable
private fun fpSellSwitch(label: Int, initial: Boolean, save: (Boolean) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    Row(
        Modifier.fillMaxWidth().clickable {
            value = !value
            save(value)
        },
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(label), modifier = Modifier.weight(1f))
        Switch(value, onCheckedChange = {
            value = it
            save(it)
        }, colors = FGASwitchColors())
    }
}
