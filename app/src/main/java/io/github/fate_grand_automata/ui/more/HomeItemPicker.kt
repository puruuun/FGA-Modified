package io.github.fate_grand_automata.ui.more

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.DashboardItem
import io.github.fate_grand_automata.capture.DashboardStateTables
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.capture.InventoryGroup
import io.github.fate_grand_automata.capture.dashboardItems
import io.github.fate_grand_automata.capture.dashboardResources
import io.github.fate_grand_automata.capture.dashboardTeapots
import io.github.fate_grand_automata.capture.dashboardUserItems
import io.github.fate_grand_automata.capture.heldTeapots
import io.github.fate_grand_automata.ui.account.FRUIT_ORDER
import io.github.fate_grand_automata.ui.account.RESOURCE_ORDER
import io.github.fate_grand_automata.ui.account.TEAPOT_ROW
import io.github.fate_grand_automata.ui.account.label
import io.github.fate_grand_automata.ui.home.homeItemNames
import io.github.fate_grand_automata.ui.log.ResourceIcon
import io.github.fate_grand_automata.ui.log.resourceName
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

internal data class PickerGroup(val group: InventoryGroup?, val keys: List<String>)

internal data class ItemPickerData(
    val groups: List<PickerGroup>,
    val names: GameNameMap = GameNameMap(),
    val teapotIcon: Long? = null,
)

internal val PICKER_RESOURCE_KEYS: List<String> = RESOURCE_ORDER + FRUIT_ORDER.map { it.toString() }

internal fun pickerGroups(inventories: List<List<DashboardItem>>): List<PickerGroup> {
    val held = inventories.flatten().filter { it.group != InventoryGroup.Coins }
    val groups = InventoryGroup.entries.filter { it != InventoryGroup.Coins }.mapNotNull { group ->
        val ids = held.filter { it.group == group }.map { it.id }.distinct()
        val ordered = if (group == InventoryGroup.Materials) ids.asReversed() else ids
        ordered.takeIf { it.isNotEmpty() }?.let { PickerGroup(group, it.map { id -> id.toString() }) }
    }
    return listOf(PickerGroup(null, PICKER_RESOURCE_KEYS)) + groups
}

internal fun toggleItemKey(selected: List<String>, key: String): List<String> =
    if (key in selected) selected - key else selected + key

@HiltViewModel
internal class HomeItemPickerViewModel @Inject constructor(@ApplicationContext private val context: Context) :
    ViewModel() {
    private val _data = MutableStateFlow(ItemPickerData(pickerGroups(emptyList())))
    val data: StateFlow<ItemPickerData> = _data

    init {
        viewModelScope.launch(Dispatchers.IO) { _data.value = load() }
    }

    private fun load(): ItemPickerData {
        CaptureTracker.init(context)
        val cache = GameNames(File(context.filesDir, "capture/names"))
        val names = homeItemNames(cache::cachedRows)
        val inventories = mutableListOf<List<DashboardItem>>()
        var teapotIcon: Long? = null
        CaptureTracker.accounts.value.forEach { account ->
            val state = CaptureTracker.loadState(account.id) ?: return@forEach
            val tables = DashboardStateTables(state)
            val items = dashboardItems(tables)
            val held = heldTeapots(items, names)
            val resources = dashboardResources(tables.rows("userGame")?.firstOrNull(), items)
            dashboardUserItems(items, resources, held.keys, names)?.let { inventories += it }
            if (teapotIcon == null) teapotIcon = dashboardTeapots(held, items, names)?.iconId
            CaptureTracker.releaseState(account.id)
        }
        return ItemPickerData(pickerGroups(inventories), names, teapotIcon)
    }
}

@Composable
internal fun HomeItemPickerDialog(
    data: ItemPickerData,
    selected: List<String>,
    onChange: (List<String>) -> Unit,
    onReset: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("home-items-picker"),
        title = { Text(stringResource(R.string.home_recent_change_items)) },
        text = {
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = 420.dp).testTag("home-items-list")) {
                data.groups.forEach { group ->
                    item(key = "group:${group.group?.name}") {
                        Text(
                            stringResource(group.group?.label() ?: R.string.home_items_group_resources),
                            Modifier.padding(top = 12.dp, bottom = 4.dp),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    items(group.keys, key = { "item:${group.group?.name}:$it" }) { key ->
                        PickerRow(key, data, key in selected) { onChange(toggleItemKey(selected, key)) }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss, modifier = Modifier.testTag("home-items-close")) {
                Text(stringResource(R.string.home_items_close))
            }
        },
        dismissButton = {
            TextButton(onClick = onReset, modifier = Modifier.testTag("home-items-reset")) {
                Text(stringResource(R.string.home_items_reset))
            }
        },
    )
}

@Composable
private fun PickerRow(key: String, data: ItemPickerData, checked: Boolean, onToggle: () -> Unit) {
    val teapot = key == TEAPOT_ROW
    val id = if (teapot) data.teapotIcon else key.toLongOrNull()
    val name = if (teapot) {
        stringResource(R.string.dashboard_teapots)
    } else {
        id?.let { resourceName(2, it, data.names) } ?: key
    }
    Row(
        Modifier.fillMaxWidth()
            .testTag("home-item-option:$key")
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Box(Modifier.size(32.dp)) { id?.let { ResourceIcon(2, it, data.names) } }
        Text(name, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
