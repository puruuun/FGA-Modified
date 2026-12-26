package io.github.fate_grand_automata.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.fate_grand_automata.prefs.core.Pref
import io.github.fate_grand_automata.root.openRootControlShell
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicInteger

private val controlRequestCodes = AtomicInteger(0x4000)

internal class RootControlViewModel(
    private val checkRoot: () -> Boolean,
    private val ioDispatcher: CoroutineDispatcher,
) : ViewModel() {
    constructor() : this(::openRootControlShell, Dispatchers.IO)

    var asking by mutableStateOf(false)
        private set
    var denied by mutableStateOf(false)
        private set

    private var selection = 0

    fun beginSelection(): Int {
        denied = false
        selection = controlRequestCodes.incrementAndGet()
        return selection
    }

    fun isCurrent(request: Int) = request == selection

    fun setEnabled(useRootControl: Pref<Boolean>, useShizuku: Pref<Boolean>, enabled: Boolean) {
        if (asking) return
        val request = beginSelection()
        if (!enabled) {
            useRootControl.set(false)
            return
        }

        val previousShizuku = useShizuku.get()
        asking = true
        viewModelScope.launch {
            try {
                val granted = withContext(ioDispatcher) { checkRoot() }
                if (!isCurrent(request) || useShizuku.get() != previousShizuku) return@launch
                if (granted) {
                    useShizuku.set(false)
                    useRootControl.set(true)
                } else {
                    denied = true
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (isCurrent(request)) denied = true
            } finally {
                asking = false
            }
        }
    }
}
