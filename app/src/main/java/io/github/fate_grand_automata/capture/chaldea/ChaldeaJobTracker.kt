package io.github.fate_grand_automata.capture.chaldea

import io.github.fate_grand_automata.scripts.capture.chaldea.ChaldeaSyncSession
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

object ChaldeaJobTracker {
    private val lock = Any()
    private var open = 0
    private val _active = MutableStateFlow(false)
    val active: StateFlow<Boolean> = _active.asStateFlow()

    fun track(session: ChaldeaSyncSession?): ChaldeaSyncSession? {
        if (session == null) return null
        synchronized(lock) {
            open++
            _active.value = true
        }
        return TrackedSession(session)
    }

    private fun closed() = synchronized(lock) {
        open = (open - 1).coerceAtLeast(0)
        _active.value = open > 0
    }

    internal fun inner(session: ChaldeaSyncSession?): ChaldeaSyncSession? =
        (session as? TrackedSession)?.inner ?: session

    internal fun resetForTest() = synchronized(lock) {
        open = 0
        _active.value = false
    }

    private class TrackedSession(val inner: ChaldeaSyncSession) : ChaldeaSyncSession by inner {
        private val done = AtomicBoolean(false)

        override fun close() {
            try {
                inner.close()
            } finally {
                if (done.compareAndSet(false, true)) closed()
            }
        }
    }
}
