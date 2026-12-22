package io.github.fate_grand_automata.update

import android.app.Activity
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.util.AutomataApplication
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class UpdateAppWiringTest {
    @Test fun theAppCountsEveryStartedActivityForUpdates() {
        val app = ApplicationProvider.getApplicationContext<Application>() as AutomataApplication
        val coordinator = app.updateCoordinator
        assertFalse(coordinator.anyActivityStarted())
        val screen = Robolectric.buildActivity(Activity::class.java).create().start()
        assertTrue(coordinator.anyActivityStarted())
        screen.stop()
        assertFalse(coordinator.anyActivityStarted())
    }
}
