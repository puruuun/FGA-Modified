package io.github.fate_grand_automata.runner

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.accessibility.AccessibilityGestures
import io.github.fate_grand_automata.di.script.ScriptsModule
import io.github.fate_grand_automata.prefs.PreferencesImpl
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.scripts.prefs.wantsMediaProjectionToken
import io.github.fate_grand_automata.shizuku.ShizukuConnection
import io.github.fate_grand_automata.shizuku.ShizukuGestures
import io.github.lib_automata.Waiter
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class ShizukuOffSelectionTest {
    private fun prefs(): Pair<PrefsCore, PreferencesImpl> {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val main = context.getSharedPreferences("shizuku_off_selection_prefs", Context.MODE_PRIVATE)
        main.edit().clear().commit()
        val core = PrefsCore(PrefMaker(main), context)
        return core to PreferencesImpl(core, CompletedRunsHolder())
    }

    private val noWait = object : Waiter {
        override fun invoke(duration: Duration, applyMultiplier: Boolean) = Unit
    }

    private fun gestures(core: PrefsCore, prefs: PreferencesImpl): Pair<Boolean, Boolean> {
        val accessibility = AccessibilityGestures(prefs.gestures, noWait)
        var shizukuCreated = false
        val chosen = ScriptsModule.provideGestures(
            core,
            Provider { accessibility },
            Provider {
                shizukuCreated = true
                ShizukuGestures(prefs.gestures, noWait, ShizukuConnection(ApplicationProvider.getApplicationContext()))
            },
        )
        return (chosen === accessibility) to shizukuCreated
    }

    @Test
    fun `the Shizuku switch is off by default`() {
        val (core, prefs) = prefs()

        assertFalse(core.useShizuku.get())
        assertFalse(prefs.useShizuku)
    }

    @Test
    fun `with the Shizuku switch off the default capture setting still uses MediaProjection`() {
        val (_, prefs) = prefs()

        assertEquals(CaptureSource.MediaProjection, captureSource(prefs))
        assertTrue(prefs.wantsMediaProjectionToken)
    }

    @Test
    fun `with the Shizuku switch off the root setting still uses root screenshots`() {
        val (core, prefs) = prefs()
        core.useRootForScreenshots.set(true)

        assertEquals(CaptureSource.Root, captureSource(prefs))
        assertFalse(prefs.wantsMediaProjectionToken)
    }

    @Test
    fun `with the Shizuku switch off gestures still use the accessibility service for both capture settings`() {
        for (root in listOf(false, true)) {
            val (core, prefs) = prefs()
            core.useRootForScreenshots.set(root)

            val (accessibilityChosen, shizukuCreated) = gestures(core, prefs)

            assertTrue(accessibilityChosen)
            assertFalse(shizukuCreated)
        }
    }

    @Test
    fun `with the Shizuku switch on capture and gestures go through Shizuku`() {
        val (core, prefs) = prefs()
        core.useShizuku.set(true)
        core.useRootForScreenshots.set(true)

        assertEquals(CaptureSource.Shizuku, captureSource(prefs))
        assertFalse(prefs.wantsMediaProjectionToken)
        val (accessibilityChosen, shizukuCreated) = gestures(core, prefs)
        assertFalse(accessibilityChosen)
        assertTrue(shizukuCreated)
    }
}
