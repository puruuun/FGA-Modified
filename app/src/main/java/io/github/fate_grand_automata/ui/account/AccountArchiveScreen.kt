package io.github.fate_grand_automata.ui.account

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.lifecycle.HiltViewModel
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.battlelog.BattleLogRepository
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.archive.AccountArchive
import io.github.fate_grand_automata.capture.archive.ArchiveDetail
import io.github.fate_grand_automata.capture.archive.ArchiveDocuments
import io.github.fate_grand_automata.capture.archive.ArchiveRead
import io.github.fate_grand_automata.capture.archive.ArchiveService
import io.github.fate_grand_automata.capture.archive.GrowthReport
import io.github.fate_grand_automata.capture.archive.resolveBonds
import io.github.fate_grand_automata.capture.archive.retainedHistory
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.LocalNavigateBack
import io.github.fate_grand_automata.ui.WhileScreenVisible
import io.github.fate_grand_automata.util.OpenDocTreePersistable
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

@HiltViewModel
internal class AccountArchiveViewModel @Inject constructor(val battles: BattleLogRepository) : ViewModel()

@Composable
internal fun AccountArchiveScreen(
    userId: String?,
    prefs: PrefsCore,
    vm: AccountArchiveViewModel = hiltViewModel(),
    service: ArchiveService? = AccountArchive.service,
) {
    val app = LocalContext.current.applicationContext
    val scope = rememberCoroutineScope()
    var invalid by rememberSaveable { mutableStateOf(false) }
    var locationVersion by remember { mutableIntStateOf(0) }
    val picker = rememberLauncherForActivityResult(OpenDocTreePersistable()) { uri ->
        if (uri != null) {
            scope.launch {
                invalid = !withContext(Dispatchers.IO) { ArchiveDocuments.select(app, prefs, uri) }
                if (!invalid) locationVersion++
            }
        }
    }
    WhileScreenVisible {
        var profiles by remember(service, locationVersion) { mutableStateOf<List<GrowthReport>?>(null) }
        LaunchedEffect(app, service, locationVersion) {
            withContext(Dispatchers.IO) { CaptureTracker.initSummaries(app) }
            profiles = service?.imported().orEmpty()
        }
        val liveAccounts by CaptureTracker.accounts.collectAsStateWithLifecycle()
        val accounts = remember(liveAccounts, profiles) { GrowthAccount.list(liveAccounts, profiles.orEmpty()) }
        var selected by rememberSaveable(userId) { mutableStateOf<String?>(null) }
        if (profiles == null) {
            Heading(stringResource(R.string.archive_title))
            return@WhileScreenVisible
        }
        val account = accounts.firstOrNull { it.key == selected }
            ?: if (userId == null) accounts.firstOrNull() else accounts.firstOrNull { it.live?.id == userId }
        LaunchedEffect(account?.key) {
            if (account != null) selected = account.key
        }
        if (account == null || service == null) {
            Column(Modifier.fillMaxSize()) {
                Heading(stringResource(R.string.archive_title))
                Text(stringResource(R.string.archive_no_identity), Modifier.padding(16.dp))
            }
            return@WhileScreenVisible
        }
        val owner = account.owner
        val liveAccount = account.live
        key(owner, liveAccount != null) {
            var settings by rememberSaveable { mutableStateOf(false) }
            var logs by rememberSaveable { mutableStateOf(false) }
            val config = prefs.logRetention
            var enabled by remember { mutableStateOf(config.archiveEnabled.get()) }
            val status by service.status.collectAsStateWithLifecycle()
            val location = remember(locationVersion) { ArchiveDocuments.location(prefs) }
            val label = remember(location) { ArchiveDocuments.label(location) }
            var overflow by remember { mutableStateOf(config.archiveOverflow.get()) }
            val warning = when {
                invalid || label == null -> stringResource(R.string.archive_local_required)
                overflow || status.overflow -> stringResource(R.string.archive_overflow)
                status.unavailable -> stringResource(R.string.archive_unavailable)
                else -> null
            }
            key(locationVersion, enabled) {
                val visibleScope = rememberCoroutineScope()
                var importing by remember { mutableStateOf(false) }
                var result by remember { mutableStateOf<Int?>(null) }
                var revision by remember { mutableIntStateOf(0) }
                var selection by remember { mutableStateOf(ArchiveSelection()) }
                val report = rememberSaveableStateHolder()
                var cachedNames by remember { mutableStateOf<GameNameMap?>(null) }
                if (logs) {
                    LaunchedEffect(Unit) {
                        if (cachedNames == null) {
                            try {
                                cachedNames = loadArchiveProfile(app, liveAccount, false).names
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                cachedNames = GameNameMap()
                            }
                        }
                    }
                    ArchiveLogScreen(service, owner, account, cachedNames ?: GameNameMap(), warning) { logs = false }
                } else {
                    report.SaveableStateProvider("report") {
                        var profile by remember { mutableStateOf<ArchiveProfile?>(null) }
                        var read by remember { mutableStateOf(ArchiveRead(emptyList(), false)) }
                        var needsBondDetails by remember { mutableStateOf(false) }
                        var loading by remember { mutableStateOf(true) }
                        fun refresh() {
                            profile = null
                            revision++
                        }
                        LaunchedEffect(revision, selection) {
                            loading = true
                            try {
                                val current = profile ?: run {
                                    service.sync()
                                    loadArchiveProfile(app, liveAccount, enabled).also {
                                        profile = it
                                        cachedNames = it.names
                                    }
                                }
                                val view = selection
                                val archived = service.days(owner, view.detail, view.from, view.to)
                                needsBondDetails = archived.days.any {
                                    (view.from == null || it.date >= view.from) &&
                                        (view.to == null || it.date <= view.to) &&
                                        ("bond" !in it.values || "rankSum" !in it.values)
                                }
                                val preview =
                                    current.current?.let { live ->
                                        archived.days.none {
                                            it.date == live.date &&
                                                it.savedAt >= live.savedAt
                                        }
                                    } ==
                                        true
                                read = withContext(Dispatchers.Default) {
                                    val merged = view.overlay(archived.days, current.current)
                                    val days = if (view.detail.hasBonds) {
                                        merged.map {
                                            ensureActive()
                                            it.resolveBonds(current.names)
                                        }
                                    } else {
                                        merged
                                    }
                                    archived.copy(days = days, preview = preview)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                read = ArchiveRead(emptyList(), true)
                            } finally {
                                loading = false
                            }
                        }
                        val names = profile?.names ?: GameNameMap()
                        val message = warning ?: when {
                            read.damaged -> stringResource(R.string.archive_damaged)
                            read.limited -> stringResource(R.string.archive_limit)
                            !enabled -> stringResource(R.string.archive_disabled)
                            status.pending > 0 -> stringResource(R.string.archive_pending, status.pending)
                            read.preview -> stringResource(R.string.archive_preview)
                            else -> null
                        }
                        ArchiveContent(
                            accounts = accounts, account = account, days = read.days, names = names,
                            loading = loading || importing, onAccount = { selected = it },
                            onRefresh = { if (!importing) refresh() }, onSettings = { settings = true },
                            onBack = LocalNavigateBack.current ?: {},
                            onDetail = { part, from, to ->
                                selection =
                                    if (part ==
                                        ArchiveDetail.Summary
                                    ) {
                                        ArchiveSelection()
                                    } else {
                                        ArchiveSelection(part, from, to)
                                    }
                            },
                            notice = message,
                            needsBondDetails = needsBondDetails,
                        )
                        if (settings) {
                            fun importRecent() {
                                if (importing || !enabled || liveAccount == null) return
                                importing = true
                                result = null
                                visibleScope.launch {
                                    try {
                                        val existing = retainedHistory(liveAccount, names, profile?.current, vm.battles)
                                        result = if (service.importHistory(owner, existing)) {
                                            R.string.archive_import_done
                                        } else {
                                            R.string.archive_import_failed
                                        }
                                        refresh()
                                    } finally {
                                        importing = false
                                    }
                                }
                            }
                            ArchiveSettings(
                                enabled, label, config.archiveFolder.get().isNotBlank(), status.pending,
                                warning, overflow || status.overflow, loading || importing, result,
                                onEnabled = {
                                    config.archiveEnabled.set(it)
                                    AccountArchive.update(it)
                                    enabled = it
                                },
                                onPick = { picker.launch(null) },
                                onDefault = {
                                    config.archiveFolder.set("")
                                    invalid = false
                                    locationVersion++
                                },
                                onAcknowledge = {
                                    config.archiveOverflow.set(false)
                                    overflow = false
                                    service.acknowledgeOverflow()
                                },
                                onLogs = {
                                    settings = false
                                    logs = true
                                },
                                onImport = if (liveAccount == null) null else ::importRecent,
                                dismiss = {
                                    settings = false
                                    result = null
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
