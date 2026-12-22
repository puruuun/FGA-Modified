package io.github.fate_grand_automata.update

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes

class UpdateManualCheckTest {
    private val store = MemoryStore()
    private val env = FakeEnv()
    private val coordinator = testCoordinator(store, env)

    @BeforeTest fun reset() = InstallGuard.resetForTest()

    @AfterTest fun clean() {
        TestScopes.cancelAll()
        InstallGuard.resetForTest()
        ForegroundGame.resetForTest()
        env.dir.deleteRecursively()
    }

    private fun tap() = runBlocking { coordinator.checkNow().join() }

    private fun minutes(count: Int) = count.minutes.inWholeMilliseconds

    @Test fun `a second tap while checking finishes without queueing another check`() = runBlocking<Unit> {
        val release = CompletableDeferred<Unit>()
        env.beforeResponse = { release.await() }
        store.automatic = false
        val first = coordinator.checkNow()
        try {
            assertEquals(ManualCheckState.Checking, coordinator.manualCheck.value)
            assertTrue(coordinator.checkNow().isCompleted)
            assertEquals(1, env.calls)
        } finally {
            release.complete(Unit)
            first.join()
        }
        assertEquals(ManualCheckState.Found("1.8.7"), coordinator.manualCheck.value)
    }

    @Test fun `a manual result supersedes a foreground dialog that appeared while waiting`() = runBlocking<Unit> {
        val release = CompletableDeferred<Unit>()
        store.automatic = false
        env.beforeResponse = {
            if (env.calls == 1) {
                release.await()
            } else {
                env.json = TestRelease.json(version = env.installedVersion)
            }
        }
        val automatic = async(start = CoroutineStart.UNDISPATCHED) { coordinator.check() }
        val manual = coordinator.checkNow()
        release.complete(Unit)
        assertEquals("1.8.7", automatic.await()?.version)
        manual.join()
        assertEquals(ManualCheckState.UpToDate(env.installedVersion), coordinator.manualCheck.value)
        assertNull(coordinator.state.value.update)
    }

    @Test fun `a failed refresh never reopens the stale dialog`() {
        store.automatic = false
        runBlocking { coordinator.check() }
        coordinator.dismiss()
        env.failure = IOException("offline")
        tap()
        assertEquals(ManualCheckState.NetworkFailure, coordinator.manualCheck.value)
        assertEquals("1.8.7", store.lastResult?.version)
        assertNull(coordinator.state.value.update)
    }

    @Test fun `an unreadable release response is not reported as the latest version`() {
        env.json = "{"
        tap()
        assertEquals(ManualCheckState.NetworkFailure, coordinator.manualCheck.value)
    }

    @Test fun `invalid beta metadata is not reported as the latest version`() {
        env.installedVersion = "1.8.7-beta.1"
        env.betaChannel = true
        env.json = "[{}]"
        tap()
        assertEquals(ManualCheckState.NetworkFailure, coordinator.manualCheck.value)
    }

    @Test fun `a manual beta check reads only beta releases`() {
        store.automatic = false
        env.installedVersion = "1.8.7-beta.1"
        env.betaChannel = true
        var channel: Boolean? = null
        env.beforeResponse = { channel = it }
        val beta = TestRelease.json(version = "1.8.7-beta.2")
            .replace("FGA-mod-", "FGA-beta-")
            .replace("\"prerelease\": false", "\"prerelease\": true")
        env.json = "[$beta,${TestRelease.json(version = "1.9.0")}]"
        tap()
        assertEquals(true, channel)
        assertEquals("1.8.7-beta.2", coordinator.state.value.update?.version)
    }

    @Test fun `an install in progress only reopens the existing dialog`() = runBlocking<Unit> {
        coordinator.backgroundRun()
        coordinator.updateNow()
        assertTrue(coordinator.state.value.installing)
        coordinator.dismiss()
        env.now += minutes(61)
        tap()
        assertEquals(1, env.calls)
        assertEquals(1, env.commits.size)
        assertTrue(coordinator.state.value.installing)
    }

    @Test fun `the cached dialog reopens after a foreground check with the switch off`() {
        store.checkEnabled = false
        tap()
        coordinator.dismiss()
        runBlocking { coordinator.check() }
        tap()
        assertEquals(1, env.calls)
        assertEquals("1.8.7", coordinator.state.value.update?.version)
    }

    @Test fun `a manual check does not start an automatic download of a postponed version`() {
        store.laterVersion = "1.8.7"
        store.laterUntil = env.now + minutes(60)
        tap()
        assertEquals("1.8.7", coordinator.state.value.update?.version)
        assertNull(coordinator.state.value.download)
        assertEquals("", store.pendingVersion)
        assertTrue(env.commits.isEmpty())
    }

    @Test fun `a newer release is found and its dialog opens`() {
        store.automatic = false
        tap()
        assertEquals(ManualCheckState.Found("1.8.7"), coordinator.manualCheck.value)
        assertEquals("1.8.7", coordinator.state.value.update?.version)
        assertEquals(env.now, store.lastCheckAt)
        assertEquals("1.8.7", store.lastResult?.version)
    }

    @Test fun `no newer release reports the latest version and stores the check`() {
        env.json = TestRelease.json(version = "1.8.6")
        tap()
        assertEquals(ManualCheckState.UpToDate("1.8.6"), coordinator.manualCheck.value)
        assertNull(coordinator.state.value.update)
        assertEquals(env.now, store.lastCheckAt)
        assertNull(store.lastResult)
    }

    @Test fun `a failed check delays automatic polling without storing a release`() {
        env.failure = IOException("offline")
        tap()
        assertEquals(ManualCheckState.NetworkFailure, coordinator.manualCheck.value)
        assertEquals(env.now, store.lastCheckAt)
        assertNull(store.lastResult)
        runBlocking { coordinator.check() }
        assertEquals(1, env.calls)
        assertNull(coordinator.state.value.update)
    }

    @Test fun `HTTP 403 and 429 are the request limit and other codes are a network failure`() {
        for ((code, expected) in listOf(
            403 to ManualCheckState.RateLimited,
            429 to ManualCheckState.RateLimited,
            500 to ManualCheckState.NetworkFailure,
        )) {
            val fresh = FakeEnv()
            val c = testCoordinator(MemoryStore(), fresh)
            fresh.failure = io.github.fate_grand_automata.util.GitHubHttpException(code)
            runBlocking { c.checkNow().join() }
            assertEquals(expected, c.manualCheck.value, "HTTP $code")
            fresh.dir.deleteRecursively()
        }
    }

    @Test fun `a second tap within a minute shows the same result without a request`() {
        store.automatic = false
        tap()
        env.now += minutes(1) - 1
        env.json = TestRelease.json(version = "1.8.9")
        tap()
        assertEquals(1, env.calls)
        assertEquals(ManualCheckState.Found("1.8.7"), coordinator.manualCheck.value)
        env.now += 1
        tap()
        assertEquals(2, env.calls)
        assertEquals(ManualCheckState.Found("1.8.9"), coordinator.manualCheck.value)
    }

    @Test fun `a failure is shown again within a minute without a request`() {
        env.failure = IOException("offline")
        tap()
        env.failure = null
        env.now += minutes(1) - 1
        tap()
        assertEquals(1, env.calls)
        assertEquals(ManualCheckState.NetworkFailure, coordinator.manualCheck.value)
    }

    @Test fun `a tap while a download runs asks nothing and shows the dialog with its progress`() {
        store.automatic = false
        val opened = CountDownLatch(1)
        val release = CountDownLatch(1)
        val blocking = UpdateCoordinator(
            store,
            env,
            ApkDownloader { url ->
                object : FakeConnection(url, 200, body = TestRelease.apk) {
                    override fun getInputStream(): java.io.InputStream {
                        opened.countDown()
                        release.await(10, TimeUnit.SECONDS)
                        return super.getInputStream()
                    }
                }
            },
            TestScopes.create(),
        )
        runBlocking { blocking.checkNow().join() }
        blocking.updateNow()
        try {
            assertTrue(opened.await(5, TimeUnit.SECONDS))
            blocking.dismiss()
            assertNull(blocking.state.value.update)
            env.now += minutes(5)
            runBlocking { blocking.checkNow().join() }
            assertEquals(1, env.calls)
            assertNotNull(blocking.state.value.update)
            assertNotNull(blocking.state.value.download)
        } finally {
            release.countDown()
        }
    }

    @Test fun `a skipped version is shown on a manual check but never installed automatically`() {
        store.skippedVersion = "1.8.7"
        tap()
        assertEquals("1.8.7", coordinator.state.value.update?.version)
        assertEquals("1.8.7", store.skippedVersion)
        assertEquals("", store.pendingVersion)
        assertTrue(env.dir.listFiles().orEmpty().isEmpty())
        env.now += minutes(61)
        runBlocking { coordinator.backgroundRun() }
        assertEquals("", store.pendingVersion)
        assertTrue(env.commits.isEmpty())
    }

    @Test fun `a later version is shown on a manual check and stays later`() {
        store.automatic = false
        store.laterVersion = "1.8.7"
        store.laterUntil = env.now + minutes(60)
        tap()
        assertEquals("1.8.7", coordinator.state.value.update?.version)
        assertEquals("1.8.7", store.laterVersion)
        assertEquals(env.now + minutes(60), store.laterUntil)
    }

    @Test fun `closing the dialog ends the forced visibility of a skipped version`() {
        store.skippedVersion = "1.8.7"
        tap()
        coordinator.dismiss()
        assertNull(coordinator.state.value.update)
        coordinator.refresh()
        assertNull(coordinator.state.value.update)
    }

    @Test fun `Later after a manual check hides the version again`() {
        store.automatic = false
        store.skippedVersion = "1.8.7"
        tap()
        coordinator.later()
        assertNull(coordinator.state.value.update)
        assertEquals("1.8.7", store.skippedVersion)
    }

    @Test fun `a manual check works with the update check switch off and the automatic check still stays silent`() {
        store.checkEnabled = false
        tap()
        assertEquals(ManualCheckState.Found("1.8.7"), coordinator.manualCheck.value)
        assertEquals("1.8.7", coordinator.state.value.update?.version)
        assertEquals(1, env.calls)
        env.now += minutes(61)
        runBlocking { coordinator.check() }
        assertEquals(1, env.calls)
        assertEquals("1.8.7", coordinator.state.value.update?.version)
    }

    @Test fun `a manual check respects an active script`() {
        env.conditions = env.conditions.copy(scriptBusy = true)
        store.automatic = false
        tap()
        assertNull(coordinator.state.value.update)
        env.conditions = env.conditions.copy(scriptBusy = false)
        tap()
        assertEquals("1.8.7", coordinator.state.value.update?.version)
        assertEquals(1, env.calls)
    }

    @Test fun `a result is cleared once the settings screen has seen it`() {
        store.automatic = false
        tap()
        coordinator.manualResultSeen()
        assertEquals(ManualCheckState.Idle, coordinator.manualCheck.value)
    }

    @Test fun `the automatic check does not ask GitHub 59 minutes after a manual check and does at 60`() {
        store.automatic = false
        tap()
        env.now += minutes(59)
        runBlocking { coordinator.check() }
        assertEquals(1, env.calls)
        env.now += minutes(1)
        runBlocking { coordinator.check() }
        assertEquals(2, env.calls)
    }
}
