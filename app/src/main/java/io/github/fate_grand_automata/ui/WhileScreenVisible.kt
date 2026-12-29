package io.github.fate_grand_automata.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.currentStateAsState

@Composable
internal fun WhileScreenVisible(content: @Composable () -> Unit) {
    val state by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val holder = rememberSaveableStateHolder()
    if (state.isAtLeast(Lifecycle.State.STARTED)) {
        holder.SaveableStateProvider("screen", content)
    }
}
