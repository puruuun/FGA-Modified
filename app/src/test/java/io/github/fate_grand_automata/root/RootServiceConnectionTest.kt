package io.github.fate_grand_automata.root

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.IBinder
import android.os.ParcelFileDescriptor
import android.os.RemoteException
import android.view.MotionEvent
import android.view.Surface
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.PreferencesImpl
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.shizuku.IShizukuService
import io.github.fate_grand_automata.shizuku.PrivilegedServiceConnection
import io.github.fate_grand_automata.shizuku.ShizukuGestures
import io.github.fate_grand_automata.shizuku.ShizukuScreenshotService
import io.github.fate_grand_automata.util.KnownException
import io.github.fate_grand_automata.util.StorageProvider
import io.github.lib_automata.ColorManager
import io.github.lib_automata.Location
import io.github.lib_automata.Size
import io.github.lib_automata.Waiter
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class RootServiceConnectionTest {
    private val context: Context get() = ApplicationProvider.getApplicationContext()

    private class FakeRootStub(
        private val alive: Boolean = true,
        private val packageName: String? = "com.netmarble.fgokr",
        private val onForeground: () -> Unit = {},
        private val onTouch: (Int) -> Unit = {},
        private val onMultiTouch: (Int, Int) -> Boolean = { _, _ -> true },
    ) : IShizukuService.Stub() {
        override fun asBinder(): IBinder = this
        override fun pingBinder(): Boolean = alive
        override fun destroy() = Unit
        override fun injectTouch(action: Int, x: Float, y: Float, downTime: Long): Boolean {
            onTouch(action)
            return true
        }
        override fun injectMultiTouch(
            action: Int,
            pointerCount: Int,
            pointerIds: IntArray,
            xs: FloatArray,
            ys: FloatArray,
            downTime: Long,
        ) = onMultiTouch(action, pointerCount)
        override fun foregroundPackage(): String? {
            onForeground()
            return packageName
        }

        override fun screencap(output: ParcelFileDescriptor) {
            output.close()
        }

        override fun startMirror(surface: Surface, width: Int, height: Int): Int = 1
        override fun stopMirror(id: Int) = Unit
    }

    private fun connection(
        isRootShell: () -> Boolean = { true },
        bindService: (Intent, ServiceConnection) -> Unit,
        unbindService: (ServiceConnection) -> Unit = {},
        runAsync: (Runnable) -> Unit = { it.run() },
        timeoutMs: Long = 500L,
    ) = RootServiceConnection(
        context = context,
        isRootShell = isRootShell,
        bindService = bindService,
        unbindService = unbindService,
        runOnMain = { it.run() },
        runAsync = runAsync,
        timeoutMs = timeoutMs,
    )

    @Test
    fun connectsOnMainAndDispatchesCalls() {
        val bindCalls = AtomicInteger(0)
        val unbindCalls = AtomicInteger(0)
        val stub = FakeRootStub(packageName = "com.aniplex.fategrandorder")
        val conn = connection(
            bindService = { intent, serviceConnection ->
                bindCalls.incrementAndGet()
                assertEquals(PrivilegedRootService::class.java.name, intent.component?.className)
                serviceConnection.onServiceConnected(
                    ComponentName(context, PrivilegedRootService::class.java),
                    stub,
                )
            },
            unbindService = { unbindCalls.incrementAndGet() },
        )

        assertEquals("com.aniplex.fategrandorder", conn.call { it.foregroundPackage() })
        assertNotNull(conn.connectedOrNull())
        assertEquals(1, bindCalls.get())

        conn.disconnect()
        assertNull(conn.connectedOrNull())
        assertEquals(1, unbindCalls.get())
    }

    @Test
    fun rootDeniedFailsImmediatelyWithUnavailableReasonWithoutBinding() {
        val bindCalls = AtomicInteger(0)
        val conn = connection(
            isRootShell = { false },
            bindService = { _, _ -> bindCalls.incrementAndGet() },
            timeoutMs = 5_000L,
        )

        val startMs = System.nanoTime()
        val ex = assertFailsWith<KnownException> { conn.service() }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startMs)

        assertEquals(KnownException.Reason.RootServiceUnavailable, ex.reason)
        assertEquals(KnownException.Reason.RootServiceUnavailable, conn.unavailableReason())
        assertEquals(0, bindCalls.get())
        assertTrue(elapsedMs < 2_000L, "took ${elapsedMs}ms")
    }

    @Test
    fun disconnectBeforeAsyncRootCheckCancelsPendingBind() {
        val entered = CountDownLatch(1)
        val release = CountDownLatch(1)
        val done = CountDownLatch(1)
        val bindCalls = AtomicInteger(0)
        val executor = Executors.newSingleThreadExecutor()

        try {
            val conn = connection(
                isRootShell = {
                    entered.countDown()
                    release.await(2, TimeUnit.SECONDS)
                    true
                },
                bindService = { _, _ -> bindCalls.incrementAndGet() },
                runAsync = { task ->
                    executor.execute {
                        task.run()
                        done.countDown()
                    }
                },
            )

            conn.connect()
            assertTrue(entered.await(2, TimeUnit.SECONDS))
            conn.disconnect()
            release.countDown()
            assertTrue(done.await(2, TimeUnit.SECONDS))

            assertEquals(0, bindCalls.get())
            assertNull(conn.connectedOrNull())
        } finally {
            executor.shutdownNow()
        }
    }

    @Test
    fun staleOnServiceConnectedAfterDisconnectIsUnboundImmediately() {
        var captured: ServiceConnection? = null
        val unbound = mutableListOf<ServiceConnection>()
        val conn = connection(
            bindService = { _, sc -> captured = sc },
            unbindService = { unbound += it },
        )

        conn.connect()
        val first = assertNotNull(captured)
        conn.disconnect()
        assertEquals(1, unbound.size)

        first.onServiceConnected(
            ComponentName(context, PrivilegedRootService::class.java),
            FakeRootStub(),
        )

        assertNull(conn.connectedOrNull())
        assertEquals(2, unbound.size)
        assertEquals(first, unbound[1])
    }

    @Test
    fun deadBinderResetsAndThrowsConnectionLostWithoutWaitingTimeout() {
        val unbound = AtomicInteger(0)
        val conn = connection(
            bindService = { _, sc ->
                sc.onServiceConnected(
                    ComponentName(context, PrivilegedRootService::class.java),
                    FakeRootStub(alive = false),
                )
            },
            unbindService = { unbound.incrementAndGet() },
            timeoutMs = 5_000L,
        )

        val startMs = System.nanoTime()
        val ex = assertFailsWith<KnownException> { conn.service() }
        val elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startMs)

        assertEquals(KnownException.Reason.RootServiceConnectionLost, ex.reason)
        assertEquals(1, unbound.get())
        assertNull(conn.connectedOrNull())
        assertTrue(elapsedMs < 2_000L, "took ${elapsedMs}ms")
    }

    @Test
    fun remoteExceptionDisconnectsAndThrowsConnectionLost() {
        val unbound = AtomicInteger(0)
        val stub = FakeRootStub(onForeground = { throw RemoteException("dead") })
        val conn = connection(
            bindService = { _, sc ->
                sc.onServiceConnected(
                    ComponentName(context, PrivilegedRootService::class.java),
                    stub,
                )
            },
            unbindService = { unbound.incrementAndGet() },
        )

        val ex = assertFailsWith<KnownException> { conn.call { it.foregroundPackage() } }

        assertEquals(KnownException.Reason.RootServiceConnectionLost, ex.reason)
        assertEquals(1, unbound.get())
        assertNull(conn.connectedOrNull())
    }

    @Test
    fun delayedScreenshotAfterCloseCannotStartAnotherRootRequest() {
        var requests = 0
        val conn = connection(
            isRootShell = { ++requests == 1 },
            bindService = { _, sc -> sc.onServiceConnected(null, FakeRootStub()) },
        )
        val prefs =
            PrefsCore(PrefMaker(context.getSharedPreferences("delayed-screenshot", Context.MODE_PRIVATE)), context)
        var recordingLookups = 0
        val monitored = object : PrivilegedServiceConnection by conn {
            override fun connectedOrNull(): IShizukuService? {
                recordingLookups++
                return conn.connectedOrNull()
            }
        }
        val capture = ShizukuScreenshotService(
            context,
            StorageProvider(prefs, context),
            monitored,
            ColorManager(),
            Size(1280, 720),
        ) { error("Unexpected screencap fallback") }
        capture.close()
        conn.disconnect()
        assertFailsWith<KnownException> { capture.takeScreenshot() }
        assertEquals(1, requests)
        assertFailsWith<KnownException> { capture.startRecording() }
        assertEquals(0, recordingLookups)
    }

    private fun gestures(conn: PrivilegedServiceConnection): ShizukuGestures {
        val prefs = PrefsCore(PrefMaker(context.getSharedPreferences("single-touch", Context.MODE_PRIVATE)), context)
        val gestures = PreferencesImpl(prefs, CompletedRunsHolder()).gestures
        val waiter = object : Waiter {
            override fun invoke(duration: Duration, applyMultiplier: Boolean) = Unit
        }
        return ShizukuGestures(gestures, waiter, conn)
    }

    @Test
    fun repeatedTapsUseOneConnectionAndFinishEachTouch() {
        val events = mutableListOf<Int>()
        var binds = 0
        val conn = connection(
            bindService = { _, sc ->
                binds++
                sc.onServiceConnected(null, FakeRootStub(onTouch = { events += it }))
            },
        )
        val input = gestures(conn)
        val point = Location(120, 300)
        input.click(point, 0)
        assertEquals(0, binds)
        input.click(point, 2)
        assertEquals(
            listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP, MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP),
            events,
        )
        assertEquals(1, binds)
    }

    @Test
    fun singleTouchCannotResumeOnAnotherBindingAfterStop() {
        val start = Location(120, 300)
        val end = Location(240, 500)
        val requests = listOf<(ShizukuGestures) -> Unit>(
            { it.click(start, 2) },
            { it.swipe(start, end) },
            { it.scroll(start, end) },
        )
        for (request in requests) {
            val actions = mutableListOf<Int>()
            var binds = 0
            lateinit var conn: RootServiceConnection
            conn = connection(
                bindService = { _, sc ->
                    binds++
                    val binder = FakeRootStub(onTouch = { action ->
                        actions += action
                        if (action == MotionEvent.ACTION_DOWN) conn.disconnect()
                    })
                    sc.onServiceConnected(null, binder)
                },
            )
            val input = gestures(conn)
            val failure = assertFailsWith<KnownException> { request(input) }
            assertEquals(KnownException.Reason.RootServiceConnectionLost, failure.reason)
            assertEquals(1, binds)
            assertEquals(listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_CANCEL), actions)
            assertNull(conn.connectedOrNull())
        }
    }

    @Test
    fun aPinchCannotContinueOrRebindAfterTheServiceStops() {
        val actions = mutableListOf<Pair<Int, Int>>()
        var binds = 0
        lateinit var conn: RootServiceConnection
        conn = connection(
            bindService = { _, sc ->
                binds++
                val binder = FakeRootStub(onMultiTouch = { action, count ->
                    actions += action to count
                    if (action == MotionEvent.ACTION_DOWN) conn.disconnect()
                    true
                })
                sc.onServiceConnected(null, binder)
            },
        )

        val input = gestures(conn)
        fun pinch(duration: Long) =
            input.pinch(Location(100, 10), Location(150, 10), Location(300, 10), Location(250, 10), duration)
        assertFalse(pinch(0))
        assertEquals(0, binds)
        assertFalse(pinch(1))
        assertEquals(listOf(MotionEvent.ACTION_DOWN to 1, MotionEvent.ACTION_CANCEL to 1), actions)
        assertEquals(1, binds)
        assertNull(conn.connectedOrNull())
    }

    @Test
    fun aPendingCallCannotRunOnAReplacementConnection() {
        lateinit var conn: RootServiceConnection
        var attempts = 0
        var calls = 0
        val replacement = FakeRootStub(onForeground = { calls++ })
        conn = connection(
            bindService = { _, sc ->
                if (++attempts == 1) {
                    conn.disconnect()
                    conn.connect()
                } else {
                    sc.onServiceConnected(null, replacement)
                }
            },
        )

        val ex = assertFailsWith<KnownException> { conn.call { it.foregroundPackage() } }
        assertEquals(KnownException.Reason.RootServiceConnectionLost, ex.reason)
        assertEquals(0, calls)
        assertEquals("com.netmarble.fgokr", conn.call { it.foregroundPackage() })
        assertEquals(1, calls)
    }

    @Test
    fun aLateFailureCannotDisconnectTheReplacement() {
        lateinit var conn: RootServiceConnection
        val replacement = FakeRootStub(packageName = "com.aniplex.fategrandorder")
        val original = FakeRootStub(onForeground = {
            conn.disconnect()
            conn.connect()
            throw RemoteException("old binder")
        })
        var attempts = 0
        conn = connection(
            bindService = { _, sc -> sc.onServiceConnected(null, if (++attempts == 1) original else replacement) },
        )
        val ex = assertFailsWith<KnownException> { conn.call { it.foregroundPackage() } }
        assertEquals(KnownException.Reason.RootServiceConnectionLost, ex.reason)
        assertEquals(replacement, conn.connectedOrNull())
        assertEquals("com.aniplex.fategrandorder", conn.call { it.foregroundPackage() })
        assertEquals(2, attempts)
    }

    @Test
    fun aDisconnectedBindingCannotBecomeActiveAgainFromALateCallback() {
        lateinit var binding: ServiceConnection
        val conn = connection(bindService = { _, sc -> binding = sc })
        conn.connect()
        binding.onServiceConnected(null, FakeRootStub())
        binding.onServiceDisconnected(null)
        binding.onServiceConnected(null, FakeRootStub())

        assertNull(conn.connectedOrNull())
        conn.connect()
        binding.onServiceConnected(null, FakeRootStub())
        assertEquals("com.netmarble.fgokr", conn.call { it.foregroundPackage() })
    }

    @Test
    fun timeoutDisconnectsAndSubsequentConnectCanRetry() {
        val bindCalls = AtomicInteger(0)
        val unbound = AtomicInteger(0)
        val stub = FakeRootStub(packageName = "com.netmarble.fgokr")
        val conn = connection(
            bindService = { _, sc ->
                if (bindCalls.incrementAndGet() == 2) {
                    sc.onServiceConnected(
                        ComponentName(context, PrivilegedRootService::class.java),
                        stub,
                    )
                }
            },
            unbindService = { unbound.incrementAndGet() },
            timeoutMs = 50L,
        )

        val ex = assertFailsWith<KnownException> { conn.service() }
        assertEquals(KnownException.Reason.RootServiceConnectionLost, ex.reason)
        assertEquals(1, unbound.get())

        assertEquals("com.netmarble.fgokr", conn.call { it.foregroundPackage() })
        assertEquals(2, bindCalls.get())
    }

    private fun parseFocusedPackage(output: String) = focusedPackageFromLines(output.lineSequence())

    @Test
    fun focusedPackageComesFromTheSameDisplayAsTheScreenMirror() {
        val secondary = "Display: mDisplayId=8 (organized)\n" +
            "mCurrentFocus=Window{111 u0 com.aniplex.fategrandorder/Activity}"
        val primary = "Display: mDisplayId=0 (organized)\n" +
            "mFocusedApp=ActivityRecord{222 u0 com.netmarble.fgokr/Activity t8}"
        assertEquals("com.netmarble.fgokr", parseFocusedPackage("$secondary\n$primary"))
        assertEquals("com.netmarble.fgokr", parseFocusedPackage("$primary\n$secondary"))
        assertNull(parseFocusedPackage(secondary))
    }

    @Test
    fun parseFocusedPackageReadsCurrentFocusAndFocusedApp() {
        val currentFocus =
            "mCurrentFocus=Window{12345 u0 com.aniplex.fategrandorder/jp.delightworks.Fgo.player.AndroidPlugin}"
        val focusedApp =
            "mFocusedApp=ActivityRecord{67890 u0 com.netmarble.fgokr/jp.delightworks.Fgo.player.AndroidPlugin t42}"
        val systemUi = "mCurrentFocus=Window{abc u0 com.android.systemui/com.android.systemui.shade.Shade}"
        val nullFocus = "mCurrentFocus=null"

        assertEquals("com.aniplex.fategrandorder", parseFocusedPackage(currentFocus))
        assertEquals("com.netmarble.fgokr", parseFocusedPackage(focusedApp))
        assertNull(parseFocusedPackage(systemUi))
        assertEquals("com.netmarble.fgokr", parseFocusedPackage("$systemUi\n$focusedApp"))
        assertNull(parseFocusedPackage(nullFocus))
        assertNull(parseFocusedPackage("mFocusedApp=null"))
        assertNull(parseFocusedPackage(""))
    }
}
