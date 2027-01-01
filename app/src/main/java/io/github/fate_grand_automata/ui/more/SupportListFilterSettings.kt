package io.github.fate_grand_automata.ui.more

import android.widget.Toast
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.SupportFilterSettings
import io.github.fate_grand_automata.capture.SupportListFilterState
import io.github.fate_grand_automata.capture.SupportListLastResult
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.SupportFilterProfileCore
import io.github.fate_grand_automata.prefs.core.SupportFilterScope
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.prefs.core.SupportFilterStatus
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.OnResume
import io.github.fate_grand_automata.ui.battle_config_list.ServerBadge
import io.github.fate_grand_automata.ui.launcher.supportFilterSummary
import io.github.fate_grand_automata.ui.pref_support.PreferredSupport
import io.github.fate_grand_automata.ui.pref_support.SupportListFilterUi
import io.github.fate_grand_automata.ui.pref_support.SupportViewModel
import io.github.fate_grand_automata.ui.pref_support.rememberCaptureAvailable
import io.github.fate_grand_automata.ui.prefs.remember
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

@HiltViewModel
class SupportListFilterViewModel @Inject constructor(val prefsCore: PrefsCore) : ViewModel()

@Composable
internal fun SupportListLastResultLine(server: SupportFilterServer, modifier: Modifier = Modifier) {
    val last by SupportListFilterState[server].result.last.collectAsStateWithLifecycle()
    val text = when (val result = last) {
        null -> return

        is SupportListLastResult.Result.Filtered -> result.counts.let {
            val marker = "\uFFFC"
            val template = stringResource(R.string.capture_support_filter_last, marker, it.followersBefore)
            val start = template.indexOf(marker)
            val shown = it.followersAfter.toString()
            val highlight = SpanStyle(color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Bold)
            buildAnnotatedString {
                append(template.replace(marker, shown))
                if (start >= 0) addStyle(highlight, start, start + shown.length)
            }
        }

        SupportListLastResult.Result.Unchanged ->
            AnnotatedString(stringResource(R.string.capture_support_filter_last_unchanged))
    }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(
            stringResource(R.string.capture_support_filter_result_label),
            modifier = Modifier.weight(1f).padding(end = 4.dp),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
        )
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            textAlign = TextAlign.End,
        )
    }
}

@Composable
fun SupportListFilterScreen(
    prefs: PrefsCore,
    editProfile: (String) -> Unit,
    nameDialog: ProfileNameDialogContent = { title, initial, onDismiss, onConfirm ->
        ProfileNameDialog(title, initial, onDismiss, onConfirm)
    },
) {
    val status by prefs.supportFilterStatus.collectAsStateWithLifecycle()
    when (status) {
        SupportFilterStatus.Loading -> return LinearProgressIndicator(Modifier.fillMaxWidth())

        SupportFilterStatus.Unavailable -> return Text(
            stringResource(R.string.support_filter_unavailable),
            modifier = Modifier.padding(16.dp),
        )

        SupportFilterStatus.Ready -> Unit
    }
    var tab by rememberSaveable { mutableStateOf(SupportFilterScope.All) }
    val ids by prefs.supportFilterProfiles.remember()
    var adding by remember { mutableStateOf(false) }
    var names by remember { mutableIntStateOf(0) }
    val profiles = remember(ids, names) { prefs.supportFilterProfilesToShow(ids) }
        .matchingProfiles { tab == SupportFilterScope.All || it == tab }
    CappedWidth {
        LazyColumn {
            item { Heading(stringResource(R.string.support_list_filter)) }
            item { SupportFilterTabs(tab) { tab = it } }
            item {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 16.dp),
                ) {
                    Text(
                        stringResource(R.string.support_filter_profiles),
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.secondary,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = {
                        adding = true
                    }, modifier = Modifier.testTag(SUPPORT_FILTER_ADD_PROFILE_TAG)) {
                        Icon(Icons.Default.Add, contentDescription = null)
                        Text(stringResource(R.string.support_filter_profile_add))
                    }
                }
            }
            if (profiles.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.support_filter_profiles_none),
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            }
            items(profiles, key = { it.id }) { profile ->
                ProfileRow(prefs, profile, nameDialog, edit = { editProfile(profile.id) }, renamed = { names++ })
            }
        }
    }
    if (adding) {
        nameDialog(
            stringResource(R.string.support_filter_profile_add),
            "",
            { adding = false },
            { name ->
                adding = false
                editProfile(prefs.addSupportFilterProfile(name).id)
            },
        )
    }
}

@Composable
private fun ProfileRow(
    prefs: PrefsCore,
    profile: SupportFilterProfileCore,
    nameDialog: ProfileNameDialogContent,
    edit: () -> Unit,
    renamed: () -> Unit,
) {
    val context = LocalContext.current
    val resources = LocalResources.current
    val name by profile.name.remember()
    val changes =
        remember(profile) {
            SupportFilterSettings.changes(profile.support).map { SupportFilterSettings.of(profile.support) }
        }
    val settings by changes.collectAsState(initial = SupportFilterSettings.of(profile.support))
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    val scope by profile.scope.remember()
    var choosing by remember(scope) { mutableStateOf(false) }
    fun applyTo(server: SupportFilterServer) {
        choosing = false
        if (prefs.loadSupportFilter(profile, server)) {
            val used = resources.getString(R.string.support_filter_profile_used, name, server.name)
            Toast.makeText(context, used, Toast.LENGTH_SHORT).show()
        }
    }
    if (choosing) SupportFilterDestination(dismiss = { choosing = false }, apply = ::applyTo)
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 4.dp)
            .testTag("$SUPPORT_FILTER_PROFILE_ROW_TAG${profile.id}"),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.clickable(onClick = edit)) {
            Column(
                Modifier
                    .weight(1f)
                    .padding(start = 16.dp, top = 12.dp, bottom = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        name,
                        modifier = Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    scope.server?.let { ServerBadge(it.game) }
                }
                Text(supportFilterSummary(settings), style = MaterialTheme.typography.bodySmall)
            }
            TextButton(
                onClick = {
                    val target = profile.scope.get().server
                    if (target == null) choosing = true else applyTo(target)
                },
                modifier = Modifier.testTag("$SUPPORT_FILTER_USE_PROFILE_TAG${profile.id}"),
            ) { Text(stringResource(R.string.support_filter_profile_use)) }
            Box {
                IconButton(onClick = {
                    menu = true
                }, modifier = Modifier.testTag("$SUPPORT_FILTER_PROFILE_MENU_TAG${profile.id}")) {
                    Icon(Icons.Default.MoreVert, contentDescription = null)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.support_filter_profile_rename)) },
                        onClick = {
                            menu = false
                            renaming = true
                        },
                        modifier = Modifier.testTag(SUPPORT_FILTER_RENAME_TAG),
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.support_filter_profile_delete)) },
                        onClick = {
                            menu = false
                            deleting = true
                        },
                        modifier = Modifier.testTag(SUPPORT_FILTER_DELETE_TAG),
                    )
                }
            }
        }
    }
    if (renaming) {
        nameDialog(
            stringResource(R.string.support_filter_profile_rename),
            name,
            { renaming = false },
            {
                renaming = false
                profile.name.set(it)
                renamed()
            },
        )
    }
    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text(stringResource(R.string.support_filter_profile_delete)) },
            text = { Text(stringResource(R.string.support_filter_profile_delete_confirm, name)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        deleting = false
                        prefs.removeSupportFilterProfile(profile.id)
                    },
                    modifier = Modifier.testTag(SUPPORT_FILTER_DELETE_CONFIRM_TAG),
                ) { Text(stringResource(R.string.support_filter_profile_delete)) }
            },
            dismissButton = {
                TextButton(onClick = { deleting = false }) { Text(stringResource(android.R.string.cancel)) }
            },
        )
    }
}

internal typealias ProfileNameDialogContent = @Composable (String, String, () -> Unit, (String) -> Unit) -> Unit

internal fun profileName(typed: String): String? = typed.trim().ifEmpty { null }

@Composable
internal fun ProfileNameDialog(title: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                singleLine = true,
                label = { Text(stringResource(R.string.support_filter_profile_name)) },
            )
        },
        confirmButton = {
            TextButton(
                onClick = { profileName(text)?.let(onConfirm) },
                enabled = profileName(text) != null,
            ) { Text(stringResource(android.R.string.ok)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(android.R.string.cancel)) } },
    )
}

@Composable
fun SupportFilterProfileScreen(prefs: PrefsCore, id: String, supportVm: SupportViewModel) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    OnResume {
        scope.launch(Dispatchers.IO) {
            if (supportVm.shouldExtractSupportImages) {
                supportVm.performSupportImageExtraction(context)
            } else {
                supportVm.refresh(context)
            }
        }
    }
    SupportFilterProfile(prefs, prefs.forSupportFilterProfile(id), supportVm)
}

@Composable
internal fun SupportFilterProfile(
    prefs: PrefsCore,
    profile: SupportFilterProfileCore,
    supportVm: SupportViewModel,
    filter: SupportListFilterUi = SupportListFilterUi(
        summary = R.string.support_list_filter_summary_profile,
        extra = { ImportFromBattleConfig(prefs, profile) },
        script = false,
    ),
    captureAvailable: Boolean = rememberCaptureAvailable(prefs),
) {
    val name by profile.name.remember()
    PreferredSupport(
        config = profile.support,
        vm = supportVm,
        filter = filter.copy(header = { SupportFilterServerSetting(profile) }),
        captureAvailable = captureAvailable,
        heading = name,
    )
}

@Composable
internal fun ImportFromBattleConfig(prefs: PrefsCore, profile: SupportFilterProfileCore) {
    val context = LocalContext.current
    var open by remember { mutableStateOf(false) }
    OutlinedButton(
        onClick = { open = true },
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp)
            .testTag(IMPORT_FROM_BATTLE_CONFIG_TAG),
    ) { Text(stringResource(R.string.support_list_filter_import)) }
    if (!open) return
    val configs = remember {
        prefs.battleConfigList.get().map { prefs.forBattleConfig(it) }.sortedBy { it.name.get().lowercase() }
    }
    AlertDialog(
        onDismissRequest = { open = false },
        confirmButton = { TextButton(onClick = { open = false }) { Text(stringResource(android.R.string.cancel)) } },
        title = { Text(stringResource(R.string.support_list_filter_import)) },
        text = {
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                if (configs.isEmpty()) Text(stringResource(R.string.support_list_filter_no_configs))
                for (config in configs) {
                    val configName = config.name.get()
                    val imported = stringResource(R.string.support_list_filter_imported, configName)
                    Text(
                        configName,
                        style = MaterialTheme.typography.bodyLarge,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable {
                                profile.support.copyConditionsFrom(config.support, withDisplayedAscensions = false)
                                open = false
                                Toast.makeText(context, imported, Toast.LENGTH_SHORT).show()
                            }
                            .padding(vertical = 12.dp)
                            .testTag("$IMPORT_CONFIG_TAG${config.id}"),
                    )
                }
            }
        },
    )
}

internal const val IMPORT_FROM_BATTLE_CONFIG_TAG = "supportListFilter:import"
internal const val IMPORT_CONFIG_TAG = "supportListFilter:import:"
internal const val SUPPORT_FILTER_ADD_PROFILE_TAG = "supportListFilter:addProfile"
internal const val SUPPORT_FILTER_PROFILE_ROW_TAG = "supportListFilter:profile:"
internal const val SUPPORT_FILTER_USE_PROFILE_TAG = "supportListFilter:use:"
internal const val SUPPORT_FILTER_PROFILE_MENU_TAG = "supportListFilter:menu:"
internal const val SUPPORT_FILTER_RENAME_TAG = "supportListFilter:rename"
internal const val SUPPORT_FILTER_DELETE_TAG = "supportListFilter:delete"
internal const val SUPPORT_FILTER_DELETE_CONFIRM_TAG = "supportListFilter:deleteConfirm"
