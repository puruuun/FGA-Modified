package io.github.fate_grand_automata.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicBoolean

object InstallGuard {
    private val lock = Any()
    private var scriptHolds = 0
    private val _scriptBusy = MutableStateFlow(false)
    val scriptBusy: StateFlow<Boolean> = _scriptBusy.asStateFlow()
    private val _committed = MutableStateFlow(false)
    val committed: StateFlow<Boolean> = _committed.asStateFlow()

    class ScriptHold internal constructor() {
        private val released = AtomicBoolean(false)

        fun release() {
            if (released.compareAndSet(false, true)) dropScriptHold()
        }
    }

    fun beginScriptStart(): ScriptHold? = synchronized(lock) {
        if (_committed.value) null else addScriptHold()
    }

    fun holdScript(): ScriptHold = synchronized(lock) { addScriptHold() }

    private fun addScriptHold(): ScriptHold {
        scriptHolds++
        publishScriptBusy()
        return ScriptHold()
    }

    private fun dropScriptHold() = synchronized(lock) {
        if (scriptHolds > 0) scriptHolds--
        publishScriptBusy()
    }

    private fun publishScriptBusy() {
        _scriptBusy.value = scriptHolds > 0
    }

    fun beginInstall(idle: () -> Boolean): Boolean = synchronized(lock) {
        if (_committed.value || _scriptBusy.value || !idle()) {
            false
        } else {
            _committed.value = true
            true
        }
    }

    fun installEnded() = synchronized(lock) { _committed.value = false }

    internal fun resetForTest() = synchronized(lock) {
        scriptHolds = 0
        _scriptBusy.value = false
        _committed.value = false
    }
}

class ActivityCount {
    private var open = 0
    private var relaunching = 0

    val any: Boolean
        get() = synchronized(this) { open > 0 }

    fun opened() = synchronized(this) {
        if (relaunching > 0) relaunching-- else open++
    }

    fun closed(changingConfigurations: Boolean) = synchronized(this) {
        if (changingConfigurations) {
            relaunching++
        } else if (open > 0) {
            open--
        }
    }
}

object ForegroundGame {
    private const val AFTER_PROCESS_START = true
    private const val SYSTEM_UI = "com.android.systemui"

    @Volatile
    var lastWindowIsFgo: Boolean = AFTER_PROCESS_START
        private set

    fun onWindowStateChanged(windowPackage: String, ownPackage: String, isFgo: Boolean) {
        if (windowPackage == ownPackage || windowPackage == SYSTEM_UI) return
        lastWindowIsFgo = isFgo
    }

    fun onOwnActivityStarted() {
        lastWindowIsFgo = false
    }

    internal fun resetForTest() {
        lastWindowIsFgo = AFTER_PROCESS_START
    }
}
