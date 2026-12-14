package io.github.fate_grand_automata.ui.account

import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.captureFeaturesAvailable
import io.github.fate_grand_automata.prefs.core.WalkthroughView
import io.github.fate_grand_automata.scripts.capture.PlayerName
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import kotlinx.coroutines.delay

internal const val WALKTHROUGH_ACCOUNTS_TAG = "walkthrough-accounts"

internal fun walkthroughAccountTag(id: String) = "walkthrough-account:$id"

@Composable
fun EventWalkthroughScreen(vm: EventWalkthroughViewModel = hiltViewModel()) {
    val all by vm.accounts.collectAsStateWithLifecycle()
    val captureEnabled by vm.prefs.captureTrackerEnabled.asFlow()
        .collectAsStateWithLifecycle(initialValue = vm.prefs.captureTrackerEnabled.get())
    val accounts = walkthroughAccounts(all, captureFeaturesAvailable(captureEnabled, Build.VERSION.SDK_INT))
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val language = LocalConfiguration.current.locales[0].language
    val target = walkthroughTarget(accounts, selected, language)
    val source = remember(vm, target) { vm.source(target) }
    val names by remember(vm, target) { vm.names(target) }.collectAsStateWithLifecycle(GameNameMap())

    EventWalkthroughContent(
        accounts = accounts,
        selectedId = (target as? WalkthroughTarget.Account)?.id,
        onSelect = { selected = it },
        source = source,
        names = names,
    )
}

@Composable
internal fun EventWalkthroughContent(
    accounts: List<CaptureAccount>,
    selectedId: String?,
    onSelect: (String) -> Unit,
    source: EventMissionsSource,
    names: GameNameMap = GameNameMap(),
) {
    val state by remember(source) { source.state }.collectAsStateWithLifecycle(EventMissionUiState(loading = true))
    val view by remember(source) { source.view }.collectAsStateWithLifecycle(WalkthroughView.Chart)
    var now by remember { mutableLongStateOf(System.currentTimeMillis() / 1000) }
    LaunchedEffect(Unit) {
        while (true) {
            now = System.currentTimeMillis() / 1000
            delay(60_000)
        }
    }

    CappedWidth {
        Column(Modifier.fillMaxSize()) {
            Heading(stringResource(R.string.tools_event_walkthrough))

            if (accounts.isNotEmpty()) {
                LazyRow(
                    modifier = Modifier.fillMaxWidth().testTag(WALKTHROUGH_ACCOUNTS_TAG),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(accounts, key = { it.id }) { account ->
                        FilterChip(
                            selected = account.id == selectedId,
                            onClick = { onSelect(account.id) },
                            label = { Text("${PlayerName.plain(account.displayName)} · ${account.server}") },
                            modifier = Modifier.testTag(walkthroughAccountTag(account.id)),
                        )
                    }
                }
            }

            Box(Modifier.weight(1f).fillMaxWidth().padding(16.dp)) {
                DashboardEventMissionsSection(
                    state,
                    now,
                    view,
                    source.recalculate,
                    source.setMode,
                    source.setView,
                    names,
                )
            }
        }
    }
}
