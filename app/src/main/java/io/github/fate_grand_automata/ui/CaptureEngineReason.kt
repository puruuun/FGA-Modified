package io.github.fate_grand_automata.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.capture.CaptureEngineUnavailable

// #952
@Composable
fun captureEngineReason(engine: CaptureEngineUnavailable): String = when (engine) {
    CaptureEngineUnavailable.NotPackaged -> stringResource(R.string.capture_engine_not_packaged)

    is CaptureEngineUnavailable.LoadFailed -> stringResource(R.string.capture_engine_load_failed, engine.message)

    is CaptureEngineUnavailable.Stopped -> engine.call?.let { stringResource(R.string.capture_engine_stopped, it) }
        ?: stringResource(R.string.capture_engine_stopped_unknown)
}

@Composable
fun capturedStateUnavailable(engine: CaptureEngineUnavailable): String =
    stringResource(R.string.capture_state_engine_unavailable) + "\n" + captureEngineReason(engine)
