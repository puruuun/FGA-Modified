package io.github.fate_grand_automata.ui.card_priority

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshots.SnapshotStateList
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.Pref
import io.github.fate_grand_automata.scripts.enums.CardPrioritySplit
import io.github.fate_grand_automata.scripts.modules.ChainPriorityAvailability
import io.github.fate_grand_automata.ui.CappedWidth
import io.github.fate_grand_automata.ui.Heading
import io.github.fate_grand_automata.ui.prefs.DropdownPreference
import io.github.fate_grand_automata.ui.prefs.LocalPreferenceContainerColor
import io.github.fate_grand_automata.ui.prefs.remember
import io.github.fate_grand_automata.util.stringRes
import kotlinx.coroutines.launch

@Composable
fun CardPriorityView(
    items: SnapshotStateList<CardPriorityListItem>,
    cardPrioritySplit: Pref<CardPrioritySplit>,
    cardSwapDetection: Pref<Boolean>,
    profileIndex: Int = 0,
    chainShown: Boolean = ChainPriorityAvailability.SHOWN,
) {
    CompositionLocalProvider(LocalPreferenceContainerColor provides Color.Transparent) {
        CardPriorityContent(items, cardPrioritySplit, cardSwapDetection, profileIndex, chainShown)
    }
}

@Composable
private fun CardPriorityContent(
    items: SnapshotStateList<CardPriorityListItem>,
    cardPrioritySplit: Pref<CardPrioritySplit>,
    cardSwapDetection: Pref<Boolean>,
    profileIndex: Int = 0,
    chainShown: Boolean = ChainPriorityAvailability.SHOWN,
) {
    val pagerState = rememberPagerState(pageCount = { items.size })
    val scope = rememberCoroutineScope()

    CappedWidth {
        Box(
            modifier = Modifier
                .fillMaxSize(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
            ) {
                Heading(
                    stringResource(R.string.card_priority) + " · " +
                        stringResource(R.string.command_start_profile_caption, profileIndex + 1),
                )

                val split by cardPrioritySplit.remember()
                cardPrioritySplit.DropdownPreference(
                    title = stringResource(R.string.card_priority_split_by),
                    entries = CardPrioritySplit.entries.associateWith { stringResource(it.stringRes) },
                )

                Spacer(Modifier.padding(bottom = 16.dp))

                CardPriorityWaveSelector(
                    items = items,
                    selectedWave = pagerState.currentPage,
                    split = split,
                    onSelectedWaveChange = { scope.launch { pagerState.animateScrollToPage(it) } },
                )

                HorizontalDivider()

                HorizontalPager(
                    state = pagerState,
                    verticalAlignment = Alignment.Top,
                    modifier = Modifier
                        .fillMaxWidth(),
                ) {
                    Column {
                        items.getOrNull(it)?.Render(cardSwapDetection, chainShown)
                    }
                }
            }
        }
    }
}
