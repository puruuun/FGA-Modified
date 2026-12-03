package io.github.fate_grand_automata.runner

import io.github.fate_grand_automata.scripts.supportSelection.SupportScoreEngine
import timber.log.Timber

/**
 * The engine of one script run's component, which [ScriptManager] frees as soon as the run ends
 * instead of waiting on a finalizer: the Rust support-score engine (issue #568, its model).
 *
 * [release] and [attach] are called from the main thread (`startScript`, the service's
 * `onDestroy`) and from `Dispatchers.Default` (`onScriptExit` and the early exits inside the
 * launched start), and those calls can overlap. Closing can take long. So the monitor guards only
 * the field; whoever takes the engine out of it closes it, after leaving the monitor. The engine is
 * taken out once, so it is closed exactly once, and no caller waits for another caller's close.
 */
class RunEngines {
    private var supportScoreEngine: SupportScoreEngine? = null

    /**
     * Holds the engine of a new run. Whatever an earlier run left is swapped out under the monitor
     * and closed after leaving it, so the new engine is already held while the old one closes.
     */
    fun attach(supportScoreEngine: SupportScoreEngine) {
        val old = synchronized(this) {
            val taken = this.supportScoreEngine
            this.supportScoreEngine = supportScoreEngine
            taken
        }
        close(old)
    }

    fun release() {
        val taken = synchronized(this) {
            val taken = supportScoreEngine
            supportScoreEngine = null
            taken
        }
        close(taken)
    }

    private fun close(supportScoreEngine: SupportScoreEngine?) {
        supportScoreEngine?.let {
            runCatching { it.close() }
                .onFailure { e -> Timber.w(e, "Failed to release the support-score engine") }
        }
    }
}
