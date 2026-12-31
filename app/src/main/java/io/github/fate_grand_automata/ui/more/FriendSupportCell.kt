package io.github.fate_grand_automata.ui.more

import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineBreak
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.scripts.capture.Friend
import io.github.fate_grand_automata.scripts.capture.FriendBondEffect
import io.github.fate_grand_automata.scripts.capture.FriendFormation
import io.github.fate_grand_automata.scripts.capture.FriendList
import io.github.fate_grand_automata.scripts.capture.FriendSlot
import io.github.fate_grand_automata.scripts.capture.deckAt
import io.github.fate_grand_automata.scripts.capture.grandAt
import io.github.fate_grand_automata.scripts.capture.supportAt
import io.github.fate_grand_automata.ui.Heading
import kotlinx.coroutines.sync.Semaphore

@Composable
internal fun FormationRow(
    friend: Friend,
    kind: FriendFormation,
    index: Int,
    names: GameNameMap,
    columns: Int,
    width: Dp,
    compact: Boolean,
    focus: Int,
    offset: ScrollState,
    requests: Semaphore,
) {
    val colors = MaterialTheme.colorScheme
    val grand = kind == FriendFormation.Grand
    val key = "${kind.name}-$index"
    val fs = if (compact) 11 else 12
    val h = with(LocalDensity.current) { (fs + 4).sp.toDp() }
    val row = remember(friend, kind, index, columns) {
        List(columns) { i ->
            if (grand) friend.grandAt(i + 1)?.supportSlot() else friend.supportAt(kind, index, i)
        }
    }
    val nameLines = if (compact || (!grand && row.any { it?.grand == true })) 2 else 1
    val gearHeight = 60.dp * (68f / 150f) + 3.dp + h * 2
    val second = grand || row.any { (it?.ce2Id ?: 0L) > 0 }
    val cellHeight = 40.dp + h * (nameLines + 3) + 16.dp +
        (gearHeight + 5.dp) * (if (second) 2 else 1) + (if (grand) h else 0.dp)
    Column(Modifier.fillMaxWidth().testTag("row-$key")) {
        if (!grand && friend.deckAt(kind, index) == null) {
            Box(Modifier.fillMaxWidth().heightIn(min = 66.dp), contentAlignment = Alignment.Center) {
                Text(
                    stringResource(R.string.friends_view_unassigned, formationTitle(kind), index + 1),
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.error,
                )
            }
        } else {
            Row(Modifier.fillMaxWidth().horizontalScroll(offset).testTag("scroll-$key")) {
                row.forEachIndexed { column, slot ->
                    val known = !grand || friend.grandKnown
                    val tint = when {
                        slot == null && known -> colors.errorContainer.copy(alpha = .28f)
                        column == focus -> colors.primaryContainer.copy(alpha = .32f)
                        else -> colors.surface
                    }
                    Box(
                        Modifier.width(width).height(cellHeight).background(tint).testTag("cell-$key-$column"),
                        contentAlignment = Alignment.Center,
                    ) {
                        VerticalDivider(
                            Modifier.align(Alignment.CenterStart),
                            color = colors.outlineVariant.copy(alpha = .50f),
                        )
                        if (slot == null) {
                            Text(
                                stringResource(
                                    if (known) R.string.friends_view_empty else R.string.friends_view_unknown,
                                ),
                                color = if (known) colors.error else colors.onSurfaceVariant,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        } else {
                            val bond = if (grand) friend.grandAt(column + 1)?.bondEffect else null
                            SupportCell(slot, names, bond, nameLines, h, fs, gearHeight, requests)
                        }
                    }
                }
            }
        }
        HorizontalDivider()
    }
}

@Composable
private fun SupportCell(
    slot: FriendSlot,
    names: GameNameMap,
    bond: FriendBondEffect?,
    nameLines: Int,
    h: Dp,
    fs: Int,
    gearHeight: Dp,
    requests: Semaphore,
) {
    val flagged = slot.grand && bond == null
    val name = names.servant(slot.svtId)
    val colors = MaterialTheme.colorScheme
    Column(
        Modifier.fillMaxSize().padding(horizontal = 2.dp, vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        FriendFace(slot.svtId, names.servantData[slot.svtId]?.icon, false, requests)
        Spacer(Modifier.height(4.dp))
        Entry(
            if (flagged) stringResource(R.string.friends_grand) + " · " + name else name,
            h,
            fs,
            nameLines,
            if (flagged) colors.primary else colors.onSurface,
            true,
        )
        Entry(stringResource(R.string.friends_view_svt_stats, slot.lv, slot.np), h, fs)
        SkillLevels(
            stringResource(R.string.friends2_skills),
            (0..2).joinToString("/") {
                slot.skills.getOrNull(it)?.toString()
                    ?: "-"
            },
            h,
            fs,
        )
        SkillLevels(
            stringResource(R.string.friends2_appends),
            (0..4).joinToString("/") {
                slot.appends.getOrNull(it)?.toString()
                    ?: "-"
            },
            h,
            fs,
        )
        Spacer(Modifier.height(5.dp))
        Equipment(slot.ceId, slot.ceLv, slot.ceLimitCount, names, h, fs, gearHeight, requests)
        if (bond != null || slot.ce2Id != null) {
            Spacer(Modifier.height(5.dp))
            Equipment(slot.ce2Id ?: 0, slot.ce2Lv ?: 0, slot.ce2LimitCount ?: 0, names, h, fs, gearHeight, requests)
        }
        if (bond != null) {
            val effect = when (bond) {
                FriendBondEffect.NpCharge -> R.string.friends_bond_np
                FriendBondEffect.Base -> R.string.friends_bond_base
                FriendBondEffect.None -> R.string.friends_bond_none
            }
            Entry(stringResource(effect), h, fs)
        }
    }
}

@Composable
private fun Equipment(
    id: Long,
    level: Int,
    limit: Int,
    names: GameNameMap,
    h: Dp,
    fs: Int,
    height: Dp,
    requests: Semaphore,
) {
    Column(
        Modifier.fillMaxWidth().height(height),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (id > 0) {
            FriendFace(id, names.equipData[id]?.icon, true, requests)
            Spacer(Modifier.height(3.dp))
            Entry(names.equip(id), h, fs, color = MaterialTheme.colorScheme.onSurface)
            val lb = if (limit ==
                FriendList.MAX_LIMIT_COUNT
            ) {
                stringResource(R.string.friends_ce_max)
            } else {
                stringResource(R.string.friends_view_ce_lb, limit)
            }
            Entry("Lv $level · $lb", h, fs)
        } else {
            Entry(stringResource(R.string.friends_ce_none), h, fs)
        }
    }
}

@Composable private fun SkillLevels(label: String, levels: String, height: Dp, fs: Int) {
    Box(Modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) {
        Text(
            "$label $levels",
            modifier = Modifier.fillMaxWidth(),
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall.copy(letterSpacing = 0.sp, lineHeight = (fs + 3).sp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            softWrap = false,
            autoSize = TextAutoSize.StepBased(9.sp, fs.sp, .5.sp),
        )
    }
}

@Composable private fun Entry(
    text: String,
    h: Dp,
    fs: Int,
    lines: Int = 1,
    color: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    emphasis: Boolean = false,
) {
    Box(Modifier.height(h * lines).fillMaxWidth(), contentAlignment = Alignment.Center) {
        Text(
            text,
            modifier = if (lines > 1) {
                Modifier.fillMaxWidth().padding(horizontal = 4.dp).wrapContentHeight(unbounded = true)
            } else {
                Modifier.fillMaxWidth()
            },
            style = if (lines > 1) {
                MaterialTheme.typography.bodySmall.copy(lineBreak = LineBreak.Heading)
            } else {
                LocalTextStyle.current
            },
            color = color, fontSize = fs.sp, lineHeight = (fs + 3).sp, letterSpacing = 0.sp,
            fontWeight = if (emphasis) FontWeight.SemiBold else FontWeight.Normal,
            textAlign = TextAlign.Center, maxLines = lines, overflow = TextOverflow.Ellipsis,
        )
    }
}
