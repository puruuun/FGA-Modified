package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.SupportListCounts
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

class SupportListLastResult {
    sealed interface Result {
        data class Filtered(val counts: SupportListCounts) : Result
        data object Unchanged : Result
    }

    private val state = MutableStateFlow<Result?>(null)
    val last: StateFlow<Result?> get() = state

    @Volatile
    var revision = 0L
        private set

    @Synchronized
    fun record(expected: Long, result: Result): Boolean {
        if (expected != revision) return false
        state.value = result
        return true
    }

    @Synchronized
    fun clear() {
        revision++
        state.value = null
    }
}
