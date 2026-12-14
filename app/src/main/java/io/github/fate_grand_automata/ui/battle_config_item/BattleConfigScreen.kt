package io.github.fate_grand_automata.ui.battle_config_item

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.ExecutionProfileCore
import io.github.fate_grand_automata.scripts.enums.CardAffinityEnum
import io.github.fate_grand_automata.scripts.enums.CardPrioritySplit
import io.github.fate_grand_automata.scripts.enums.CardPriorityStyle
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.enums.SpamEnum
import io.github.fate_grand_automata.scripts.models.CardPriorityPerWave
import io.github.fate_grand_automata.scripts.models.CardScore
import io.github.fate_grand_automata.scripts.models.PerEntrySettings
import io.github.fate_grand_automata.scripts.modules.ChainPriorityAvailability
import io.github.fate_grand_automata.scripts.modules.FaceCardCheckPolicy
import io.github.fate_grand_automata.scripts.modules.FaceCardReason
import io.github.fate_grand_automata.scripts.modules.FaceCardReasonKind
import io.github.fate_grand_automata.ui.AdaptiveColumns
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.VerticalDivider
import io.github.fate_grand_automata.ui.card_priority.getColorRes
import io.github.fate_grand_automata.ui.dialog.FgaDialog
import io.github.fate_grand_automata.ui.prefs.EditTextPreference
import io.github.fate_grand_automata.ui.prefs.LocalPreferenceContainerColor
import io.github.fate_grand_automata.ui.prefs.Preference
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.util.stringRes
import io.github.fate_grand_automata.util.toSp
import kotlinx.coroutines.flow.drop

@Composable
fun BattleConfigScreen(vm: BattleConfigScreenViewModel, navigate: (BattleConfigDestination) -> Unit) {
    val context = LocalContext.current

    val battleConfigExport =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            vm.export(context, uri)
        }

    val maxSkillText by vm.maxSkillText.collectAsState("")

    BattleConfigContent(
        config = vm.battleConfigCore,
        maxSkillText = maxSkillText,
        onExport = { battleConfigExport.launch("${vm.battleConfig.name}.fga") },
        onCopy = {
            val id = vm.createCopyAndReturnId(context)
            navigate(BattleConfigDestination.Other(id))
        },
        onDelete = {
            vm.delete()
            navigate(BattleConfigDestination.Back)
        },
        navigate = navigate,
    )
}

@Composable
internal fun ServerChangeEffect(config: BattleConfigCore, onChanged: () -> Unit) {
    val current by rememberUpdatedState(onChanged)
    LaunchedEffect(config) {
        config.server.asFlow().drop(1).collect { current() }
    }
}

@Composable
fun BattleConfigPane(
    vm: BattleConfigScreenViewModel,
    onCopied: (String) -> Unit,
    onDeleted: () -> Unit,
    onNameNotesEdited: () -> Unit,
    onServerChanged: () -> Unit,
    paneSubtitle: String?,
    navigate: (BattleConfigDestination) -> Unit,
) {
    val context = LocalContext.current

    ServerChangeEffect(vm.battleConfigCore, onServerChanged)

    val battleConfigExport =
        rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
            vm.export(context, uri)
        }

    val maxSkillText by vm.maxSkillText.collectAsState("")

    BattleConfigContent(
        config = vm.battleConfigCore,
        maxSkillText = maxSkillText,
        onExport = { battleConfigExport.launch("${vm.battleConfig.name}.fga") },
        onCopy = { onCopied(vm.createCopyAndReturnId(context)) },
        onDelete = {
            vm.delete()
            onDeleted()
        },
        navigate = navigate,
        paneMode = true,
        onNameNotesEdited = onNameNotesEdited,
        paneSubtitle = paneSubtitle,
    )
}

sealed class BattleConfigDestination {
    data class SkillMaker(val profileIndex: Int = 0) : BattleConfigDestination()
    data class CardPriority(val profileIndex: Int = 0) : BattleConfigDestination()
    object Spam : BattleConfigDestination()
    object PreferredSupport : BattleConfigDestination()
    object Back : BattleConfigDestination()
    class Other(val id: String) : BattleConfigDestination()
}

@Composable
internal fun BattleConfigContent(
    config: BattleConfigCore,
    maxSkillText: String,
    onExport: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    navigate: (BattleConfigDestination) -> Unit,
    paneMode: Boolean = false,
    onNameNotesEdited: () -> Unit = {},
    paneSubtitle: String? = null,
) {
    CompositionLocalProvider(LocalPreferenceContainerColor provides Color.Transparent) {
        BattleConfigContentBody(
            config, maxSkillText, onExport, onCopy, onDelete, navigate, paneMode, onNameNotesEdited, paneSubtitle,
        )
    }
}

@Composable
private fun BattleConfigContentBody(
    config: BattleConfigCore,
    maxSkillText: String,
    onExport: () -> Unit,
    onCopy: () -> Unit,
    onDelete: () -> Unit,
    navigate: (BattleConfigDestination) -> Unit,
    paneMode: Boolean = false,
    onNameNotesEdited: () -> Unit = {},
    paneSubtitle: String? = null,
) {
    val startMode by config.commandStartMode.remember()
    val secondEnabled by config.secondaryStartEnabled.remember()
    val cardCountMode = startMode == CommandStartMode.CardCount
    val showSecond = cardCountMode && secondEnabled

    AdaptiveColumns { adaptiveTwoColumns ->
        val twoColumns = adaptiveTwoColumns && !paneMode
        Column(
            modifier = Modifier
                .fillMaxSize(),
        ) {
            val deleteConfirmDialog = FgaDialog()
            deleteConfirmDialog.build {
                title(stringResource(R.string.battle_config_item_delete_confirm_title))
                message(stringResource(R.string.battle_config_item_delete_confirm_message))

                buttons(
                    onSubmit = onDelete,
                    okLabel = stringResource(R.string.battle_config_item_delete_confirm_ok),
                )
            }

            var actionsExpanded by remember { mutableStateOf(false) }
            var nameNotesOpen by remember { mutableStateOf(false) }

            if (nameNotesOpen) {
                AlertDialog(
                    onDismissRequest = {
                        nameNotesOpen = false
                        onNameNotesEdited()
                    },
                    text = { NameCard(config) },
                    confirmButton = {
                        TextButton(
                            onClick = {
                                nameNotesOpen = false
                                onNameNotesEdited()
                            },
                        ) {
                            Text(stringResource(android.R.string.ok))
                        }
                    },
                )
            }

            val actionsMenu: @Composable () -> Unit = {
                Box {
                    IconButton(onClick = { actionsExpanded = true }) {
                        Icon(
                            Icons.Default.MoreVert,
                            contentDescription = stringResource(R.string.p_more_options),
                        )
                    }

                    DropdownMenu(
                        expanded = actionsExpanded,
                        onDismissRequest = { actionsExpanded = false },
                    ) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.battle_config_item_export)) },
                            leadingIcon = { Icon(Icons.Default.FileDownload, contentDescription = null) },
                            onClick = {
                                actionsExpanded = false
                                onExport()
                            },
                        )

                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.battle_config_item_copy)) },
                            leadingIcon = { Icon(Icons.Default.ContentCopy, contentDescription = null) },
                            onClick = {
                                actionsExpanded = false
                                onCopy()
                            },
                        )

                        DropdownMenuItem(
                            text = {
                                Text(
                                    stringResource(R.string.battle_config_item_delete),
                                    color = MaterialTheme.colorScheme.error,
                                )
                            },
                            leadingIcon = {
                                Icon(
                                    Icons.Default.Delete,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.error,
                                )
                            },
                            onClick = {
                                actionsExpanded = false
                                deleteConfirmDialog.show()
                            },
                        )
                    }
                }
            }

            if (paneMode) {
                PaneHeader(
                    config = config,
                    subtitle = paneSubtitle,
                    onEditNameNotes = { nameNotesOpen = true },
                    actions = actionsMenu,
                )
            } else {
                Heading(
                    text = stringResource(R.string.battle_config_edit),
                    trailing = actionsMenu,
                )
            }

            Box(modifier = Modifier.weight(1f)) {
                if (twoColumns) {
                    LazyVerticalStaggeredGrid(
                        columns = StaggeredGridCells.Fixed(2),
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        item {
                            Column {
                                NameCard(config)
                                CommandsCard(config, cardCountMode, showSecond, navigate)
                                SummaryCard(config, cardCountMode, showSecond, navigate)
                            }
                        }

                        item {
                            Column(modifier = Modifier.padding(top = 16.dp)) {
                                SupportGroup(
                                    config = config.support,
                                    goToPreferred = { navigate(BattleConfigDestination.PreferredSupport) },
                                    maxSkillText = maxSkillText,
                                )
                                CommandStartGroup(config)
                                ShuffleCardsGroup(config)
                            }
                        }
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                    ) {
                        if (paneMode) {
                            item { Spacer(Modifier.height(16.dp)) }
                        } else {
                            item { NameCard(config) }
                        }

                        item { CommandsCard(config, cardCountMode, showSecond, navigate) }

                        item { SummaryCard(config, cardCountMode, showSecond, navigate) }

                        item {
                            SupportGroup(
                                config = config.support,
                                goToPreferred = { navigate(BattleConfigDestination.PreferredSupport) },
                                maxSkillText = maxSkillText,
                            )
                        }

                        item { CommandStartGroup(config) }

                        item { ShuffleCardsGroup(config) }
                    }
                }
            }
        }
    }
}

internal const val PANE_TITLE_TAG = "pane_title"
internal const val PANE_SUBTITLE_TAG = "pane_subtitle"
internal const val PANE_EDIT_NAME_TAG = "pane_edit_name"

@Composable
private fun PaneHeader(
    config: BattleConfigCore,
    subtitle: String?,
    onEditNameNotes: () -> Unit,
    actions: @Composable () -> Unit,
) {
    Column(modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp),
        ) {
            val name by config.name.remember()

            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    name,
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f, fill = false)
                        .testTag(PANE_TITLE_TAG),
                )

                IconButton(
                    onClick = onEditNameNotes,
                    modifier = Modifier.testTag(PANE_EDIT_NAME_TAG),
                ) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = stringResource(R.string.battle_config_item_edit_name_notes),
                    )
                }
            }

            actions()
        }

        if (subtitle != null) {
            Text(
                subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .padding(horizontal = 16.dp)
                    .testTag(PANE_SUBTITLE_TAG),
            )
        }
    }
}

@Composable
private fun NameCard(config: BattleConfigCore) {
    Card(
        modifier = Modifier
            .padding(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.editorCardTag()) {
            config.name.EditTextPreference(
                title = stringResource(R.string.p_battle_config_name),
                validate = { it.isNotBlank() },
                singleLine = true,
            )

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            val notesHint = stringResource(R.string.battle_config_notes_hint)

            config.notes.EditTextPreference(
                title = stringResource(R.string.p_battle_config_notes),
                summary = { it.ifBlank { notesHint } },
            )
        }
    }
}

@Composable
private fun CommandsCard(
    config: BattleConfigCore,
    cardCountMode: Boolean,
    showSecond: Boolean,
    navigate: (BattleConfigDestination) -> Unit,
) {
    val thirdEnabled by config.tertiaryStartEnabled.remember()
    val showThird = showSecond && thirdEnabled
    Card(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.editorCardTag()) {
            SkillCommandGroup(
                config = config.execution,
                supportPrefs = config.support,
                title = if (cardCountMode) {
                    stringResource(R.string.command_start_edit_command, 1)
                } else {
                    stringResource(R.string.p_battle_config_cmd)
                },
                openSkillMaker = { navigate(BattleConfigDestination.SkillMaker()) },
            )
            if (showSecond) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SkillCommandGroup(
                    config = config.secondaryExecution,
                    supportPrefs = config.support,
                    title = stringResource(R.string.command_start_edit_command, 2),
                    openSkillMaker = { navigate(BattleConfigDestination.SkillMaker(1)) },
                )
            }
            if (showThird) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                SkillCommandGroup(
                    config = config.tertiaryExecution,
                    supportPrefs = config.support,
                    title = stringResource(R.string.command_start_edit_command, 3),
                    openSkillMaker = { navigate(BattleConfigDestination.SkillMaker(2)) },
                )
            }
        }
    }
}

@Composable
private fun SummaryCard(
    config: BattleConfigCore,
    cardCountMode: Boolean,
    showSecond: Boolean,
    navigate: (BattleConfigDestination) -> Unit,
) {
    val thirdEnabled by config.tertiaryStartEnabled.remember()
    val showThird = showSecond && thirdEnabled
    Card(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .padding(bottom = 5.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.editorCardTag()) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .height(IntrinsicSize.Min),
            ) {
                config.materials.Materials(Modifier.weight(1f))

                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                val spam by config.spam.remember()
                val spamEnabled = remember(spam) {
                    spam.any { servant ->
                        servant.np.spam != SpamEnum.None ||
                            servant.skills.any { it.spam != SpamEnum.None }
                    }
                }

                ConfigSummaryCell(
                    label = stringResource(R.string.p_spam_spam),
                    onClick = { navigate(BattleConfigDestination.Spam) },
                    modifier = Modifier.weight(1f),
                ) {
                    ConfigSummaryValue(
                        stringResource(
                            if (spamEnabled) {
                                R.string.config_state_on
                            } else {
                                R.string.config_state_off
                            },
                        ),
                    )
                }

                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                ServerSelection(config, Modifier.weight(1f))

                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                PartySelection(config, Modifier.weight(1f))

                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                RaidDelay(config = config, modifier = Modifier.weight(1f))

                VerticalDivider(color = MaterialTheme.colorScheme.outlineVariant)

                TurnLimitRetreat(
                    config = config,
                    modifier = Modifier.weight(1f),
                )
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)

            if (cardCountMode) {
                ProfilePriorityPreference(config.execution, 0, navigate)
            } else {
                Preference(
                    title = { EditorSectionTitle(stringResource(R.string.p_battle_config_card_priority)) },
                    summary = { CardPrioritySummary(config.execution) },
                    onClick = { navigate(BattleConfigDestination.CardPriority()) },
                )
            }
            if (showSecond) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ProfilePriorityPreference(config.secondaryExecution, 1, navigate)
            }
            if (showThird) {
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                ProfilePriorityPreference(config.tertiaryExecution, 2, navigate)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            FaceCardCheckLine(config)
        }
    }
}

@Composable
private fun ProfilePriorityPreference(
    profile: ExecutionProfileCore,
    index: Int,
    navigate: (BattleConfigDestination) -> Unit,
) {
    Preference(
        title = { EditorSectionTitle(stringResource(R.string.command_start_edit_priority, index + 1)) },
        summary = { CardPrioritySummary(profile) },
        onClick = { navigate(BattleConfigDestination.CardPriority(index)) },
    )
}

@Composable
private fun profileInput(profile: ExecutionProfileCore): FaceCardCheckPolicy.ProfileInput {
    val skillCommand by profile.skillCommand.remember()
    val cardPriority by profile.cardPriority.remember()
    val split by profile.cardPrioritySplit.remember()
    val legacyStyle by profile.cardPriorityStyle.remember()
    val styles by profile.cardPriorityStyles.remember()
    val legacyServantPriority by profile.useServantPriority.remember()
    val servantPriorities by profile.useServantPriorities.remember()
    val braveChains by profile.braveChains.remember()
    val chainPriorities by profile.useChainPriorities.remember()
    return FaceCardCheckPolicy.ProfileInput(
        skillCommand = skillCommand,
        entryCount = cardPriority.size,
        prioritySplit = split,
        legacyStyle = legacyStyle,
        styles = styles,
        legacyServantPriority = legacyServantPriority,
        servantPriorities = servantPriorities,
        braveChains = FaceCardCheckPolicy.braveChainsForCheck(braveChains, ChainPriorityAvailability.SHOWN),
        chainPriorities = if (ChainPriorityAvailability.SHOWN) chainPriorities else emptyList(),
    )
}

@Composable
private fun FaceCardCheckLine(config: BattleConfigCore) {
    val startMode by config.commandStartMode.remember()
    val secondEnabled by config.secondaryStartEnabled.remember()
    val shuffle by config.shuffleCards.remember()
    val primary = profileInput(config.execution)
    val secondary = profileInput(config.secondaryExecution)
    val thirdEnabled by config.tertiaryStartEnabled.remember()
    val tertiary = profileInput(config.tertiaryExecution)

    val decision = FaceCardCheckPolicy.decide(
        FaceCardCheckPolicy.Input(startMode, secondEnabled, shuffle, primary, secondary, thirdEnabled, tertiary),
    )
    val text = decision.reason?.takeIf { decision.enabled }?.let {
        stringResource(R.string.face_card_check_auto_on, faceCardReasonText(it))
    } ?: stringResource(R.string.face_card_check_auto_off)

    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun faceCardReasonText(reason: FaceCardReason): String {
    val entry = reason.entry?.let {
        (if (reason.turnSplit) "T" else "W") + "${it + 1}" + if (reason.profile > 0) " (${reason.profile + 1})" else ""
    } ?: ""
    return when (reason.kind) {
        FaceCardReasonKind.ServantStyle -> stringResource(R.string.face_card_reason_servant_style, entry)
        FaceCardReasonKind.ServantPriority -> stringResource(R.string.face_card_reason_servant_priority, entry)
        FaceCardReasonKind.BraveChains -> stringResource(R.string.face_card_reason_brave_chains, entry)
        FaceCardReasonKind.ChainPriority -> stringResource(R.string.face_card_reason_chain_priority, entry)
        FaceCardReasonKind.NpMatchingShuffle -> stringResource(R.string.face_card_reason_np_matching_shuffle)
        FaceCardReasonKind.HakunoShuffle -> stringResource(R.string.face_card_reason_hakuno_shuffle)
        FaceCardReasonKind.CardCountStart -> stringResource(R.string.face_card_reason_card_count)
    }
}

private val CardScore.color: Color
    @Composable get() {
        return colorResource(getColorRes())
    }

internal const val CHAIN_SUMMARY_TAG = "chainSummary"

@Composable
private fun CardPrioritySummary(profile: ExecutionProfileCore) {
    val cardPriority by profile.cardPriority.remember()
    val servantCards by profile.servantCardPriority.remember()
    val split by profile.cardPrioritySplit.remember()
    val legacyStyle by profile.cardPriorityStyle.remember()
    val styles by profile.cardPriorityStyles.remember()
    val legacyServantPriority by profile.useServantPriority.remember()
    val servantPriorities by profile.useServantPriorities.remember()
    val chainFlags by profile.useChainPriorities.remember()
    val chainOrder by profile.chainPriority.remember()

    val effectiveStyles = PerEntrySettings.withLegacy(styles, legacyStyle)
    val effectiveFlags = PerEntrySettings.withLegacy(servantPriorities, legacyServantPriority)

    Column(
        modifier = Modifier
            .padding(vertical = 5.dp),
    ) {
        cardPriority.forEachIndexed { wave, affinityPriorities ->
            val servantStyle = PerEntrySettings.at(effectiveStyles, wave, CardPriorityStyle.Affinity) ==
                CardPriorityStyle.Servant
            val servantPriorityOn = !servantStyle && PerEntrySettings.at(effectiveFlags, wave, false)
            val chainPriorityOn = ChainPriorityAvailability.SHOWN && !servantStyle &&
                PerEntrySettings.at(chainFlags, wave, false)
            val priorities: List<Pair<String, CardScore>> =
                if (servantStyle) {
                    servantCards.atWave(wave).map {
                        it.toString() to
                            CardScore(it.type, CardAffinityEnum.Normal)
                    }
                } else {
                    affinityPriorities.map { it.toString() to it }
                }
            Row(
                modifier = Modifier
                    .padding(vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    (if (split == CardPrioritySplit.Turn) "T" else "W") + "${wave + 1}: ",
                    modifier = Modifier
                        .padding(end = 16.dp),
                    style = MaterialTheme.typography.bodyMedium,
                )

                Column {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Card(
                            colors = CardDefaults.cardColors(
                                containerColor = MaterialTheme.colorScheme.surfaceVariant,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                            ),
                        ) {
                            val priorityString = buildAnnotatedString {
                                priorities.forEachIndexed { index, it ->
                                    if (index != 0) {
                                        withStyle(
                                            style = SpanStyle(
                                                fontFamily = MaterialTheme.typography.bodyMedium.fontFamily,
                                                fontWeight = MaterialTheme.typography.bodyMedium.fontWeight,
                                                fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                                                letterSpacing = MaterialTheme.typography.bodyMedium.letterSpacing,
                                            ),
                                        ) {
                                            append(",")
                                        }
                                        withStyle(
                                            style = SpanStyle(
                                                letterSpacing = 4.dp.toSp(),
                                            ),
                                        ) {
                                            append(" ")
                                        }
                                    }
                                    withStyle(
                                        style = SpanStyle(
                                            fontFamily = MaterialTheme.typography.bodyMedium.fontFamily,
                                            fontWeight = MaterialTheme.typography.bodyMedium.fontWeight,
                                            fontSize = MaterialTheme.typography.bodyMedium.fontSize,
                                            letterSpacing = MaterialTheme.typography.bodyMedium.letterSpacing,
                                            color = it.second.color,
                                            shadow = Shadow(
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                offset = Offset(1f, 1f),
                                                blurRadius = 0f,
                                            ),
                                        ),
                                    ) {
                                        append(it.first)
                                    }
                                }
                            }
                            Text(
                                text = priorityString,
                                modifier = Modifier.padding(horizontal = 5.dp),
                                textAlign = TextAlign.Justify,
                            )
                        }

                        if (servantPriorityOn) {
                            Text(
                                stringResource(R.string.card_priority_summary_servant_priority),
                                modifier = Modifier.padding(start = 8.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }

                    if (chainPriorityOn) {
                        val order = chainOrder.enabledAtWave(wave).map { stringResource(it.stringRes) }
                        Text(
                            stringResource(R.string.card_priority_summary_chain_priority, order.joinToString(">")),
                            modifier = Modifier
                                .padding(top = 2.dp)
                                .testTag(CHAIN_SUMMARY_TAG),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}
