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
import io.github.fate_grand_automata.shizuku.ActivePrivilegedConnection
import io.github.fate_grand_automata.shizuku.IShizukuService
import io.github.fate_grand_automata.shizuku.PrivilegedServiceConnection
import io.github.fate_grand_automata.shizuku.ShizukuGestures
import io.github.fate_grand_automata.shizuku.ShizukuScreenMirror
import io.github.fate_grand_automata.shizuku.ShizukuScreencapSource
import io.github.fate_grand_automata.ui.settings.RootControlViewModel
import io.github.fate_grand_automata.util.KnownException
import io.github.lib_automata.Size
import io.github.lib_automata.Waiter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.EOFException
import javax.inject.Provider
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertSame
import kotlin.test.assertTrue
import kotlin.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
@OptIn(ExperimentalCoroutinesApi::class)
class RootControlSelectionTest {
    private val context: Application get() = ApplicationProvider.getApplicationContext()

    private fun prefs(): Pair<PrefsCore, PreferencesImpl> {
        val main = context.getSharedPreferences("root_control_selection_prefs", Context.MODE_PRIVATE)
        main.edit().clear().commit()
        val core = PrefsCore(PrefMaker(main), context)
        return core to PreferencesImpl(core, CompletedRunsHolder())
    }

    private val noWait = object : Waiter {
        override fun invoke(duration: Duration, applyMultiplier: Boolean) = Unit
    }

    private class FakePrivilegedConnection(
        private val reason: KnownException.Reason,
        private val throwOnCall: Boolean = false,
    ) : PrivilegedServiceConnection {
        var disconnects = 0
        var requests = 0

        override fun connect() {
            requests++
        }
        override fun connectedOrNull(): IShizukuService? = null
        override fun service(): IShizukuService {
            requests++
            throw KnownException(reason)
        }

        override fun <T> call(block: (IShizukuService) -> T): T {
            requests++
            if (throwOnCall) throw EOFException("eof")
            throw KnownException(reason)
        }

        override fun disconnect() {
            disconnects++
        }

        override fun unavailableReason(): KnownException.Reason = reason
    }

    @Test
    fun rootControlIsOffByDefaultAndRoutesCaptureGesturesAndProjectionWhenOn() {
        val (core, prefs) = prefs()

        assertFalse(core.useRootControl.get())
        assertFalse(prefs.useRootControl)

        core.useRootControl.set(true)
        assertEquals(CaptureSource.RootControl, captureSource(prefs))
        assertFalse(prefs.wantsMediaProjectionToken)

        val accessibility = AccessibilityGestures(prefs.gestures, noWait)
        val rootConnection = FakePrivilegedConnection(KnownException.Reason.RootServiceUnavailable)
        val shizukuGestures = ShizukuGestures(prefs.gestures, noWait, rootConnection)
        val chosen = ScriptsModule.provideGestures(
            core,
            Provider { accessibility },
            Provider { shizukuGestures },
        )
        assertSame(shizukuGestures, chosen)
    }

    @Test
    fun activeConnectionDispatchesByPreferenceAndDisconnectsBothBackends() {
        val (core, _) = prefs()
        val shizuku = FakePrivilegedConnection(KnownException.Reason.ShizukuNotRunning)
        val root = FakePrivilegedConnection(KnownException.Reason.RootServiceConnectionLost)
        val active = ActivePrivilegedConnection(core, shizuku, root)

        core.useRootControl.set(false)
        core.useShizuku.set(true)
        assertEquals(KnownException.Reason.ShizukuNotRunning, active.unavailableReason())

        core.useShizuku.set(false)
        core.useRootControl.set(true)
        assertEquals(KnownException.Reason.RootServiceConnectionLost, active.unavailableReason())

        active.disconnect()
        assertEquals(1, shizuku.disconnects)
        assertEquals(1, root.disconnects)
    }

    @Test
    fun serverDetectionPreservesRootFailureInsteadOfReportingAnUnknownGame() {
        for (reason in listOf(
            KnownException.Reason.RootServiceUnavailable,
            KnownException.Reason.RootServiceConnectionLost,
        )) {
            val connection = FakePrivilegedConnection(reason)
            val error = assertFailsWith<KnownException> { connection.foregroundPackageOrNull() }
            assertSame(reason, error.reason)
        }
        val shizuku = FakePrivilegedConnection(KnownException.Reason.ShizukuNotRunning)
        assertEquals(null, shizuku.foregroundPackageOrNull())
    }

    @Test
    fun disablingBothModesDoesNotFallBackToShizuku() {
        val (core, _) = prefs()
        val shizuku = FakePrivilegedConnection(KnownException.Reason.ShizukuNotRunning)
        val root = FakePrivilegedConnection(KnownException.Reason.RootServiceConnectionLost)
        val active = ActivePrivilegedConnection(core, shizuku, root)

        core.useRootControl.set(true)
        active.connect()
        core.useRootControl.set(false)
        core.useShizuku.set(false)
        assertEquals(KnownException.Reason.ScreenCaptureStopped, active.unavailableReason())
        active.connect()
        assertFailsWith<KnownException> { active.service() }
        assertFailsWith<KnownException> { active.call { it.foregroundPackage() } }
        assertEquals(1, root.requests)
        assertEquals(0, shizuku.requests)

        core.useShizuku.set(true)
        active.connect()
        assertEquals(1, shizuku.requests)
    }

    @Test
    fun aNewSelectionSupersedesAnOlderGrantEvenWhenTheSwitchReturnsToItsInitialState() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val (core, _) = prefs()
            core.useShizuku.set(true)
            val vm = RootControlViewModel({ true }, dispatcher)
            val old = vm.beginSelection()
            vm.setEnabled(core.useRootControl, core.useShizuku, true)
            assertFalse(vm.isCurrent(old))
            vm.beginSelection()
            core.useShizuku.set(false)
            vm.beginSelection()
            core.useShizuku.set(true)
            advanceUntilIdle()
            assertTrue(core.useShizuku.get())
            assertFalse(core.useRootControl.get())
            assertFalse(vm.asking)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun aLateRootGrantCannotUndoANewerShizukuSelection() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val (core, _) = prefs()
            val vm = RootControlViewModel({
                core.useShizuku.set(true)
                true
            }, dispatcher)
            vm.setEnabled(core.useRootControl, core.useShizuku, true)
            advanceUntilIdle()
            assertTrue(core.useShizuku.get())
            assertFalse(core.useRootControl.get())
            assertFalse(vm.asking)
            assertFalse(vm.denied)
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun rootControlViewModelTurnsShizukuOffOnGrantAndPreservesItOnDeny() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        Dispatchers.setMain(dispatcher)
        try {
            val (core, _) = prefs()
            core.useShizuku.set(true)

            val deniedVm = RootControlViewModel({ false }, dispatcher)
            deniedVm.setEnabled(core.useRootControl, core.useShizuku, true)
            advanceUntilIdle()
            assertTrue(deniedVm.denied)
            assertFalse(core.useRootControl.get())
            assertTrue(core.useShizuku.get())

            val grantedVm = RootControlViewModel({ true }, dispatcher)
            grantedVm.setEnabled(core.useRootControl, core.useShizuku, true)
            advanceUntilIdle()
            assertFalse(grantedVm.denied)
            assertTrue(core.useRootControl.get())
            assertFalse(core.useShizuku.get())

            grantedVm.setEnabled(core.useRootControl, core.useShizuku, false)
            assertFalse(core.useRootControl.get())
        } finally {
            Dispatchers.resetMain()
        }
    }

    @Test
    fun screencapSourceAndMirrorUseConnectionUnavailableReason() {
        val connection = FakePrivilegedConnection(
            reason = KnownException.Reason.RootServiceUnavailable,
            throwOnCall = true,
        )
        val source = ShizukuScreencapSource(connection)

        val ex = assertFailsWith<KnownException> { source.capture {} }
        assertEquals(KnownException.Reason.RootServiceUnavailable, ex.reason)

        val stub = object : IShizukuService.Stub() {
            override fun destroy() = Unit
            override fun injectTouch(action: Int, x: Float, y: Float, downTime: Long): Boolean = true
            override fun injectMultiTouch(
                action: Int,
                pointerCount: Int,
                pointerIds: IntArray,
                xs: FloatArray,
                ys: FloatArray,
                downTime: Long,
            ): Boolean = true
            override fun foregroundPackage(): String? = null
            override fun screencap(output: android.os.ParcelFileDescriptor) = output.close()
            override fun startMirror(surface: android.view.Surface, width: Int, height: Int): Int = 1
            override fun stopMirror(id: Int) = Unit
        }
        val mirror = ShizukuScreenMirror(stub, Size(1280, 720), connection::unavailableReason)
        assertEquals(KnownException.Reason.RootServiceUnavailable, mirror.stoppedReason)
    }
}
