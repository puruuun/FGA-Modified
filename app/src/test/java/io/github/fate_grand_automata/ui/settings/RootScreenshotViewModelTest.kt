package io.github.fate_grand_automata.ui.settings

import androidx.lifecycle.viewModelScope
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.util.AutomataApplication
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.job
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class RootScreenshotViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val pref get() =
        ApplicationProvider.getApplicationContext<AutomataApplication>().prefsCore.useRootForScreenshots

    @Before fun setUp() {
        Dispatchers.setMain(dispatcher)
        pref.set(false)
    }

    @After fun tearDown() {
        pref.resetToDefault()
        Dispatchers.resetMain()
    }

    @Test fun waitsOffMainForOneGrantAndDisablesWithoutPrompting() = runTest(dispatcher) {
        val main = Thread.currentThread()
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        var worker: Thread? = null
        val calls = AtomicInteger()
        val vm = RootScreenshotViewModel {
            calls.incrementAndGet()
            worker = Thread.currentThread()
            entered.countDown()
            if (worker !== main) check(release.await(10, TimeUnit.SECONDS))
        }
        try {
            vm.setEnabled(pref, true)
            testScheduler.runCurrent()
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            assertNotSame(main, worker)
            assertTrue(vm.asking)
            assertFalse(pref.get())
            vm.setEnabled(pref, true)
        } finally {
            release.countDown()
        }
        vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
        assertEquals(1, calls.get())
        assertTrue(pref.get())
        assertFalse(vm.asking)
        assertFalse(vm.denied)
        vm.setEnabled(pref, false)
        assertFalse(pref.get())
        assertEquals(1, calls.get())
    }

    @Test fun denialLeavesTheSwitchOffAndAllowsRetry() = runTest(dispatcher) {
        var denied = true
        val vm = RootScreenshotViewModel { if (denied) throw IOException("denied") }
        vm.setEnabled(pref, true)
        vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
        assertFalse(pref.get())
        assertTrue(vm.denied)
        assertFalse(vm.asking)
        denied = false
        vm.setEnabled(pref, true)
        vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
        assertTrue(pref.get())
        assertFalse(vm.denied)
    }

    @Test fun aLateGrantAfterCancellationDoesNotChangeThePreference() = runTest(dispatcher) {
        lateinit var vm: RootScreenshotViewModel
        vm = RootScreenshotViewModel { vm.viewModelScope.cancel() }
        vm.setEnabled(pref, true)
        vm.viewModelScope.coroutineContext.job.children.toList().joinAll()
        assertFalse(pref.get())
        assertFalse(vm.asking)
        assertFalse(vm.denied)
    }
}
