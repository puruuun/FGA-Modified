package io.github.fate_grand_automata.ui.battle_config_item

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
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
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.colorResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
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
    onNameEdited: () -> Unit,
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
        onNameEdited = onNameEdited,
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
    onNameEdited: () -> Unit = {},
    paneSubtitle: String? = null,
) {
    CompositionLocalProvider(LocalPreferenceContainerColor provides Color.Transparent) {
        BattleConfigContentBody(
            config, maxSkillText, onExport, onCopy, onDelete, navigate, paneMode, onNameEdited, paneSubtitle,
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
    onNameEdited: () -> Unit = {},
    paneSubtitle: String? = null,
) {
    val startMode by config.commandStartMode.remember()
    val cardCountMode = startMode == CommandStartMode.CardCount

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

            val faceText = faceCardCheckText(config)

            if (paneMode) {
                PaneHeader(
                    config = config,
                    subtitle = listOfNotNull(paneSubtitle, faceText).joinToString(" · "),
                    onNameEdited = onNameEdited,
                    actions = actionsMenu,
                )
            } else {
                Heading(
                    text = stringResource(R.string.battle_config_edit),
                    trailing = actionsMenu,
                )
                Text(
                    faceText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 16.dp),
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
                                NameCard(config, onNameEdited)
                                CommandsCard(config, cardCountMode, navigate)
                                SettingsCard(config, navigate)
                                SummaryCard(config, cardCountMode, navigate)
                            }
                        }

                        item {
                            Column(modifier = Modifier.padding(top = 16.dp)) {
                                SupportGroup(
                                    config = config.support,
                                    goToPreferred = { navigate(BattleConfigDestination.PreferredSupport) },
                                    maxSkillText = maxSkillText,
                                )
                                CommandStartGroup(config, navigate)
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
                            item { NameCard(config, onNameEdited) }
                        }

                        item { CommandsCard(config, cardCountMode, navigate) }

                        item { SettingsCard(config, navigate) }

                        item { SummaryCard(config, cardCountMode, navigate) }

                        item {
                            SupportGroup(
                                config = config.support,
                                goToPreferred = { navigate(BattleConfigDestination.PreferredSupport) },
                                maxSkillText = maxSkillText,
                            )
                        }

                        item { CommandStartGroup(config, navigate) }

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
internal const val NAME_FIELD_TAG = "config_name_field"
internal const val NAME_SAVE_TAG = "config_name_save"
internal const val NAME_CANCEL_TAG = "config_name_cancel"

@Composable
private fun PaneHeader(
    config: BattleConfigCore,
    subtitle: String?,
    onNameEdited: () -> Unit,
    actions: @Composable () -> Unit,
) {
    Column(modifier = Modifier.padding(top = 16.dp, bottom = 8.dp)) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 4.dp),
        ) {
            ConfigNameEditor(
                config = config,
                onNameEdited = onNameEdited,
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )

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

        ConfigNotesEditor(config, Modifier.padding(horizontal = 16.dp).padding(top = 8.dp))
    }
}

internal const val NOTES_TAG = "battle-config-notes"
internal const val NOTES_FIELD_TAG = "battle-config-notes-field"
internal const val NOTES_SAVE_TAG = "battle-config-notes-save"

@Composable
private fun ConfigNotesEditor(config: BattleConfigCore, modifier: Modifier = Modifier) {
    val notes by config.notes.remember()
    var editing by rememberSaveable { mutableStateOf(false) }

    if (editing) {
        var draft by rememberSaveable(stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(notes, TextRange(notes.length)))
        }
        val focus = remember { FocusRequester() }
        Column(modifier = modifier.fillMaxWidth()) {
            OutlinedTextField(
                value = draft,
                onValueChange = { draft = it },
                minLines = 2,
                maxLines = 8,
                label = { Text(stringResource(R.string.p_battle_config_notes)) },
                modifier = Modifier
                    .fillMaxWidth()
                    .focusRequester(focus)
                    .testTag(NOTES_FIELD_TAG),
            )
            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                TextButton(onClick = { editing = false }) { Text(stringResource(android.R.string.cancel)) }
                TextButton(
                    onClick = {
                        config.notes.set(draft.text.trim())
                        editing = false
                    },
                    modifier = Modifier.testTag(NOTES_SAVE_TAG),
                ) { Text(stringResource(R.string.save)) }
            }
        }
        LaunchedEffect(Unit) { focus.requestFocus() }
    } else if (notes.isBlank()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier
                .clickable { editing = true }
                .padding(vertical = 4.dp)
                .testTag(NOTES_TAG),
        ) {
            Icon(
                Icons.Default.Add,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
                modifier = Modifier.size(18.dp),
            )
            Text(
                stringResource(R.string.battle_config_notes_hint),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.padding(start = 4.dp),
            )
        }
    } else {
        var expanded by rememberSaveable { mutableStateOf(false) }
        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurface,
            shape = RoundedCornerShape(8.dp),
            modifier = modifier.fillMaxWidth().testTag(NOTES_TAG),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(start = 12.dp, top = 4.dp, bottom = 4.dp, end = 4.dp),
            ) {
                Icon(
                    Icons.Default.Description,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    notes,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = if (expanded) Int.MAX_VALUE else 3,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 8.dp)
                        .clickable { expanded = !expanded },
                )
                IconButton(onClick = { editing = true }, modifier = Modifier.size(40.dp)) {
                    Icon(
                        Icons.Default.Edit,
                        contentDescription = stringResource(R.string.p_battle_config_notes),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun ConfigNameEditor(
    config: BattleConfigCore,
    onNameEdited: () -> Unit,
    style: TextStyle,
    modifier: Modifier = Modifier,
) {
    val name by config.name.remember()
    var editing by rememberSaveable { mutableStateOf(false) }

    if (editing) {
        var draft by rememberSaveable(stateSaver = TextFieldValue.Saver) {
            mutableStateOf(TextFieldValue(name, TextRange(0, name.length)))
        }
        val valid = draft.text.isNotBlank()
        val focus = remember { FocusRequester() }
        val save = {
            if (valid) {
                config.name.set(draft.text)
                editing = false
                onNameEdited()
            }
        }

        OutlinedTextField(
            value = draft,
            onValueChange = { draft = it },
            singleLine = true,
            isError = !valid,
            textStyle = style,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { save() }),
            trailingIcon = {
                Row {
                    IconButton(
                        onClick = save,
                        enabled = valid,
                        modifier = Modifier.testTag(NAME_SAVE_TAG),
                    ) {
                        Icon(Icons.Default.Check, contentDescription = stringResource(R.string.save))
                    }
                    IconButton(
                        onClick = { editing = false },
                        modifier = Modifier.testTag(NAME_CANCEL_TAG),
                    ) {
                        Icon(Icons.Default.Close, contentDescription = stringResource(android.R.string.cancel))
                    }
                }
            },
            modifier = modifier
                .focusRequester(focus)
                .testTag(NAME_FIELD_TAG),
        )

        LaunchedEffect(Unit) { focus.requestFocus() }
    } else {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = modifier,
        ) {
            Text(
                name,
                style = style,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier
                    .weight(1f, fill = false)
                    .testTag(PANE_TITLE_TAG),
            )

            IconButton(
                onClick = { editing = true },
                modifier = Modifier.testTag(PANE_EDIT_NAME_TAG),
            ) {
                Icon(
                    Icons.Default.Edit,
                    contentDescription = stringResource(R.string.battle_config_item_edit_name),
                )
            }
        }
    }
}

@Composable
private fun NameCard(config: BattleConfigCore, onNameEdited: () -> Unit) {
    Card(
        modifier = Modifier
            .padding(16.dp),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(
            modifier = Modifier
                .editorCardTag()
                .padding(start = 16.dp, end = 4.dp, top = 12.dp, bottom = 4.dp),
        ) {
            Text(
                stringResource(R.string.p_battle_config_name),
                style = MaterialTheme.typography.labelMedium,
            )

            ConfigNameEditor(
                config = config,
                onNameEdited = onNameEdited,
                style = MaterialTheme.typography.titleMedium,
                modifier = Modifier.fillMaxWidth(),
            )

            ConfigNotesEditor(config, Modifier.padding(end = 12.dp, bottom = 8.dp))
        }
    }
}

@Composable
private fun CommandsCard(
    config: BattleConfigCore,
    cardCountMode: Boolean,
    navigate: (BattleConfigDestination) -> Unit,
) {
    val slots = config.commandStartSlots
    val count by slots.countFlow().collectAsState(initial = slots.count)
    Card(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp)
            .testTag(COMMANDS_CARD_TAG),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.editorCardTag()) {
            if (cardCountMode) {
                for (index in 0 until count) {
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    SkillCommandGroup(
                        config = config.executionProfile(index),
                        supportPrefs = config.support,
                        title = stringResource(R.string.command_start_command_title, index + 1),
                        openSkillMaker = { navigate(BattleConfigDestination.SkillMaker(index)) },
                    )
                }
            } else {
                SkillCommandGroup(
                    config = config.execution,
                    supportPrefs = config.support,
                    title = stringResource(R.string.p_battle_config_cmd),
                    openSkillMaker = { navigate(BattleConfigDestination.SkillMaker()) },
                )
            }
        }
    }
}

internal const val COMMANDS_CARD_TAG = "commands-card"
internal const val SUMMARY_CARD_TAG = "summary-card"

@Composable
private fun SummaryCard(
    config: BattleConfigCore,
    cardCountMode: Boolean,
    navigate: (BattleConfigDestination) -> Unit,
) {
    val slots = config.commandStartSlots
    val count by slots.countFlow().collectAsState(initial = slots.count)
    Card(
        modifier = Modifier
            .padding(horizontal = 16.dp)
            .padding(bottom = 16.dp)
            .testTag(SUMMARY_CARD_TAG),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Column(modifier = Modifier.editorCardTag()) {
            if (cardCountMode) {
                for (index in 0 until count) {
                    if (index > 0) HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    ProfilePriorityPreference(
                        profile = config.executionProfile(index),
                        title = stringResource(R.string.command_start_priority_title, index + 1),
                        index = index,
                        navigate = navigate,
                    )
                }
            } else {
                Preference(
                    title = { EditorSectionTitle(stringResource(R.string.p_battle_config_card_priority)) },
                    summary = { CardPrioritySummary(config.execution) },
                    onClick = { navigate(BattleConfigDestination.CardPriority()) },
                )
            }
        }
    }
}

@Composable
private fun ProfilePriorityPreference(
    profile: ExecutionProfileCore,
    title: String,
    index: Int,
    navigate: (BattleConfigDestination) -> Unit,
) {
    Preference(
        title = { EditorSectionTitle(title) },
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
internal fun faceCardCheckText(config: BattleConfigCore): String {
    val startMode by config.commandStartMode.remember()
    val shuffle by config.shuffleCards.remember()
    val slots = config.commandStartSlots
    val count by slots.countFlow().collectAsState(initial = slots.count)
    val profiles = List(if (startMode == CommandStartMode.CardCount) count else 1) {
        profileInput(config.executionProfile(it))
    }

    val decision = FaceCardCheckPolicy.decide(FaceCardCheckPolicy.Input(startMode, shuffle, profiles))
    val text = decision.reason?.takeIf { decision.enabled }?.let {
        stringResource(R.string.face_card_check_auto_on, faceCardReasonText(it))
    } ?: stringResource(R.string.face_card_check_auto_off)
    return text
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
                            modifier = Modifier.testTag(CARD_PRIORITY_CHIP_TAG),
                            colors = CardDefaults.cardColors(
                                containerColor = Color.Transparent,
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
