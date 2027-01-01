package io.github.fate_grand_automata.ui.launcher

import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.SupportFilterBuild
import io.github.fate_grand_automata.capture.SupportFilterSettings
import io.github.fate_grand_automata.capture.SupportListFilterState
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.prefs.core.SupportFilterSource
import io.github.fate_grand_automata.prefs.core.SupportPrefsCore
import io.github.fate_grand_automata.scripts.capture.DisplayedAscension
import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import io.github.fate_grand_automata.ui.more.SupportListLastResultLine
import io.github.fate_grand_automata.ui.more.matchingProfiles
import io.github.fate_grand_automata.ui.pref_support.ascensionLabel
import io.github.fate_grand_automata.ui.pref_support.rememberCaptureAvailable
import io.github.fate_grand_automata.ui.pref_support.rememberSupportFilterBuild
import io.github.fate_grand_automata.ui.pref_support.supportFilterStopReason
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.util.SupportNameResources.getLocalizedCEName
import io.github.fate_grand_automata.util.SupportNameResources.getLocalizedServantName
import io.github.fate_grand_automata.util.portraits.ServantPortraitFolder
import io.github.fate_grand_automata.util.stringRes
import kotlinx.coroutines.flow.map

// #695, #728
@Composable
internal fun rememberSupportFilterOffered(prefs: PrefsCore): Boolean = rememberCaptureAvailable(prefs)

// #695, #708
@Composable
internal fun SupportFilterLauncherPanel(
    prefs: PrefsCore,
    selectedConfigId: String?,
    server: SupportFilterServer,
    modifier: Modifier = Modifier,
    build: (@Composable (SupportPrefsCore) -> SupportFilterBuild?)? = null,
) {
    val filter = prefs.supportFilter(server)
    val active = filter.conditions
    var on by filter.enabled.remember()
    val source by filter.source.remember()
    val sourceName by filter.sourceName.remember()
    val profileIds by prefs.supportFilterProfiles.remember()
    val changes = remember(active) { SupportFilterSettings.changes(active).map { SupportFilterSettings.of(active) } }
    val settings by changes.collectAsState(initial = SupportFilterSettings.of(active))
    val reason = if (on) supportFilterStopReason(build?.invoke(active) ?: rememberSupportFilterBuild(active)) else null
    val setOn = { value: Boolean ->
        on = value
        if (!value) SupportListFilterState[server].result.clear()
    }

    Column(
        modifier
            .testTag(SUPPORT_FILTER_PANEL_TAG)
            .fillMaxHeight()
            .padding(start = 7.dp, end = 7.dp, top = 5.dp),
    ) {
        // #708
        QuestItemCheckbox(
            checked = on,
            enabled = true,
            text = stringResource(R.string.support_filter_panel_server, server.name),
            modifier = Modifier.fillMaxWidth(),
            checkboxModifier = Modifier.testTag(SUPPORT_FILTER_TOGGLE_TAG),
            onChange = setOn,
        )
        val sourceValue = sourceLabel(source, sourceName)
        val sourceText = stringResource(R.string.support_filter_from, sourceValue)
        Text(
            buildAnnotatedString {
                append(sourceText)
                val start = sourceText.indexOf(sourceValue)
                if (start >=
                    0
                ) {
                    addStyle(
                        SpanStyle(color = MaterialTheme.colorScheme.onSurface, fontWeight = FontWeight.Medium),
                        start,
                        start + sourceValue.length,
                    )
                }
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.secondary,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(start = 6.dp, bottom = 5.dp).testTag(SUPPORT_FILTER_SOURCE_TAG),
        )
        HorizontalDivider()
        Column(
            Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(key(server, selectedConfigId, source, sourceName) { rememberScrollState() })
                .padding(horizontal = 3.dp, vertical = 8.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            if (reason != null) {
                Text(
                    reason,
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.testTag(SUPPORT_FILTER_REASON_TAG),
                )
            }
            SupportFilterDetails(settings)
        }
        HorizontalDivider()
        SupportListLastResultLine(server, Modifier.padding(start = 3.dp, end = 3.dp, top = 6.dp))
        Text(
            stringResource(R.string.support_filter_take_from),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.secondary,
            modifier = Modifier.padding(start = 3.dp, top = 6.dp),
        )
        val takeConfigDescription = stringResource(R.string.support_filter_take_config)
        val loadProfileDescription = stringResource(R.string.support_filter_load_profile)
        // #719
        Row(Modifier.padding(vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                onClick = {
                    val id = selectedConfigId ?: return@OutlinedButton
                    prefs.applyBattleFilter(server, id, useScript = true)
                },
                enabled = selectedConfigId != null,
                contentPadding = LauncherCompactButtonPadding,
                modifier = Modifier
                    .height(LauncherCompactButtonHeight)
                    .testTag(SUPPORT_FILTER_TAKE_CONFIG_TAG)
                    .semantics { contentDescription = takeConfigDescription },
            ) {
                LauncherCompactButtonLabel(
                    stringResource(R.string.support_filter_take_script),
                    textAlign = TextAlign.Start,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            LoadProfileButton(prefs, server, selectedConfigId, profileIds, loadProfileDescription)
        }
    }
}

@Composable
private fun LoadProfileButton(
    prefs: PrefsCore,
    server: SupportFilterServer,
    selectedConfigId: String?,
    profileIds: Set<String>,
    description: String,
) {
    var open by remember(server, selectedConfigId) { mutableStateOf(false) }
    val profiles = remember(profileIds) { prefs.supportFilterProfilesToShow(profileIds) }
        .matchingProfiles { it.allows(server) }
    Box {
        OutlinedButton(
            onClick = { open = true },
            enabled = profiles.isNotEmpty(),
            contentPadding = LauncherCompactButtonPadding,
            modifier = Modifier
                .height(LauncherCompactButtonHeight)
                .testTag(SUPPORT_FILTER_LOAD_PROFILE_TAG)
                .semantics { contentDescription = description },
        ) {
            LauncherCompactButtonLabel(
                stringResource(R.string.support_filter_take_profile),
                textAlign = TextAlign.Start,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (profile in profiles) {
                val name by key(profile.id) { profile.name.remember() }
                DropdownMenuItem(
                    text = { Text(name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    onClick = {
                        prefs.loadSupportFilter(profile, server, selectedConfigId)
                        open = false
                    },
                    modifier = Modifier.testTag("$SUPPORT_FILTER_PROFILE_ITEM_TAG${profile.id}"),
                )
            }
        }
    }
}

@Composable
private fun sourceLabel(source: SupportFilterSource, name: String): String = when (source) {
    SupportFilterSource.None -> stringResource(R.string.support_filter_from_none)
    SupportFilterSource.Config -> stringResource(R.string.support_filter_from_config, name)
    SupportFilterSource.Profile -> stringResource(R.string.support_filter_from_profile, name)
}

@Composable
private fun SupportFilterDetails(settings: SupportFilterSettings) {
    val context = LocalContext.current
    val servants = settings.servants.isNotEmpty()
    val ces = settings.ces.isNotEmpty()
    val colors = MaterialTheme.colorScheme
    val styles = MaterialTheme.typography
    if (servants) {
        val looks = settings.displayedAscensions.mapNotNull(DisplayedAscension::parse)
            .groupBy({ it.second }, { if (it.first == DisplayedAscension.LEGACY_FINAL) "s3" else it.first })
        val order = DisplayedAscension.ORDER
        Text(
            stringResource(R.string.support_filter_line_servants),
            style = styles.labelMedium,
            color = colors.secondary,
        )
        for (servant in settings.servants.sorted()) {
            val name = getLocalizedServantName(context, servant)
            val chosen = looks[servant].orEmpty().distinct().sortedBy(order::indexOf)
            Text(
                if (chosen.isEmpty()) name else "$name (${chosen.map { ascensionLabel(it) }.joinToString(", ")})",
                style = styles.titleSmall,
            )
        }
    }
    if (ces) {
        Row(
            Modifier.fillMaxWidth().padding(top = if (servants) 5.dp else 0.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.support_filter_line_ces),
                modifier = Modifier.weight(1f),
                style = styles.labelMedium,
                color = colors.secondary,
            )
            if (settings.mlb) {
                Text(
                    stringResource(R.string.support_list_filter_part_mlb),
                    style = styles.labelSmall,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.border(
                        1.dp,
                        colors.outlineVariant,
                        CircleShape,
                    ).padding(horizontal = 6.dp, vertical = 1.dp),
                )
            }
        }
        for (ce in settings.ces.sorted()) {
            Text(getLocalizedCEName(context, ServantPortraitFolder.displayName(ce)), style = styles.bodySmall)
        }
    }

    val basic = mutableListOf<Pair<String, String?>>()
    fun levels(maxed: List<Boolean>) = maxed.joinToString(" / ") { if (it) "10" else "×" }
    if (servants) {
        if (settings.maxAscended) basic += stringResource(R.string.support_list_filter_part_final) to null
        if (settings.skills.any { it }) {
            basic +=
                stringResource(R.string.dashboard_col_skills) to levels(settings.skills)
        }
        if (settings.appendCheck && settings.appends.any { it }) {
            basic += stringResource(R.string.dashboard_col_appends) to levels(settings.appends)
        }
    }
    if (settings.npCheck && settings.minimumNp > 1) {
        basic += stringResource(R.string.dashboard_col_np) to "${settings.minimumNp}+"
    }
    if (settings.score62) basic += stringResource(R.string.dashboard_class_score) to "+62"
    val extra = mutableListOf<Pair<String, String?>>()
    if (settings.grandServant) {
        extra += stringResource(R.string.p_battle_config_support_grand_servant) to null
        if (settings.grandScore16) extra += stringResource(R.string.support_filter_grand_score) to "+16"
        if (settings.grandBondTotalMin > 0) {
            extra += stringResource(R.string.support_list_filter_part_grand_bond, settings.grandBondTotalMin) to null
        }
        if (ces) {
            if (settings.bondCeEffect != BondCEEffectEnum.Ignore) {
                extra +=
                    stringResource(R.string.support_filter_bond_ce) to stringResource(settings.bondCeEffect.stringRes)
            }
            if (settings.bothCeSlots) extra += stringResource(R.string.support_list_filter_part_both_ces) to null
        }
    }
    if (settings.friendsOnly) extra += stringResource(R.string.support_list_filter_part_friends) to null
    var hasDetails = servants || ces
    for (group in listOf(basic, extra)) {
        if (group.isEmpty()) continue
        if (hasDetails) HorizontalDivider(Modifier.padding(vertical = 5.dp))
        hasDetails = true
        for ((name, value) in group) {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 22.dp).semantics(mergeDescendants = true) {},
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    name,
                    modifier = Modifier.weight(1f).padding(end = 4.dp),
                    style = styles.bodySmall,
                    color = if (value == null) colors.onSurface else colors.secondary,
                )
                if (value == null) {
                    Icon(
                        Icons.Default.Check,
                        contentDescription = null,
                        tint = colors.primary,
                        modifier = Modifier.size(15.dp),
                    )
                } else {
                    Text(value, style = styles.labelLarge, textAlign = TextAlign.End)
                }
            }
        }
    }
    if (!hasDetails) Text(stringResource(R.string.support_list_filter_none), style = styles.bodyMedium)
}

// #704
@Composable
private fun grandParts(settings: SupportFilterSettings): List<String> {
    if (!settings.grandServant) return emptyList()
    val parts = mutableListOf(stringResource(R.string.p_battle_config_support_grand_servant))
    if (settings.grandScore16) parts += stringResource(R.string.support_list_filter_part_grand_score)
    if (settings.grandBondTotalMin > 0) {
        parts += stringResource(R.string.support_list_filter_part_grand_bond, settings.grandBondTotalMin)
    }
    if (settings.ces.isNotEmpty()) {
        if (settings.bondCeEffect != BondCEEffectEnum.Ignore) {
            parts +=
                stringResource(
                    R.string.support_list_filter_part_bond_ce,
                    stringResource(settings.bondCeEffect.stringRes),
                )
        }
        if (settings.bothCeSlots) parts += stringResource(R.string.support_list_filter_part_both_ces)
    }
    return parts
}

@Composable
internal fun supportFilterSummary(settings: SupportFilterSettings): String {
    val parts = mutableListOf<String>()
    val hasServants = settings.servants.isNotEmpty()
    fun maxed(levels: List<Boolean>) = levels.joinToString("/") { if (it) "10" else "x" }
    if (hasServants) parts += stringResource(R.string.support_list_filter_part_servants, settings.servants.size)
    if (settings.ces.isNotEmpty()) {
        parts += stringResource(R.string.support_list_filter_part_ces, settings.ces.size)
        if (settings.mlb) parts += stringResource(R.string.support_list_filter_part_mlb)
    }
    if (hasServants) {
        if (settings.maxAscended) parts += stringResource(R.string.support_list_filter_part_final)
        if (settings.displayedAscensions.mapNotNull(DisplayedAscension::parse).any { it.second in settings.servants }) {
            parts += stringResource(R.string.support_list_filter_part_ascension)
        }
        if (settings.skills.any { it }) {
            parts +=
                stringResource(R.string.support_list_filter_part_skills, maxed(settings.skills))
        }
        if (settings.appendCheck && settings.appends.any { it }) {
            parts += stringResource(R.string.support_list_filter_part_appends, maxed(settings.appends))
        }
    }
    if (settings.npCheck &&
        settings.minimumNp > 1
    ) {
        parts += stringResource(R.string.support_list_filter_part_np, settings.minimumNp)
    }
    if (settings.score62) parts += stringResource(R.string.support_list_filter_part_score)
    parts += grandParts(settings)
    if (settings.friendsOnly) parts += stringResource(R.string.support_list_filter_part_friends)
    return if (parts.isEmpty()) stringResource(R.string.support_list_filter_none) else parts.joinToString(" · ")
}

internal const val SUPPORT_FILTER_CHIP_TAG = "launcher:supportFilter:chip"
internal const val SUPPORT_FILTER_PANEL_TAG = "launcher:supportFilter:panel"
internal const val SUPPORT_FILTER_TOGGLE_TAG = "launcher:supportFilter:toggle"
internal const val SUPPORT_FILTER_SOURCE_TAG = "launcher:supportFilter:source"
internal const val SUPPORT_FILTER_REASON_TAG = "launcher:supportFilter:reason"
internal const val SUPPORT_FILTER_TAKE_CONFIG_TAG = "launcher:supportFilter:takeConfig"
internal const val SUPPORT_FILTER_LOAD_PROFILE_TAG = "launcher:supportFilter:loadProfile"
internal const val SUPPORT_FILTER_PROFILE_ITEM_TAG = "launcher:supportFilter:profile:"
