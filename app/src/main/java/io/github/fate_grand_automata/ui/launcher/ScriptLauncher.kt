package io.github.fate_grand_automata.ui.launcher

import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.prefs.core.SupportFilterStatus
import io.github.fate_grand_automata.runner.OwnerTestScript
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.ScriptModeEnum
import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.fate_grand_automata.scripts.prefs.IPreferences
import io.github.fate_grand_automata.scripts.weekly.AtlasRouteRepository
import io.github.fate_grand_automata.scripts.weekly.RouteItem
import io.github.fate_grand_automata.scripts.weekly.WeeklyLauncherPolicy
import io.github.fate_grand_automata.ui.FgaScreen
import io.github.fate_grand_automata.ui.prefs.remember

@Composable
fun ScriptLauncher(
    scriptMode: ScriptModeEnum,
    onResponse: (ScriptLauncherResponse) -> Unit,
    prefs: IPreferences,
    prefsCore: PrefsCore,
    onSidePanelExpanded: (Float) -> Unit = {},
    prepareWeekly: (AtlasRouteRepository.Dataset, List<RouteItem>, List<String>) -> Unit = { _, _, _ -> },
    prepareProbe: (AtlasRouteRepository.Dataset, List<RouteItem>, Boolean) -> Unit = { _, _, _ -> },
    ownerTests: List<OwnerTestScript> = emptyList(),
    initialPanel: LauncherPanel = LauncherPanel.None,
) {
    var shownMode by remember(scriptMode) { mutableStateOf(scriptMode) }
    // #719
    val server = SupportFilterServer.forGame(prefs.gameServer)
    val status by prefsCore.supportFilterStatus.collectAsState()
    val available = rememberSupportFilterOffered(prefsCore) && server != null && shownMode in CONFIG_LIST_MODES
    val filterOffered = available && status == SupportFilterStatus.Ready
    // #708
    var openPanel by remember(server) {
        mutableStateOf(
            when {
                initialPanel != LauncherPanel.None -> initialPanel
                available && prefsCore.supportFilterPanelOpen.get() -> LauncherPanel.SupportFilter
                else -> LauncherPanel.None
            },
        )
    }
    val weekly = remember { WeeklyPanelState() }
    val weeklyEnabled by prefsCore.weeklyRouteFeatureEnabled.remember()
    val filterOn = if (filterOffered) {
        key(server) { prefsCore.supportFilter(server).enabled.remember().value }
    } else {
        false
    }
    val filterServer = server.takeIf { filterOffered }
    // #695
    val panel = if (openPanel == LauncherPanel.SupportFilter && !filterOffered) LauncherPanel.None else openPanel
    fun toggle(target: LauncherPanel) {
        openPanel = if (panel == target) LauncherPanel.None else target
        onSidePanelExpanded(openPanel.widen)
        if (filterOffered) prefsCore.supportFilterPanelOpen.set(openPanel == LauncherPanel.SupportFilter)
    }
    LaunchedEffect(server, status) { if (panel != LauncherPanel.None) onSidePanelExpanded(panel.widen) }
    val filterPanel: (@Composable (Modifier, String?) -> Unit)? = if (panel == LauncherPanel.SupportFilter &&
        filterServer != null
    ) {
        { width, id -> key(filterServer) { SupportFilterLauncherPanel(prefsCore, id, filterServer, width) } }
    } else {
        null
    }
    FgaScreen {
        Column(
            modifier = Modifier
                .fillMaxSize(),
        ) {
            lateinit var responseBuilder: ScriptLauncherResponseBuilder
            Row(Modifier.weight(1f)) {
                val modifier = Modifier.weight(1f).fillMaxHeight()

                responseBuilder = when (shownMode) {
                    ScriptModeEnum.Battle -> expandedBattleLauncher(
                        prefs,
                        prefsCore,
                        panel == LauncherPanel.Weekly,
                        weekly,
                        prepareWeekly,
                        prepareProbe,
                        filterServer,
                        filterPanel,
                        modifier,
                    )

                    ScriptModeEnum.SupportImageMaker ->
                        battleLauncher(prefs, modifier, prefsCore, filterServer = filterServer, sidePanel = filterPanel)

                    ScriptModeEnum.FP -> fpLauncher(prefs, modifier)

                    ScriptModeEnum.Lottery -> lotteryLauncher(prefs, modifier)

                    ScriptModeEnum.PresentBox -> giftBoxLauncher(prefs, modifier)

                    ScriptModeEnum.CEEnhance -> ceEnhanceLauncher(modifier)

                    ScriptModeEnum.ServantLevel -> servantLevelLauncher(prefsCore.servantEnhancement, modifier)

                    ScriptModeEnum.SkillLevel -> skillLevelLauncher(prefs, SkillLevelMode.Skill, modifier)

                    ScriptModeEnum.AppendLevel -> skillLevelLauncher(prefs, SkillLevelMode.Append, modifier)

                    ScriptModeEnum.WeeklyRoute ->
                        battleLauncher(prefs, modifier, prefsCore, filterServer = filterServer, sidePanel = filterPanel)
                }
            }

            HorizontalDivider()

            Row(
                horizontalArrangement = Arrangement.SpaceBetween,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Row {
                    EnhancementLauncherPolicy.switchTarget(shownMode, prefs.gameServer)?.let { target ->
                        TextButton(onClick = { shownMode = target }) {
                            Text(
                                stringResource(
                                    if (target == ScriptModeEnum.CEEnhance) {
                                        R.string.switch_to_ce_enhancement
                                    } else {
                                        R.string.switch_to_servant_enhancement
                                    },
                                ),
                            )
                        }
                    }
                    if (scriptMode == ScriptModeEnum.SupportImageMaker) {
                        TextButton(onClick = { onResponse(ScriptLauncherResponse.SupportImageMaker) }) {
                            Text(stringResource(R.string.p_script_mode_support_image_maker))
                        }
                    }
                    // #568
                    ownerTests.filter { it.offeredFor(scriptMode) }.forEach { test ->
                        TextButton(onClick = { onResponse(ScriptLauncherResponse.OwnerTest(test)) }) {
                            Text(test.label(LocalContext.current))
                        }
                    }

                    if (scriptMode == ScriptModeEnum.Battle &&
                        WeeklyLauncherPolicy.offered(
                            weeklyEnabled,
                            prefs.gameServer is GameServer.Jp || prefs.gameServer is GameServer.Kr,
                        )
                    ) {
                        PanelButton(
                            selected = panel == LauncherPanel.Weekly,
                            onClick = { toggle(LauncherPanel.Weekly) },
                            label = stringResource(R.string.weekly_route_title),
                        )
                    }

                    if (filterOffered) {
                        PanelButton(
                            selected = panel == LauncherPanel.SupportFilter,
                            onClick = { toggle(LauncherPanel.SupportFilter) },
                            label = stringResource(
                                if (filterOn) R.string.support_filter_chip_on else R.string.support_filter_chip_off,
                            ),
                            modifier = Modifier.testTag(SUPPORT_FILTER_CHIP_TAG),
                        )
                    }
                }

                Row {
                    TextButton(onClick = { onResponse(ScriptLauncherResponse.Cancel) }) {
                        Text(stringResource(android.R.string.cancel))
                    }

                    TextButton(
                        onClick = { onResponse(responseBuilder.build()) },
                        enabled = responseBuilder.canBuild(),
                    ) {
                        Text(stringResource(android.R.string.ok))
                    }
                }
            }
        }
    }
}

// #708
@Composable
private fun PanelButton(selected: Boolean, onClick: () -> Unit, label: String, modifier: Modifier = Modifier) {
    TextButton(
        onClick = onClick,
        colors = if (selected) {
            ButtonDefaults.textButtonColors(
                containerColor = MaterialTheme.colorScheme.secondaryContainer,
                contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
            )
        } else {
            ButtonDefaults.textButtonColors()
        },
        modifier = modifier.semantics { this.selected = selected },
    ) { Text(label) }
}

enum class LauncherPanel(val widen: Float) { None(1f), Weekly(1.7f), SupportFilter(1.4f) }

private val CONFIG_LIST_MODES =
    setOf(ScriptModeEnum.Battle, ScriptModeEnum.SupportImageMaker, ScriptModeEnum.WeeklyRoute)

@Composable
private fun expandedBattleLauncher(
    prefs: IPreferences,
    core: PrefsCore,
    open: Boolean,
    weekly: WeeklyPanelState,
    prepare: (AtlasRouteRepository.Dataset, List<RouteItem>, List<String>) -> Unit,
    prepareProbe: (AtlasRouteRepository.Dataset, List<RouteItem>, Boolean) -> Unit,
    filterServer: SupportFilterServer?,
    filterPanel: (@Composable (Modifier, String?) -> Unit)?,
    modifier: Modifier,
): ScriptLauncherResponseBuilder {
    val context = LocalContext.current
    var left = ScriptLauncherResponseBuilder({ false }, { ScriptLauncherResponse.Cancel })
    Row(modifier) {
        left = battleLauncher(
            prefs,
            Modifier.weight(1f),
            core,
            showLimits =
            !open,
            filterServer = filterServer,
            sidePanel = filterPanel,
        )
        if (open) {
            WeeklyLauncherPanel(
                if (prefs.gameServer is GameServer.Kr) "KR" else "JP",
                core,
                weekly,
                Modifier.weight(0.7f),
            )
        }
    }
    return ScriptLauncherResponseBuilder(
        canBuild = {
            (
                left.canBuild() ||
                    WeeklyLauncherPolicy.action(
                        open,
                        weekly.chosen.map { it.count },
                    ) == WeeklyLauncherPolicy.Action.Empty
                ) &&
                (!open || !weekly.busy) &&
                (
                    !open ||
                        !weekly.probe ||
                        weekly.data?.let { weekly.probeItems(it, core.weeklyRoute.disabled.get()).isNotEmpty() } == true
                    )
        },
        build = {
            if (WeeklyLauncherPolicy.action(
                    open,
                    weekly.chosen.map { it.count },
                    weekly.probe,
                ) == WeeklyLauncherPolicy.Action.Empty
            ) {
                Toast.makeText(context, R.string.weekly_route_no_quests, Toast.LENGTH_SHORT).show()
                return@ScriptLauncherResponseBuilder ScriptLauncherResponse.Cancel
            }
            val data = weekly.data
            if (data != null &&
                open &&
                weekly.probe &&
                weekly.probeItems(data, core.weeklyRoute.disabled.get()).isNotEmpty()
            ) {
                prepareProbe(data, weekly.probeItems(data, core.weeklyRoute.disabled.get()), weekly.skipSucceeded)
                ScriptLauncherResponse.WeeklyRoute
            } else if (data != null &&
                !weekly.probe &&
                WeeklyLauncherPolicy.weekly(open, weekly.chosen.map { it.count })
            ) {
                prepare(data, weekly.chosen, weekly.manual)
                ScriptLauncherResponse.WeeklyRoute
            } else {
                left.build()
            }
        },
    )
}
