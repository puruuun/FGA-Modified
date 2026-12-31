package io.github.fate_grand_automata.ui.more

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.slideInVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.scripts.capture.FRIEND_BOND_20_CE_IDS
import io.github.fate_grand_automata.scripts.capture.FRIEND_INACTIVE_DEFAULT
import io.github.fate_grand_automata.scripts.capture.FRIEND_INACTIVE_MAX
import io.github.fate_grand_automata.scripts.capture.FRIEND_INACTIVE_MIN
import io.github.fate_grand_automata.scripts.capture.FRIEND_TEATIME_CE_ID
import io.github.fate_grand_automata.scripts.capture.Friend
import io.github.fate_grand_automata.scripts.capture.FriendBondEffect
import io.github.fate_grand_automata.scripts.capture.FriendCeLimit
import io.github.fate_grand_automata.scripts.capture.FriendCheck
import io.github.fate_grand_automata.scripts.capture.FriendFilter
import io.github.fate_grand_automata.scripts.capture.FriendFormation
import io.github.fate_grand_automata.scripts.capture.FriendList
import io.github.fate_grand_automata.scripts.capture.FriendLogin
import io.github.fate_grand_automata.scripts.capture.FriendOption
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import io.github.fate_grand_automata.scripts.capture.FriendRow
import io.github.fate_grand_automata.scripts.capture.FriendSkillLevel
import io.github.fate_grand_automata.scripts.capture.LoginUnit
import io.github.fate_grand_automata.scripts.capture.friendCeOptions
import io.github.fate_grand_automata.scripts.capture.friendServantOptions
import io.github.fate_grand_automata.scripts.capture.grandSeatCount
import io.github.fate_grand_automata.scripts.capture.inspectFormations
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.PLAYER_NAME_MARKER
import io.github.fate_grand_automata.ui.PlayerNameText
import io.github.fate_grand_automata.ui.WhileScreenVisible
import io.github.fate_grand_automata.ui.account.dashboardClass
import io.github.fate_grand_automata.ui.dialog.ChipFlow
import io.github.fate_grand_automata.ui.dialog.FaceChip
import io.github.fate_grand_automata.ui.playerNameInFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

enum class AgoUnit { Minutes, Hours, Days }

internal fun agoParts(seconds: Long): Pair<AgoUnit, Long> = when {
    seconds < 3600 -> AgoUnit.Minutes to (seconds / 60).coerceAtLeast(1)
    seconds < 86_400 -> AgoUnit.Hours to seconds / 3600
    else -> AgoUnit.Days to seconds / 86_400
}

internal fun friendCodeText(code: String): String = code.filter { it.isDigit() }.let { digits ->
    if (digits.length == code.length &&
        digits.length > 3
    ) {
        digits.reversed().chunked(3).joinToString(",").reversed()
    } else {
        code
    }
}

@Composable
fun FriendManagerScreen(vm: FriendManagerViewModel = hiltViewModel(), requestedId: String? = null) =
    WhileScreenVisible {
        val accounts by vm.accounts.collectAsStateWithLifecycle()
        val current by vm.currentId.collectAsStateWithLifecycle()
        val names by vm.names.collectAsStateWithLifecycle()
        FriendManagerContent(
            null,
            names,
            accounts = accounts,
            currentId = current,
            requestedId = requestedId,
            onSelected = vm::select,
        )
    }

@Composable
internal fun FriendManagerContent(
    roster: FriendRoster?,
    names: GameNameMap,
    initialNow: Long? = null,
    accounts: List<FriendManagerAccount> = emptyList(),
    currentId: String? = null,
    requestedId: String? = null,
    onSelected: (String?) -> Unit = {},
) {
    var now by remember { mutableLongStateOf(initialNow ?: (System.currentTimeMillis() / 1000)) }
    LaunchedEffect(initialNow) {
        if (initialNow == null) {
            while (true) {
                now = System.currentTimeMillis() / 1000
                delay(60_000)
            }
        }
    }
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val selectedId = chosen?.takeIf { id -> accounts.any { it.account.id == id } }
        ?: defaultFriendAccount(currentId, accounts, requestedId)
    LaunchedEffect(selectedId) { onSelected(selectedId) }
    val selected = accounts.firstOrNull { it.account.id == selectedId }
    val activeRoster = selected?.roster ?: roster
    Box(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize()) {
            if (activeRoster == null && selected != null) {
                Heading(stringResource(R.string.friends_title))
            } else if (activeRoster == null) {
                Heading(stringResource(R.string.friends_title))
                Text(stringResource(R.string.friends_empty), Modifier.padding(16.dp).testTag("friends-empty"))
            } else {
                key(selectedId) {
                    FriendListBody(activeRoster, names, now, jp = selected?.account?.server == "JP") {
                        if (selected != null) AccountPicker(accounts, selected, now) { chosen = it }
                    }
                }
            }
        }
    }
}

@Composable
private fun AccountPicker(
    accounts: List<FriendManagerAccount>,
    selected: FriendManagerAccount,
    now: Long,
    choose: (String) -> Unit,
) {
    var menu by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
        Row(
            Modifier.fillMaxWidth().then(if (accounts.size > 1) Modifier.clickable { menu = true } else Modifier)
                .padding(vertical = 8.dp).testTag("friends-account"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            AccountLabel(selected, now, MaterialTheme.colorScheme.surface, Modifier.weight(1f))
            if (accounts.size > 1) Icon(Icons.Default.ExpandMore, stringResource(R.string.friends2_account))
        }
        DropdownMenu(menu, { menu = false }) {
            accounts.forEach { item ->
                DropdownMenuItem(
                    text = { AccountLabel(item, now, MaterialTheme.colorScheme.surfaceContainer) },
                    onClick = {
                        choose(item.account.id)
                        menu = false
                    },
                )
            }
        }
    }
}

@Composable
private fun AccountLabel(item: FriendManagerAccount, now: Long, background: Color, modifier: Modifier = Modifier) {
    Column(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PlayerNameText(
                item.account.displayName,
                Modifier.weight(1f, fill = false),
                style = MaterialTheme.typography.titleSmall,
                background = background,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                item.account.server,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary,
            )
        }
        Text(
            stringResource(
                R.string.friends2_account_detail,
                item.account.summary.level,
                item.friendCount,
                loginText(agoParts(now - item.updatedAt)),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
    }
}

internal val FriendFilterSidePanelWidth = 360.dp
internal val FriendFilterWideBreakpoint = 600.dp
private const val FRIEND_NAME_DEBOUNCE_MS = 250L

internal val FriendServantIdsSaver = Saver<Set<Long>?, Any>(
    save = { it?.let { ids -> ArrayList(ids) } },
    restore = { value ->
        when (value) {
            is Long -> setOf(value)
            is List<*> -> value.filterIsInstance<Long>().toSet()
            else -> emptySet()
        }
    },
)

@Composable
private fun FriendListBody(
    roster: FriendRoster,
    names: GameNameMap,
    now: Long,
    jp: Boolean,
    accountPicker: @Composable () -> Unit,
) {
    var check by rememberSaveable { mutableStateOf(FriendCheck.None) }
    var position by rememberSaveable { mutableIntStateOf(0) }
    var detailId by rememberSaveable { mutableStateOf<String?>(null) }
    var formation by rememberSaveable { mutableStateOf(FriendFormation.Main) }
    var savedServants by rememberSaveable(stateSaver = FriendServantIdsSaver) { mutableStateOf<Set<Long>?>(emptySet()) }
    val servants: Set<Long> = savedServants ?: emptySet()
    var ces by rememberSaveable { mutableStateOf(arrayListOf<Long>()) }
    var ceLimit by rememberSaveable { mutableStateOf(FriendCeLimit.All) }
    var friendName by rememberSaveable { mutableStateOf("") }
    var minLevel by rememberSaveable { mutableIntStateOf(0) }
    var levelAtMost by rememberSaveable { mutableStateOf(false) }
    var login by rememberSaveable { mutableStateOf(FriendLogin.All) }
    var loginAmount by rememberSaveable { mutableIntStateOf(FRIEND_INACTIVE_DEFAULT) }
    var loginUnit by rememberSaveable { mutableStateOf(LoginUnit.Days) }
    var panel by rememberSaveable { mutableStateOf(false) }
    var skillLevels by rememberSaveable { mutableStateOf(ArrayList(List(3) { FriendSkillLevel.All })) }
    var appendLevels by rememberSaveable { mutableStateOf(ArrayList(List(5) { FriendSkillLevel.All })) }
    val filter = FriendFilter(
        formation,
        servants,
        ces.toSet(),
        ceLimit,
        login,
        loginAmount,
        loginUnit,
        friendName,
        minLevel,
        levelAtMost,
        skillLevels, appendLevels, check, position,
    )
    val change: (FriendFilter) -> Unit = {
        check = it.check
        position = it.position
        formation = it.formation
        savedServants = it.servantIds
        ces = ArrayList(it.ceIds)
        ceLimit = it.ceLimit
        login = it.login
        loginAmount = it.inactiveAmount
        loginUnit = it.loginUnit
        friendName = it.friendName
        minLevel = it.minLevel
        levelAtMost = it.levelAtMost
        skillLevels = ArrayList(it.skillLevels)
        appendLevels = ArrayList(it.appendLevels)
    }
    var draft by remember { mutableStateOf(filter) }
    val detail = detailId?.let { id ->
        roster.friends[id]?.takeIf { it.userId == id } ?: roster.friends.values.singleOrNull { it.userId == id }
    }
    val listState = rememberSaveableStateHolder()
    if (detail != null) {
        FriendOverview(detail, names, filter, jp) { detailId = null }
        return
    }
    if (detailId != null) LaunchedEffect(detailId) { detailId = null }
    val open: (Friend) -> Unit = { detailId = it.userId }
    val gaps = remember(roster, filter, jp) {
        if (check == FriendCheck.None) null else roster.inspectFormations(filter, jp)
    }
    val shown = remember(roster, filter, now) {
        if (check == FriendCheck.None) FriendList.select(roster, filter, now) else emptyList()
    }
    val count = gaps?.matches?.size ?: shown.size
    val grandSeats = grandSeatCount(jp)
    listState.SaveableStateProvider("roster") {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val wide = maxWidth >= FriendFilterWideBreakpoint
            LaunchedEffect(wide) { draft = filter }
            val openPanel = {
                draft = filter
                panel = true
            }
            val panelFilter = if (wide) filter else draft

            @Composable
            fun Panel() {
                val panelRows = remember(roster, panelFilter.formation, panelFilter.check) {
                    if (panelFilter.check ==
                        FriendCheck.None
                    ) {
                        FriendList.rows(roster, panelFilter.formation)
                    } else {
                        emptyList()
                    }
                }
                val panelShown = when {
                    wide || panelFilter == filter -> count

                    panelFilter.check == FriendCheck.None -> remember(roster, panelFilter, now) {
                        FriendList.select(roster, panelFilter, now).size
                    }

                    else -> remember(roster, panelFilter, jp) { roster.inspectFormations(panelFilter, jp).matches.size }
                }
                FriendFilterPanel(
                    panelFilter, remember(panelRows) { FriendList.servantCounts(panelRows) },
                    remember(panelRows) {
                        FriendList.ceCounts(panelRows)
                    },
                    names, panelShown, wide = wide, grandSeats = grandSeats,
                    onChange = { if (wide) change(it) else draft = it },
                    onReset = { if (wide) change(FriendFilter()) else draft = FriendFilter() },
                    onDismiss = { panel = false },
                    onApply = {
                        change(draft)
                        panel = false
                    },
                )
            }
            Row(Modifier.fillMaxSize()) {
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    CappedWidth {
                        Column(Modifier.fillMaxSize()) {
                            Heading(stringResource(R.string.friends_title))
                            accountPicker()
                            Column(Modifier.fillMaxSize().padding(horizontal = 8.dp)) {
                                FlowRow(
                                    Modifier.padding(horizontal = 8.dp),
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    AssistChip(
                                        onClick = openPanel,
                                        modifier = Modifier.testTag("friends-filter"),
                                        leadingIcon = { Icon(Icons.Default.Tune, null, Modifier.size(18.dp)) },
                                        label = { Text(stringResource(R.string.friends2_filters)) },
                                    )
                                    FormationChoice(formation) { change(filter.forFormation(it)) }
                                    if (gaps == null) {
                                        servants.forEach { id ->
                                            RemovableFilter(names.servants[id] ?: "#$id") {
                                                savedServants = servants - id
                                            }
                                        }
                                        SkillFilterChips(filter, change)
                                        ces.forEach { id ->
                                            RemovableFilter(names.equips[id] ?: "#$id") { ces = ArrayList(ces - id) }
                                        }
                                        if (ceLimit != FriendCeLimit.All) {
                                            RemovableFilter(stringResource(ceLimit.label())) {
                                                ceLimit = FriendCeLimit.All
                                            }
                                        }
                                        if (minLevel > 0) {
                                            RemovableFilter(
                                                stringResource(
                                                    if (levelAtMost) {
                                                        R.string.friends_level_max
                                                    } else {
                                                        R.string.friends_level_min
                                                    },
                                                    minLevel,
                                                ),
                                            ) { minLevel = 0 }
                                        }
                                        if (login == FriendLogin.Inactive) {
                                            RemovableFilter(
                                                stringResource(
                                                    R.string.friends2_login_chip,
                                                    filter.inactiveAmount,
                                                    stringResource(loginUnit.label()),
                                                ),
                                            ) { login = FriendLogin.All }
                                        }
                                    }
                                    if (friendName.isNotEmpty()) RemovableFilter(friendName) { friendName = "" }
                                }
                                if (gaps != null) {
                                    FormationMatches(filter, grandSeats, gaps, open)
                                } else {
                                    if (shown.isEmpty()) {
                                        Text(stringResource(R.string.friends_no_match), Modifier.padding(8.dp))
                                    }
                                    LazyColumn(
                                        Modifier.fillMaxWidth().weight(1f).testTag("friends-list"),
                                        contentPadding = PaddingValues(bottom = 16.dp),
                                    ) {
                                        stickyHeader { TableHeader() }
                                        items(
                                            shown,
                                            key = { "${it.friend.userId}:${it.slot.deckId}:${it.slot.classId}" },
                                        ) {
                                            FriendTableRow(it, names, now, open)
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
                if (wide && panel) Panel()
            }
            if (!wide && panel) Panel()
        }
    }
}

@Composable
internal fun RemovableFilter(label: String, remove: () -> Unit) {
    InputChip(
        selected = true,
        onClick = remove,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = {
            Icon(Icons.Default.Close, stringResource(R.string.friends2_remove_filter), Modifier.size(16.dp))
        },
    )
}

private fun LoginUnit.label() = when (this) {
    LoginUnit.Minutes -> R.string.friends2_unit_minutes
    LoginUnit.Hours -> R.string.friends2_unit_hours
    LoginUnit.Days -> R.string.friends2_unit_days
}

internal fun FriendFormation.label() = when (this) {
    FriendFormation.Main -> R.string.friends_deck_main
    FriendFormation.Event -> R.string.friends_deck_event
    FriendFormation.Grand -> R.string.friends_deck_grand
}

private fun FriendCeLimit.label() = when (this) {
    FriendCeLimit.All -> R.string.friends_filter_all
    FriendCeLimit.Max -> R.string.friends_max_lb
    FriendCeLimit.NotMax -> R.string.friends_not_max_lb
}

internal val FriendFilterPanelMaxWidth = 640.dp

@Composable
internal fun FriendFilterPanel(
    filter: FriendFilter,
    servantCounts: Map<Long, Int>,
    ceCounts: Map<Long, Int>,
    names: GameNameMap,
    shown: Int,
    wide: Boolean = false,
    grandSeats: Int = grandSeatCount(false),
    onChange: (FriendFilter) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
    onApply: () -> Unit = onDismiss,
) {
    var picker by remember { mutableStateOf<String?>(null) }
    BackHandler { if (picker != null) picker = null else onDismiss() }
    val content: @Composable () -> Unit = {
        if (picker != null) {
            val ce = picker == "ce"
            FriendPicker(ce, if (ce) ceCounts else servantCounts, names, filter, onDismiss = { picker = null }) { id ->
                val selected = if (ce) filter.ceIds else filter.servantIds
                val updated = when {
                    id == null -> emptySet()
                    id in selected -> selected - id
                    else -> selected + id
                }
                onChange(if (ce) filter.copy(ceIds = updated) else filter.copy(servantIds = updated))
            }
        } else {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 12.dp)) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(R.string.friends2_filters),
                        Modifier.weight(1f),
                        style = MaterialTheme.typography.titleLarge,
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.testTag("friends-panel-x")) {
                        Icon(Icons.Default.Close, stringResource(android.R.string.cancel))
                    }
                }
                Column(
                    Modifier.weight(1f).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    FilterSections(filter, names, wide, onChange, grandSeats) { picker = it }
                }
                if (wide) {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OutlinedButton(onClick = onReset, modifier = Modifier.testTag("friends-reset")) {
                            Text(stringResource(R.string.friends2_reset))
                        }
                        Text(
                            stringResource(
                                if (filter.check == FriendCheck.None) {
                                    R.string.friends2_result_count
                                } else {
                                    R.string.friends_view_count
                                },
                                shown,
                            ),
                            Modifier.weight(1f).testTag("friends-result-count"),
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Button(onClick = onDismiss, modifier = Modifier.testTag("friends-close")) {
                            Text(stringResource(R.string.friends2_close))
                        }
                    }
                } else {
                    Row(
                        Modifier.fillMaxWidth().padding(top = 12.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        OutlinedButton(onClick = onReset) { Text(stringResource(R.string.friends2_reset)) }
                        Button(onClick = onApply, modifier = Modifier.weight(1f).testTag("friends-apply")) {
                            val applyLabel = if (filter.check == FriendCheck.None) {
                                R.string.friends2_show_slots
                            } else {
                                R.string.friends_view_apply
                            }
                            Text(stringResource(applyLabel, shown))
                        }
                    }
                }
            }
        }
    }
    if (wide) {
        Row(Modifier.fillMaxHeight()) {
            VerticalDivider()
            Surface(
                Modifier.width(FriendFilterSidePanelWidth).fillMaxHeight().testTag("friends-filter-panel"),
                color = MaterialTheme.colorScheme.surface,
                content = content,
            )
        }
    } else {
        val entrance = remember { MutableTransitionState(false).apply { targetState = true } }
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.fillMaxSize().background(MaterialTheme.colorScheme.scrim.copy(alpha = .4f)).clickable(
                    onClick = onDismiss,
                ),
            )
            AnimatedVisibility(
                visibleState = entrance,
                enter = slideInVertically { -it },
                modifier = Modifier.align(Alignment.TopCenter),
            ) {
                Surface(
                    Modifier.widthIn(max = FriendFilterPanelMaxWidth).fillMaxWidth().fillMaxHeight(.92f).testTag(
                        "friends-filter-panel",
                    ),
                    shadowElevation = 8.dp,
                    color = MaterialTheme.colorScheme.surface,
                    content = content,
                )
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) =
    Text(text, modifier, style = MaterialTheme.typography.titleSmall)

@Composable
private fun SectionDivider() = HorizontalDivider(Modifier.padding(vertical = 2.dp))

@Composable
private fun FilterSections(
    filter: FriendFilter,
    names: GameNameMap,
    wide: Boolean,
    onChange: (FriendFilter) -> Unit,
    grandSeats: Int,
    openPicker: (String) -> Unit,
) {
    SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
        FriendFormation.entries.forEachIndexed { index, deck ->
            SegmentedButton(
                selected = filter.formation == deck,
                onClick = { onChange(filter.forFormation(deck)) },
                shape = SegmentedButtonDefaults.itemShape(index, 3),
                modifier = Modifier.testTag("friends-deck-" + deck.name.lowercase()),
            ) {
                Text(stringResource(deck.shortLabel()), maxLines = 1)
            }
        }
    }
    SectionDivider()
    SectionTitle(stringResource(R.string.friends_view_review))
    FormationChecks(filter, grandSeats, onChange)
    SectionDivider()
    FriendNameField(filter.friendName, if (wide) FRIEND_NAME_DEBOUNCE_MS else 0L) {
        onChange(filter.copy(friendName = it))
    }
    SectionDivider()
    if (filter.check != FriendCheck.None) return
    SectionTitle(stringResource(R.string.friends2_servant))
    OutlinedButton(onClick = { openPicker("servant") }, modifier = Modifier.fillMaxWidth().testTag("friends-servant")) {
        Text(
            if (filter.servantIds.isEmpty()) {
                stringResource(R.string.friends_all_servants)
            } else {
                stringResource(R.string.friends_servants_selected_count, filter.servantIds.size)
            },
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
    if (filter.servantIds.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            filter.servantIds.forEach { id ->
                RemovableFilter(names.servants[id] ?: "#$id") {
                    onChange(filter.copy(servantIds = filter.servantIds - id))
                }
            }
        }
    }
    SectionDivider()
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(stringResource(R.string.friends_servant_level), Modifier.weight(1f))
        SingleChoiceSegmentedButtonRow {
            listOf(false, true).forEachIndexed { index, atMost ->
                SegmentedButton(
                    selected = filter.levelAtMost == atMost,
                    onClick = { onChange(filter.copy(levelAtMost = atMost)) },
                    shape = SegmentedButtonDefaults.itemShape(index, 2),
                    icon = {},
                    modifier = Modifier.testTag(if (atMost) "friends-level-at-most" else "friends-level-at-least"),
                ) {
                    Text(
                        stringResource(if (atMost) R.string.friends_level_dir_max else R.string.friends_level_dir_min),
                        maxLines = 1,
                    )
                }
            }
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        listOf(0, 80, 90, 100, 120).forEach { level ->
            FilterChip(
                selected = filter.minLevel == level,
                onClick = { onChange(filter.copy(minLevel = level)) },
                modifier = Modifier.testTag("friends-level-$level"),
                label = { Text(if (level == 0) stringResource(R.string.friends_filter_all) else level.toString()) },
            )
        }
    }
    SectionDivider()
    SkillFilterSlots(filter, onChange)
    SectionDivider()
    SectionTitle(stringResource(R.string.friends2_ce))
    OutlinedButton(onClick = { openPicker("ce") }, modifier = Modifier.fillMaxWidth().testTag("friends-ce")) {
        Text(
            if (filter.ceIds.isEmpty()) {
                stringResource(R.string.friends_all_ces)
            } else {
                stringResource(R.string.friends2_ce_selected_count, filter.ceIds.size)
            },
        )
    }
    if (filter.ceIds.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            filter.ceIds.forEach { id ->
                RemovableFilter(names.equips[id] ?: "#$id") { onChange(filter.copy(ceIds = filter.ceIds - id)) }
            }
        }
    }
    SectionDivider()
    SectionTitle(stringResource(R.string.friends_ce_limit))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        FriendCeLimit.entries.forEach { limit ->
            FilterChip(
                selected = filter.ceLimit == limit,
                onClick = { onChange(filter.copy(ceLimit = limit)) },
                modifier = Modifier.testTag("friends-limit-" + limit.name),
                label = { Text(stringResource(limit.label())) },
            )
        }
    }
    SectionDivider()
    SectionTitle(stringResource(R.string.friends2_last_login))
    Row(verticalAlignment = Alignment.CenterVertically) {
        RadioButton(
            filter.login == FriendLogin.All,
            { onChange(filter.copy(login = FriendLogin.All)) },
            Modifier.testTag("friends-login-all"),
        )
        Text(
            stringResource(R.string.friends_login_all),
            Modifier.clickable { onChange(filter.copy(login = FriendLogin.All)) },
        )
        RadioButton(
            filter.login == FriendLogin.Inactive,
            { onChange(filter.copy(login = FriendLogin.Inactive)) },
            Modifier.testTag("friends-login-inactive"),
        )
        Text(
            stringResource(R.string.friends2_login_inactive),
            Modifier.clickable { onChange(filter.copy(login = FriendLogin.Inactive)) },
        )
    }
    if (filter.login == FriendLogin.Inactive) InactiveInput(filter, onChange)
}

@Composable
private fun FriendNameField(applied: String, debounceMs: Long, apply: (String) -> Unit) {
    var text by remember { mutableStateOf(applied) }
    var pushed by remember { mutableStateOf(applied) }
    val latestApply by rememberUpdatedState(apply)
    LaunchedEffect(applied) {
        if (applied != pushed) {
            text = applied
            pushed = applied
        }
    }
    LaunchedEffect(text) {
        if (text != pushed) {
            if (debounceMs > 0) delay(debounceMs)
            pushed = text
            latestApply(text)
        }
    }
    OutlinedTextField(
        text,
        { text = it },
        Modifier.fillMaxWidth().testTag("friends-name"),
        singleLine = true,
        label = { Text(stringResource(R.string.friends_friend_name)) },
    )
}

@Composable
private fun InactiveInput(filter: FriendFilter, onChange: (FriendFilter) -> Unit) {
    var menu by remember { mutableStateOf(false) }
    val amount = filter.inactiveAmount
    var text by remember { mutableStateOf(amount.toString()) }
    LaunchedEffect(amount) { if (text.toIntOrNull() != amount) text = amount.toString() }
    Row(
        Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(
            onClick = { onChange(filter.copy(loginAmount = amount - 1)) },
            enabled = amount > FRIEND_INACTIVE_MIN,
            modifier = Modifier.testTag("friends-login-minus"),
        ) { Text("−") }
        OutlinedTextField(
            text,
            { input ->
                val digits = input.filter { it.isDigit() }.take(3)
                if (digits.isEmpty()) {
                    text = ""
                } else {
                    val value = digits.toInt().coerceIn(FRIEND_INACTIVE_MIN, FRIEND_INACTIVE_MAX)
                    text = value.toString()
                    if (value != amount) onChange(filter.copy(loginAmount = value))
                }
            },
            Modifier.width(72.dp).testTag("friends-login-amount"),
            singleLine = true,
            textStyle =
            MaterialTheme.typography.bodyLarge.copy(textAlign = androidx.compose.ui.text.style.TextAlign.Center),
            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(
                keyboardType = androidx.compose.ui.text.input.KeyboardType.Number,
            ),
        )
        IconButton(
            onClick = { onChange(filter.copy(loginAmount = amount + 1)) },
            enabled = amount < FRIEND_INACTIVE_MAX,
            modifier = Modifier.testTag("friends-login-plus"),
        ) { Text("+") }
        Box {
            OutlinedButton(
                onClick = { menu = true },
                modifier = Modifier.testTag("friends-login-unit"),
                contentPadding = PaddingValues(start = 12.dp, end = 6.dp),
            ) {
                Text(stringResource(filter.loginUnit.label()), maxLines = 1)
                Icon(Icons.Default.ExpandMore, null, Modifier.size(18.dp))
            }
            DropdownMenu(menu, { menu = false }) {
                LoginUnit.entries.forEach { unit ->
                    DropdownMenuItem(
                        text = { Text(stringResource(unit.label())) },
                        modifier = Modifier.testTag("friends-unit-" + unit.name),
                        onClick = {
                            onChange(filter.copy(loginUnit = unit))
                            menu = false
                        },
                    )
                }
            }
        }
        Text(stringResource(R.string.friends2_login_or_more), maxLines = 1)
    }
}

@Composable
internal fun servantPickerName(names: GameNameMap, id: Long): String {
    val name = names.servants[id] ?: "#$id"
    val cls = names.servantData[id]?.className ?: return name
    val label = when (cls) {
        "saber" -> stringResource(R.string.friends_class_saber)
        "archer" -> stringResource(R.string.friends_class_archer)
        "lancer" -> stringResource(R.string.friends_class_lancer)
        "rider" -> stringResource(R.string.friends_class_rider)
        "caster" -> stringResource(R.string.friends_class_caster)
        "assassin" -> stringResource(R.string.friends_class_assassin)
        "berserker" -> stringResource(R.string.friends_class_berserker)
        else -> dashboardClass(cls)
    }
    return "($label) $name"
}

@Composable
internal fun FriendPicker(
    ce: Boolean,
    counts: Map<Long, Int>,
    names: GameNameMap,
    filter: FriendFilter,
    onDismiss: () -> Unit,
    choose: (Long?) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val displayNames = if (ce) names.equips else counts.keys.associateWith { servantPickerName(names, it) }
    val options = if (ce) friendCeOptions(counts, displayNames) else friendServantOptions(counts, displayNames, query)
    Column(Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(if (ce) R.string.friends2_ce else R.string.friends2_servant),
                Modifier.weight(1f),
                style = MaterialTheme.typography.titleLarge,
            )
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("friends-picker-done")) {
                Text(stringResource(R.string.friends_picker_done))
            }
        }
        if (!ce) {
            OutlinedTextField(
                query,
                { query = it },
                singleLine = true,
                label = { Text(stringResource(R.string.friends2_search)) },
                modifier = Modifier.fillMaxWidth().testTag("friends-search"),
            )
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
            TextButton(onClick = { choose(null) }) {
                Text(stringResource(if (ce) R.string.friends_all_ces else R.string.friends_all_servants))
            }
            if (ce && options.firstOrNull()?.id?.let(::isBondCe) == true) {
                Text(stringResource(R.string.friends2_bond_bonus), style = MaterialTheme.typography.titleSmall)
            }
            val groups = mutableListOf<MutableList<FriendOption>>()
            for (option in options) {
                val sameRun = ce && groups.isNotEmpty() && isBondCe(groups.last().last().id) == isBondCe(option.id)
                if (groups.isEmpty() || (ce && !sameRun)) {
                    groups.add(mutableListOf(option))
                } else {
                    groups.last().add(
                        option,
                    )
                }
            }
            groups.forEachIndexed { index, group ->
                if (index > 0) HorizontalDivider()
                ChipFlow {
                    group.forEach { option ->
                        val label = stringResource(R.string.friends_option_count, option.name, option.count)
                        FaceChip(
                            option.id in (if (ce) filter.ceIds else filter.servantIds),
                            { choose(option.id) },
                            Modifier.testTag("friends-pick-" + option.id),
                        ) {
                            Text(label)
                        }
                    }
                }
            }
        }
    }
}

private fun isBondCe(id: Long) = id == FRIEND_TEATIME_CE_ID || id in FRIEND_BOND_20_CE_IDS

private val COLUMN_WEIGHTS = listOf(.24f, .175f, .175f, .29f, .12f)

@Composable
private fun TableHeader() {
    Row(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer).padding(vertical = 10.dp)) {
        listOf(
            R.string.friends2_name,
            R.string.friends2_skills,
            R.string.friends2_appends,
            R.string.friends2_ce,
            R.string.friends2_login_column,
        )
            .forEachIndexed { index, label ->
                Text(
                    stringResource(label),
                    Modifier.weight(COLUMN_WEIGHTS[index]).padding(horizontal = 1.dp),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
    }
}

@Composable
private fun FriendTableRow(row: FriendRow, names: GameNameMap, now: Long, open: (Friend) -> Unit) {
    val friend = row.friend
    val slot = row.slot
    var expanded by rememberSaveable { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().testTag("friends-row")) {
        Row(
            Modifier.fillMaxWidth().clickable { expanded = !expanded }.padding(vertical = 8.dp),
            verticalAlignment = Alignment.Top,
        ) {
            Column(Modifier.weight(COLUMN_WEIGHTS[0]).padding(end = 2.dp)) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        names.servants[slot.svtId] ?: "#${slot.svtId}",
                        Modifier.weight(1f, fill = false),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (slot.grand) {
                        Text(
                            stringResource(R.string.friends_grand),
                            Modifier.testTag("friends-grand-badge")
                                .background(MaterialTheme.colorScheme.primaryContainer, MaterialTheme.shapes.extraSmall)
                                .padding(horizontal = 4.dp, vertical = 1.dp),
                            style =
                            MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            maxLines = 1,
                            softWrap = false,
                        )
                    }
                }
                PlayerNameText(
                    playerNameInFormat(
                        stringResource(R.string.friends2_name_line, slot.lv, slot.np, PLAYER_NAME_MARKER),
                        PLAYER_NAME_MARKER,
                        friend.name,
                        MaterialTheme.colorScheme.surface,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Text(
                slot.skills.joinToString("/"),
                Modifier.weight(COLUMN_WEIGHTS[1]).padding(horizontal = 1.dp),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
            Text(
                (0..4).joinToString("/") { slot.appends.getOrNull(it)?.toString() ?: "-" },
                Modifier.weight(COLUMN_WEIGHTS[2]).padding(horizontal = 1.dp).testTag("friends-appends"),
                style = MaterialTheme.typography.bodySmall,
                softWrap = true,
            )
            Column(Modifier.weight(COLUMN_WEIGHTS[3]).padding(start = 1.dp, end = 4.dp)) {
                val twoCes = row.grandSlot != null || slot.ce2Id?.takeIf { it != 0L } != null
                if (slot.ceId == 0L) {
                    Text(
                        stringResource(R.string.friends_ce_none),
                        style = MaterialTheme.typography.bodySmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                } else {
                    CeLine(
                        names.equips[slot.ceId] ?: "#${slot.ceId}",
                        slot.ceLimitCount,
                        slot.ceLv,
                        if (twoCes) 1 else 2,
                    )
                }
                if (row.grandSlot != null && slot.ce2Id == null) {
                    Text(
                        stringResource(R.string.friends_ce_none),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                slot.ce2Id?.takeIf { it != 0L }?.let {
                    CeLine(names.equips[it] ?: "#$it", slot.ce2LimitCount ?: 0, slot.ce2Lv ?: 0)
                }
                row.grandSlot?.let { grand ->
                    Text(
                        stringResource(
                            when (grand.bondEffect) {
                                FriendBondEffect.NpCharge -> R.string.friends_bond_np
                                FriendBondEffect.Base -> R.string.friends_bond_base
                                FriendBondEffect.None -> R.string.friends_bond_none
                            },
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        modifier = Modifier.testTag("friends-bond-effect"),
                    )
                }
            }
            Text(
                if (friend.lastLogin > 0) loginText(agoParts(now - friend.lastLogin)) else "–",
                Modifier.weight(COLUMN_WEIGHTS[4]).padding(horizontal = 1.dp),
                style = MaterialTheme.typography.bodySmall,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Clip,
            )
        }
        if (expanded) {
            Column(
                Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow).padding(8.dp).testTag(
                    "friends-expanded",
                ),
            ) {
                FriendActions(friend, open)
                Text(
                    stringResource(
                        R.string.friends2_expanded,
                        friend.lv,
                        if (row.grandSlot != null) servantPickerName(names, slot.svtId) else classLabel(slot.classId),
                        row.grandSlot?.seat?.toString() ?: row.deckIndex?.toString() ?: "–",
                        if (friend.lastLogin > 0) {
                            SimpleDateFormat("M/d HH:mm", Locale.getDefault()).format(
                                Date(friend.lastLogin * 1000),
                            )
                        } else {
                            stringResource(R.string.friends_login_unknown)
                        },
                    ),
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
        HorizontalDivider()
    }
}

@Composable
internal fun CeLine(name: String, limitCount: Int, lv: Int, nameLines: Int = 1) {
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.testTag("friends-ce-line")) {
        Text(
            name,
            Modifier.weight(1f, fill = false).alignByBaseline(),
            style = MaterialTheme.typography.bodySmall,
            maxLines = nameLines,
            overflow = TextOverflow.Ellipsis,
        )
        if (limitCount == FriendList.MAX_LIMIT_COUNT) {
            Text(
                stringResource(R.string.friends_ce_max),
                Modifier.alignByBaseline().background(
                    MaterialTheme.colorScheme.primaryContainer,
                    MaterialTheme.shapes.extraSmall,
                )
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onPrimaryContainer,
                maxLines = 1,
                softWrap = false,
            )
        }
        Text(
            stringResource(R.string.friends2_level_compact, lv),
            Modifier.alignByBaseline(),
            style = MaterialTheme.typography.labelSmall,
            maxLines = 1,
            softWrap = false,
        )
    }
}

@Composable
private fun loginText(parts: Pair<AgoUnit, Long>): String = stringResource(
    when (parts.first) {
        AgoUnit.Minutes -> R.string.friends2_login_min
        AgoUnit.Hours -> R.string.friends2_login_hour
        AgoUnit.Days -> R.string.friends2_login_day
    },
    parts.second.toInt(),
)

@Composable
internal fun classLabel(classId: Int): String = stringResource(
    when (classId) {
        1 -> R.string.p_support_class_saber
        2 -> R.string.p_support_class_archer
        3 -> R.string.p_support_class_lancer
        4 -> R.string.p_support_class_rider
        5 -> R.string.p_support_class_caster
        6 -> R.string.p_support_class_assassin
        7 -> R.string.p_support_class_berserker
        8 -> R.string.friends_class_extra
        else -> R.string.friends_class_all
    },
)
