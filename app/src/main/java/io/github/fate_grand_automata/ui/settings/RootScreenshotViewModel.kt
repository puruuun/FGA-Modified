package io.github.fate_grand_automata.ui.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.fate_grand_automata.prefs.core.Pref
import io.github.fate_grand_automata.root.SuperUser
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class RootScreenshotViewModel(private val requestRoot: () -> Unit = { SuperUser().close() }) : ViewModel() {
    var asking by mutableStateOf(false)
        private set
    var denied by mutableStateOf(false)
        private set

    fun setEnabled(pref: Pref<Boolean>, enabled: Boolean) {
        if (asking) return
        denied = false
        if (!enabled) {
            pref.set(false)
            return
        }

        asking = true
        viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { requestRoot() }
                pref.set(true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                denied = true
            } finally {
                asking = false
            }
        }
    }
}
