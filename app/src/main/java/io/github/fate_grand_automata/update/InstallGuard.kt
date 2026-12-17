package io.github.fate_grand_automata.update

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object InstallGuard {
    private val lock = Any()
    private val _scriptBusy = MutableStateFlow(false)
    val scriptBusy: StateFlow<Boolean> = _scriptBusy.asStateFlow()
    private val _committed = MutableStateFlow(false)
    val committed: StateFlow<Boolean> = _committed.asStateFlow()

    fun beginScriptStart(): Boolean = synchronized(lock) {
        if (_committed.value) {
            false
        } else {
            _scriptBusy.value = true
            true
        }
    }

    fun setScriptBusy(busy: () -> Boolean) = synchronized(lock) { _scriptBusy.value = busy() }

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
        _scriptBusy.value = false
        _committed.value = false
    }
}

class StartedActivities {
    private var started = 0
    private var relaunching = 0

    val any: Boolean
        get() = synchronized(this) { started > 0 }

    fun onStarted() = synchronized(this) {
        if (relaunching > 0) relaunching-- else started++
    }

    fun onStopped(changingConfigurations: Boolean) = synchronized(this) {
        if (changingConfigurations) {
            relaunching++
        } else if (started > 0) {
            started--
        }
    }
}

object ForegroundGame {
    private const val AFTER_PROCESS_START = true

    @Volatile
    var lastWindowIsFgo: Boolean = AFTER_PROCESS_START
        private set

    fun onWindowStateChanged(isFgo: Boolean) {
        lastWindowIsFgo = isFgo
    }

    fun onOwnActivityStarted() {
        lastWindowIsFgo = false
    }

    internal fun resetForTest() {
        lastWindowIsFgo = AFTER_PROCESS_START
    }
}
