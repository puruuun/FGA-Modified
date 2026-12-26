package io.github.fate_grand_automata.ui.main

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.root.openRootControlShell
import io.github.fate_grand_automata.shizuku.isShizukuReady
import io.github.fate_grand_automata.ui.OnResume
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import rikka.shizuku.Shizuku

internal enum class ControlMode(@StringRes val available: Int, @StringRes val unavailable: Int) {
    Accessibility(R.string.accessibility_status_enabled, R.string.accessibility_status_disabled),
    Shizuku(R.string.control_status_shizuku, R.string.control_status_shizuku_unavailable),
    Root(R.string.control_status_root, R.string.control_status_root_denied),
}

internal fun controlMode(useShizuku: Boolean, useRootControl: Boolean) = when {
    useRootControl -> ControlMode.Root
    useShizuku -> ControlMode.Shizuku
    else -> ControlMode.Accessibility
}

internal data class ControlStatus(val mode: ControlMode, val ready: Boolean) {
    val label get() = if (ready) mode.available else mode.unavailable

    fun clickable(overlayStarted: Boolean) = !ready || (mode == ControlMode.Accessibility && !overlayStarted)
}

private fun observeShizuku(refresh: () -> Unit): () -> Unit {
    val received = Shizuku.OnBinderReceivedListener { refresh() }
    val dead = Shizuku.OnBinderDeadListener { refresh() }
    Shizuku.addBinderReceivedListener(received)
    Shizuku.addBinderDeadListener(dead)
    return {
        Shizuku.removeBinderReceivedListener(received)
        Shizuku.removeBinderDeadListener(dead)
    }
}

@Composable
internal fun rememberControlStatus(
    mode: ControlMode,
    accessibilityStarted: Boolean,
    retry: Int,
    rootEnabled: () -> Boolean,
    checkRoot: () -> Boolean = { openRootControlShell() },
    checkShizuku: () -> Boolean = ::isShizukuReady,
    observeBinder: (() -> Unit) -> (() -> Unit) = ::observeShizuku,
): ControlStatus {
    if (mode == ControlMode.Accessibility) return ControlStatus(mode, accessibilityStarted)
    return key(mode) {
        var ready by remember { mutableStateOf(false) }
        var refresh by remember { mutableIntStateOf(0) }
        OnResume { refresh++ }
        if (mode == ControlMode.Shizuku) {
            DisposableEffect(Unit) {
                val remove = observeBinder { refresh++ }
                onDispose { remove() }
            }
        }
        val request = refresh
        LaunchedEffect(request, retry) {
            if (request == 0) return@LaunchedEffect
            ready = try {
                if (mode == ControlMode.Root) {
                    withContext(Dispatchers.IO) { rootEnabled() && checkRoot() }
                } else {
                    checkShizuku()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                false
            }
        }
        ControlStatus(mode, ready)
    }
}
