package io.github.fate_grand_automata.ui.main

import android.os.Looper
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.ui.FGATheme
import io.github.fate_grand_automata.ui.screenshotRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "en-w360dp-h800dp-hdpi")
class ControlStatusTest {
    private val compose = createComposeRule()

    @get:Rule val rules = screenshotRules(compose)
    private val chip get() = compose.onNodeWithTag("accessibilityStatus")

    @Test fun sixLabelsAndTapRulesFollowControlPriority() {
        val expected = listOf(
            Triple(
                controlMode(false, false),
                R.string.accessibility_status_enabled,
                R.string.accessibility_status_disabled,
            ),
            Triple(
                controlMode(true, false),
                R.string.control_status_shizuku,
                R.string.control_status_shizuku_unavailable,
            ),
            Triple(controlMode(false, true), R.string.control_status_root, R.string.control_status_root_denied),
        )
        assertEquals(ControlMode.Root, controlMode(true, true))
        for ((mode, available, unavailable) in expected) {
            val ready = ControlStatus(mode, true)
            val error = ControlStatus(mode, false)
            assertEquals(available, ready.label)
            assertEquals(unavailable, error.label)
            assertFalse(ready.clickable(true))
            assertEquals(mode == ControlMode.Accessibility, ready.clickable(false))
            assertTrue(error.clickable(true))
            assertTrue(error.clickable(false))
        }
    }

    @Test fun binderChangesAndRetriesUpdateOnlyTheSelectedMode() {
        var mode by mutableStateOf(ControlMode.Shizuku)
        var retry by mutableIntStateOf(0)
        var notify: (() -> Unit)? = null
        var ready = false
        compose.setContent {
            val status = rememberControlStatus(
                mode,
                true,
                retry,
                rootEnabled = { error("unexpected root query") },
                checkShizuku = { ready },
                observeBinder = { callback ->
                    notify = callback
                    val remove: () -> Unit = { notify = null }
                    remove
                },
            )
            FGATheme { MainBuildStatusRow(status, false, {}, { retry++ }) }
        }
        chip.assertTextEquals("Shizuku mode: Unavailable")
        ready = true
        chip.performClick()
        chip.assertTextEquals("Shizuku mode").assertIsNotEnabled()
        compose.runOnIdle {
            ready = false
            checkNotNull(notify)()
        }
        chip.assertTextEquals("Shizuku mode: Unavailable")
        compose.runOnIdle {
            ready = true
            checkNotNull(notify)()
        }
        chip.assertTextEquals("Shizuku mode")
        compose.runOnIdle { mode = ControlMode.Accessibility }
        chip.assertTextEquals("Accessibility service: Enabled")
        assertNull(notify)
    }

    @Test fun resumeRefreshesBothModesAndRootRetryUsesIoOnlyWhileEnabled() {
        val owner = object : LifecycleOwner {
            override val lifecycle = LifecycleRegistry(this)
            fun resume() {
                lifecycle.currentState = Lifecycle.State.STARTED
                lifecycle.currentState = Lifecycle.State.RESUMED
            }
        }
        var mode by mutableStateOf(ControlMode.Shizuku)
        var retry by mutableIntStateOf(0)
        var granted = false
        val checks = AtomicInteger()
        val probes = AtomicInteger()
        var shown by mutableStateOf<ControlStatus?>(null)
        compose.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                val status = rememberControlStatus(
                    mode,
                    true,
                    retry,
                    rootEnabled = { checks.incrementAndGet() > 1 },
                    checkRoot = {
                        assertFalse(Looper.getMainLooper().thread === Thread.currentThread())
                        probes.incrementAndGet()
                        if (!granted) throw SecurityException()
                        true
                    },
                    checkShizuku = { granted },
                    observeBinder = { {} },
                )
                androidx.compose.runtime.SideEffect { shown = status }
                FGATheme { MainBuildStatusRow(status, false, {}, { retry++ }) }
            }
        }
        compose.runOnIdle { owner.resume() }
        chip.assertTextEquals("Shizuku mode: Unavailable")
        compose.runOnIdle {
            granted = true
            owner.resume()
        }
        chip.assertTextEquals("Shizuku mode")
        compose.runOnIdle { mode = ControlMode.Root }
        chip.assertTextEquals("Root mode: No permission")
        compose.waitUntil(5000) { checks.get() == 1 || probes.get() > 0 }
        assertEquals(0, probes.get())
        compose.runOnIdle {
            granted = false
            owner.resume()
        }
        compose.waitUntil(5000) {
            compose.waitForIdle()
            probes.get() >= 1
        }
        assertEquals(1, probes.get())
        chip.assertTextEquals("Root mode: No permission")
        compose.runOnIdle { granted = true }
        chip.performClick()
        compose.waitUntil(5000) {
            compose.waitForIdle()
            shown?.ready == true
        }
        chip.assertTextEquals("Root mode").assertIsNotEnabled()
        compose.runOnIdle {
            granted = false
            owner.resume()
        }
        compose.waitUntil(5000) {
            compose.waitForIdle()
            shown?.ready == false
        }
        chip.assertTextEquals("Root mode: No permission")
        assertEquals(3, probes.get())
    }

    @Test fun lateRootResultCannotChangeShizukuStatus() {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val finished = CountDownLatch(1)
        var mode by mutableStateOf(ControlMode.Root)
        compose.setContent {
            val status = rememberControlStatus(
                mode,
                false,
                0,
                rootEnabled = { true },
                checkRoot = {
                    started.countDown()
                    release.await(5, TimeUnit.SECONDS)
                    finished.countDown()
                    true
                },
                checkShizuku = { false },
                observeBinder = { {} },
            )
            FGATheme { MainBuildStatusRow(status, false, {}, {}) }
        }
        try {
            compose.waitUntil(5000) { started.count == 0L }
            compose.runOnIdle { mode = ControlMode.Shizuku }
            chip.assertTextEquals("Shizuku mode: Unavailable")
        } finally {
            release.countDown()
        }
        compose.waitUntil(5000) { finished.count == 0L }
        chip.assertTextEquals("Shizuku mode: Unavailable")
    }
}
