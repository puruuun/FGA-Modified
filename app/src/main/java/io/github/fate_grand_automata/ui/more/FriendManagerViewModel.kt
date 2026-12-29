package io.github.fate_grand_automata.ui.more

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import io.github.fate_grand_automata.capture.CaptureAccount
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.GameNameMap
import io.github.fate_grand_automata.capture.GameNames
import io.github.fate_grand_automata.scripts.capture.FriendRoster
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.toSet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

// #258
data class FriendManagerAccount(
    val account: CaptureAccount,
    val friendCount: Int,
    val updatedAt: Long,
    val roster: FriendRoster?,
) {
    constructor(
        account: CaptureAccount,
        roster: FriendRoster,
    ) : this(account, roster.friends.size, roster.updatedAt, roster)
}

internal fun defaultFriendAccount(
    current: String?,
    accounts: List<FriendManagerAccount>,
    requested: String? = null,
): String? = accounts.firstOrNull { requested != null && it.account.id == requested }?.account?.id
    ?: accounts.firstOrNull { it.account.id == current }?.account?.id
    ?: accounts.sortedWith(compareByDescending<FriendManagerAccount> { it.updatedAt }.thenBy { it.account.id })
        .firstOrNull()?.account?.id

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class FriendManagerViewModel @Inject constructor(@ApplicationContext context: Context) : ViewModel() {
    val currentId = CaptureTracker.currentId
    private val selected = MutableStateFlow<String?>(null)
    private val listed = CaptureTracker.accounts.map { accounts ->
        accounts.mapNotNull { account ->
            account.friendCount?.let { FriendManagerAccount(account, it, account.friendUpdatedAt, null) }
        }
    }

    fun select(id: String?) {
        selected.value = id
    }

    val accounts = combine(listed, selected, currentId, CaptureTracker.rosterRevision) { list, chosen, current, _ ->
        Triple(list, chosen, current)
    }.mapLatest { (list, chosen, current) ->
        val target = defaultFriendAccount(current, list, chosen)
        list.map { item ->
            if (item.account.id ==
                target
            ) {
                item.copy(roster = withContext(Dispatchers.IO) { CaptureTracker.loadRoster(item.account.id) })
            } else {
                item
            }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), emptyList())

    val names = flow {
        val cache = GameNames(File(context.filesDir, "capture/names"))
        emitAll(
            accounts.mapLatest { list ->
                val active = list.filter { it.roster != null }
                val slots = active.flatMap { it.roster!!.friends.values }
                    .flatMap { it.slots + it.grandSlots.map { grand -> grand.supportSlot() } }
                if (slots.isEmpty()) return@mapLatest GameNameMap()
                cache.friends(
                    slots.map { it.svtId }.toSet(),
                    slots.flatMap { listOfNotNull(it.ceId, it.ce2Id) }.filter { it != 0L }.toSet(),
                    hasJpAccount = active.any { it.account.server == "JP" },
                )
            },
        )
    }.flowOn(Dispatchers.IO)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), GameNameMap())

    init {
        viewModelScope.launch(Dispatchers.IO) { CaptureTracker.init(context) }
    }
}
