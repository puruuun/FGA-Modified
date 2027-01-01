package io.github.fate_grand_automata.capture

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.prefs.core.SupportFilterSource
import io.github.fate_grand_automata.prefs.core.SupportFilterStatus
import io.github.fate_grand_automata.runner.performScriptExitCaptureAndCleanup
import io.github.fate_grand_automata.scripts.capture.SupportListCounts
import io.github.fate_grand_automata.scripts.capture.SupportListCriteria
import io.github.fate_grand_automata.scripts.entrypoints.AutoLottery
import io.github.fate_grand_automata.scripts.enums.BondCEEffectEnum
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.SupportSelectionModeEnum
import io.github.fate_grand_automata.util.AutomataApplication
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [32])
class SupportListFilterStateTest {
    private val result get() = SupportListFilterState[SupportFilterServer.KR].result
    private val kr get() = SupportListFilterState[SupportFilterServer.KR]
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val criteria = SupportListCriteria(setOf(1L))
    private val key = PrefsCore.LEGACY_SUPPORT_LIST_FILTER_KEY

    @Before fun reset() {
        SupportListFilterState.clear()
        SupportListFilterState.clearResults()
    }

    private fun apply(build: SupportFilterBuild, switchesOn: Boolean = true) =
        kr.offer(kr.request(), build, { switchesOn })

    @Test fun onlyABuildOfferedWhileBothSwitchesAreOnGivesTheProxyCriteria() {
        val ready = SupportFilterBuild.Ready(criteria)
        assertFalse(apply(ready, switchesOn = false))
        assertNull(kr.criteria())
        assertTrue(apply(ready))
        assertEquals(criteria, kr.criteria())
        for (stopped in listOf(
            SupportFilterBuild.Off,
            SupportFilterBuild.NoClassList,
            SupportFilterBuild.Unmapped(listOf("x"), emptyList()),
            SupportFilterBuild.UnknownClass(listOf("y")),
            SupportFilterBuild.Ready(SupportListCriteria()),
        )) {
            apply(ready)
            apply(stopped)
            assertNull(kr.criteria(), stopped.toString())
        }
    }

    @Test fun aNewerBuildWinsOverAnOlderOneThatFinishesLater() {
        val older = kr.request()
        val newer = kr.request()
        assertTrue(kr.offer(newer, SupportFilterBuild.Ready(criteria)) { true })
        assertFalse(
            kr.offer(older, SupportFilterBuild.Ready(SupportListCriteria(setOf(2L)))) {
                true
            },
        )
        assertEquals(criteria, kr.criteria())
    }

    @Test fun aBuildThatFinishesAfterAClearIsDropped() {
        val token = kr.request()
        SupportListFilterState.clear()
        assertFalse(kr.offer(token, SupportFilterBuild.Ready(criteria)) { true })
        assertNull(kr.criteria())
    }

    @Test fun changingWhatAppliesClearsTheLastResult() {
        apply(SupportFilterBuild.Ready(criteria))
        result.record(result.revision, SupportListLastResult.Result.Filtered(SupportListCounts(20, 3)))
        apply(SupportFilterBuild.Ready(criteria))
        assertNotNull(result.last.value)
        SupportListFilterState.clear()
        assertNull(result.last.value)
    }

    @Test fun scriptStartAndScriptEndChangeNothing() {
        val prefs = prefs()
        apply(SupportFilterBuild.Ready(criteria))
        CaptureAutoStart.onScriptStart(context, prefs, GameServer.Kr, battle = true)
        assertEquals(criteria, kr.criteria())
        performScriptExitCaptureAndCleanup(
            e = AutoLottery.ExitException(
                AutoLottery.ExitReason.RanOutOfCurrency,
            ),
            cleanup = {
            },
        )
        assertEquals(criteria, kr.criteria())

        SupportListFilterState.clear()
        CaptureAutoStart.onScriptStart(context, prefs, GameServer.Kr, battle = true)
        performScriptExitCaptureAndCleanup(
            e = AutoLottery.ExitException(
                AutoLottery.ExitReason.RanOutOfCurrency,
            ),
            cleanup = {
            },
        )
        assertNull(kr.criteria())
    }

    private fun prefs(): PrefsCore {
        for (server in SupportFilterServer.entries) {
            context.getSharedPreferences("support_list_filter_$server", Context.MODE_PRIVATE).edit().clear().commit()
        }
        val store = context.getSharedPreferences("support-filter-state", Context.MODE_PRIVATE)
        store.edit().clear().commit()
        context.getSharedPreferences(PrefsCore.MANUAL_SUPPORT_FILTER_FILE, Context.MODE_PRIVATE).edit().clear().commit()
        for (id in listOf(
            "cfg",
            "other",
            "grand",
        )) {
            context.getSharedPreferences(id, Context.MODE_PRIVATE).edit().clear().commit()
        }
        context.getSharedPreferences(
            PrefsCore.SUPPORT_FILTER_PROFILE_FILE_PREFIX + SupportFilterToggleMigration.PROFILE_ID,
            Context.MODE_PRIVATE,
        )
            .edit().clear().commit()
        return PrefsCore(PrefMaker(store), context)
    }

    private val lookup = SupportIdLookup(
        builtinServants = mapOf("Arcueid" to 2300500L),
        builtinCes = mapOf("Black Grail.png" to 9400480L),
        servantRows = mapOf(null to listOf(SupportListRow(100100, 2, "Servant", "saber"))),
    )

    @Test fun theToggleIsOffByDefault() {
        val prefs = prefs()
        assertFalse(prefs.supportFilterOn.get())
        assertEquals(SupportFilterSource.None, prefs.supportFilterSource.get())
    }

    @Test fun theExperimentsIdsMoveIntoTheActiveFilterOnce() {
        val prefs = prefs()
        prefs.legacySupportFilterEnabled.set(true)
        prefs.legacySupportFilterServants.set(setOf("2300500", "100100", "777", "bad"))
        prefs.legacySupportFilterCes.set(setOf("9400480"))
        prefs.activeSupportFilter.preferredServants.set(setOf("Kept"))

        assertTrue(SupportFilterMigration.run(prefs, lookup))
        val active = prefs.activeSupportFilter
        assertEquals(setOf("Kept", "Arcueid", "No.2 Servant", "#777"), active.preferredServants.get())
        assertEquals(setOf("Black Grail.png"), active.preferredCEs.get())
        assertEquals(emptySet(), prefs.legacySupportFilterServants.get())
        assertFalse(prefs.legacySupportFilterEnabled.get())
        assertTrue(prefs.supportFilterMigrated.get())

        prefs.legacySupportFilterServants.set(setOf("999"))
        assertFalse(SupportFilterMigration.run(prefs, lookup))
        assertFalse("#999" in active.preferredServants.get())
    }

    private fun configs(prefs: PrefsCore, vararg ids: String) = ids.map { prefs.forBattleConfig(it) }.also {
        prefs.battleConfigList.set(ids.toSet())
    }

    @Test fun theToggleMigrationKeepsTheManualFilterAsActiveAndAsAProfile() {
        val prefs = prefs()
        val (on, off) = configs(prefs, "cfg", "other")
        on.sharedPrefs.edit().putBoolean(key, true).commit()
        on.support.preferredServants.set(setOf("Merlin"))
        off.sharedPrefs.edit().putBoolean(key, false).commit()
        off.support.friendsOnly.set(true)
        off.support.preferredCEs.set(setOf("Black Grail.png"))
        prefs.activeSupportFilterFile.edit().putBoolean(key, true).commit()
        prefs.activeSupportFilter.preferredServants.set(setOf("Arcueid"))
        prefs.activeSupportFilter.score62Check.set(true)

        assertTrue(SupportFilterToggleMigration.run(prefs, "My filter"))

        assertEquals(setOf("Arcueid"), prefs.activeSupportFilter.preferredServants.get())
        assertTrue(prefs.activeSupportFilter.score62Check.get())
        val profile = prefs.forSupportFilterProfile(SupportFilterToggleMigration.PROFILE_ID)
        assertEquals(setOf(SupportFilterToggleMigration.PROFILE_ID), prefs.supportFilterProfiles.get())
        assertEquals("My filter", profile.name.get())
        assertEquals(setOf("Arcueid"), profile.support.preferredServants.get())
        assertTrue(profile.support.score62Check.get())
        assertEquals(SupportFilterSource.Profile, prefs.supportFilterSource.get())
        assertEquals("My filter", prefs.supportFilterSourceName.get())
        assertTrue(prefs.supportFilterOn.get())
        assertTrue(prefs.supportFilterFeature.get())
        for (file in listOf(
            on.sharedPrefs,
            off.sharedPrefs,
            prefs.activeSupportFilterFile,
        )) {
            assertFalse(file.contains(key))
        }
        assertEquals(setOf("Merlin"), on.support.preferredServants.get())
        assertTrue(off.support.friendsOnly.get())
        assertEquals(setOf("Black Grail.png"), off.support.preferredCEs.get())
        assertTrue(prefs.supportFilterToggleMigrated.get())

        prefs.supportFilterOn.set(false)
        assertFalse(SupportFilterToggleMigration.run(prefs, "My filter"))
        assertFalse(prefs.supportFilterOn.get())
    }

    @Test fun theFeatureSwitchIsTurnedOnOnlyForSomeoneWhoHadTheFilterOnSomewhere() {
        prefs().let { prefs ->
            configs(prefs, "cfg").single().sharedPrefs.edit().putBoolean(key, true).commit()
            SupportFilterToggleMigration.run(prefs, "My filter")
            assertTrue(prefs.supportFilterFeature.get())
            assertFalse(prefs.supportFilterOn.get())
        }
        prefs().let { prefs ->
            val config = configs(prefs, "cfg").single()
            config.sharedPrefs.edit().putBoolean(key, false).commit()
            prefs.activeSupportFilterFile.edit().putBoolean(key, false).commit()
            SupportFilterToggleMigration.run(prefs, "My filter")
            assertFalse(prefs.supportFilterFeature.get())
            assertFalse(prefs.supportFilterOn.get())
            assertEquals(emptySet(), prefs.supportFilterProfiles.get())
            assertEquals(SupportFilterSource.None, prefs.supportFilterSource.get())
            assertFalse(config.sharedPrefs.contains(key))
        }
        prefs().let { prefs ->
            prefs.activeSupportFilter.friendsOnly.set(true)
            SupportFilterToggleMigration.run(prefs, "My filter")
            assertFalse(prefs.supportFilterFeature.get())
            assertEquals(setOf(SupportFilterToggleMigration.PROFILE_ID), prefs.supportFilterProfiles.get())
        }
    }

    @Test fun aCopyInsideTheAppDropsTheRetiredSwitch() {
        val prefs = prefs()
        val source = prefs.forBattleConfig("cfg")
        source.sharedPrefs.edit().putBoolean(key, true).putBoolean("support_friends_only", true).commit()
        val copy = prefs.forBattleConfig("other")
        copy.import(source.export())
        assertFalse(copy.sharedPrefs.contains(key))
        assertTrue(copy.support.friendsOnly.get())
    }

    @Test fun anOldExportThatCarriesTheRetiredSwitchImportsWithoutIt() {
        val prefs = prefs()
        val config = prefs.forBattleConfig("cfg")
        config.import(
            io.github.fate_grand_automata.prefs.BattleConfigFile.decode(
                """{"autoskill_name":"old","support_list_filter":true,"support_friends_only":true}""",
            ),
        )
        assertFalse(config.sharedPrefs.contains(key))
        assertEquals("old", config.name.get())
        assertTrue(config.support.friendsOnly.get())
    }

    @Test fun theActiveFilterAndTheProfilesAreStoredApartFromEveryBattleConfig() {
        val prefs = prefs()
        val config = prefs.forBattleConfig("cfg")
        prefs.activeSupportFilter.preferredServants.set(setOf("Arcueid"))
        val profile = prefs.addSupportFilterProfile("p", "apart")
        profile.support.preferredCEs.set(setOf("Black Grail.png"))
        assertEquals(emptySet(), config.support.preferredServants.get())
        assertEquals(emptySet(), config.support.preferredCEs.get())
        assertFalse(config.export().keys.any { it.startsWith("support_filter") })
        val file = java.io.File(
            context.dataDir,
            "shared_prefs/${PrefsCore.SUPPORT_FILTER_PROFILE_FILE_PREFIX}apart.xml",
        )
        assertTrue(file.exists())
        prefs.removeSupportFilterProfile("apart")
        assertEquals(emptySet(), prefs.supportFilterProfiles.get())
        assertFalse(file.exists())
        assertEquals(emptySet(), prefs.forSupportFilterProfile("apart").support.preferredCEs.get())
    }

    @Test fun aProfileWhoseFileIsGoneIsNotListed() {
        val prefs = prefs()
        prefs.addSupportFilterProfile("kept", "kept")
        prefs.supportFilterProfiles.set(prefs.supportFilterProfiles.get() + "ghost")
        assertEquals(listOf("kept"), prefs.supportFilterProfilesToShow().map { it.id })
        prefs.removeSupportFilterProfile("kept")
    }

    @Test fun loadingCopiesASnapshotAndNamesTheSource() {
        val prefs = prefs()
        prefs.prepareSupportFilters()
        val config = prefs.forBattleConfig("cfg").support
        config.preferredServants.set(setOf("Arcueid"))
        config.friendsOnly.set(true)
        prefs.supportFilter(SupportFilterServer.KR).load(config, SupportFilterSource.Config, "Daily")
        config.preferredServants.set(setOf("Other"))
        config.friendsOnly.set(false)
        assertEquals(setOf("Arcueid"), prefs.supportFilter(SupportFilterServer.KR).conditions.preferredServants.get())
        assertTrue(prefs.supportFilter(SupportFilterServer.KR).conditions.friendsOnly.get())
        assertEquals(SupportFilterSource.Config, prefs.supportFilter(SupportFilterServer.KR).source.get())
        assertEquals("Daily", prefs.supportFilter(SupportFilterServer.KR).sourceName.get())

        val profile = prefs.addSupportFilterProfile("Farming", "snap")
        profile.support.preferredCEs.set(setOf("Black Grail.png"))
        assertTrue(prefs.loadSupportFilter(profile, SupportFilterServer.KR))
        profile.support.preferredCEs.set(emptySet())
        assertEquals(
            setOf("Black Grail.png"),
            prefs.supportFilter(SupportFilterServer.KR).conditions.preferredCEs.get(),
        )
        assertEquals(SupportFilterSource.Profile, prefs.supportFilter(SupportFilterServer.KR).source.get())
        prefs.removeSupportFilterProfile("snap")
    }

    @Test fun theStoredSelectionModeDoesNotStopAConfigsConditions() {
        val prefs = prefs()
        val support = prefs.forBattleConfig("cfg").support
        support.preferredServants.set(setOf("Arcueid"))
        for (mode in SupportSelectionModeEnum.entries) {
            support.selectionMode.set(mode)
            assertEquals(
                SupportListCriteria(setOf(2300500L)),
                buildSupportFilter(SupportFilterSettings.of(support), lookup).applied,
                mode.name,
            )
        }
    }

    private fun settle(): Int {
        var last = -1
        var count = SupportListFilterController.passesForTesting.get()
        val until = System.currentTimeMillis() + 10_000
        while ((count < 1 || count != last) && System.currentTimeMillis() < until) {
            last = count
            Thread.sleep(700)
            count = SupportListFilterController.passesForTesting.get()
        }
        return count
    }

    @Test
    @Config(application = AutomataApplication::class)
    fun applicationStartupAppliesBothFiltersAndDisablingOnePreservesTheOther() {
        val prefs = ApplicationProvider.getApplicationContext<AutomataApplication>().prefsCore
        val japan = SupportListFilterState[SupportFilterServer.JP]
        assertTrue(waitFor(15_000) { prefs.supportFilterStatus.value == SupportFilterStatus.Ready })
        val koreaFilter = prefs.supportFilter(SupportFilterServer.KR)
        val japanFilter = prefs.supportFilter(SupportFilterServer.JP)
        koreaFilter.conditions.friendsOnly.set(true)
        japanFilter.conditions.minimumNpLevel.set(4)
        japanFilter.conditions.npLevelCheck.set(true)
        koreaFilter.enabled.set(true)
        japanFilter.enabled.set(true)
        val japanCriteria = SupportListCriteria(minimumNpLevel = 4)
        assertTrue(
            waitFor(15_000) {
                kr.criteria() == SupportListCriteria(friendsOnly = true) &&
                    japan.criteria() == japanCriteria
            },
        )
        val counts = SupportListLastResult.Result.Filtered(SupportListCounts(10, 4))
        assertTrue(japan.result.record(japan.result.revision, counts))
        koreaFilter.enabled.set(false)
        assertNull(kr.criteria())
        assertEquals(japanCriteria, japan.criteria())
        assertEquals(counts, japan.result.last.value)
    }

    @Test fun rapidScriptChangesReplaceTheAppliedCriteriaAndClearThePreviousResult() {
        val prefs = prefsSwitchedOn()
        val server = SupportFilterServer.KR
        val (_, high, last) = configs(prefs, "empty", "high", "last")
        high.support.npLevelCheck.set(true)
        high.support.minimumNpLevel.set(5)
        last.support.npLevelCheck.set(true)
        last.support.minimumNpLevel.set(2)
        SupportListFilterController.init(context, prefs)
        assertTrue(waitFor(10_000) { kr.criteria() == SupportListCriteria(friendsOnly = true) })
        val counts = SupportListLastResult.Result.Filtered(SupportListCounts(10, 3))
        assertTrue(kr.result.record(kr.result.revision, counts))
        prefs.applyBattleFilter(server, "high")
        prefs.applyBattleFilter(server, "empty")
        prefs.applyBattleFilter(server, "last")
        assertNull(kr.result.last.value)
        assertTrue(waitFor(10_000) { kr.criteria() == SupportListCriteria(minimumNpLevel = 2) })
        prefs.applyBattleFilter(server, "empty")
        settle()
        assertNull(kr.criteria())
        assertTrue(prefs.supportFilter(server).enabled.get())
    }

    @Test fun initTwiceLeavesOneWatcherAndOneChangeRebuildsOnce() {
        val prefs = prefs()
        SupportListFilterController.init(context, prefs)
        val first = SupportListFilterController.watcherForTesting!!
        SupportListFilterController.init(context, prefs)
        val second = SupportListFilterController.watcherForTesting!!
        assertTrue(first.isCancelled)
        assertTrue(second.isActive)
        val before = settle()
        prefs.supportFilter(SupportFilterServer.KR).conditions.friendsOnly.set(true)
        val after = settle()
        assertEquals(1, after - before)
        second.cancel()
    }

    // #728
    @Test fun theWatcherAppliesTheActiveConditionsOnlyWhileTheToggleIsOn() {
        val prefs = prefs()
        prefs.supportFilterToggleMigrated.set(true)
        prefs.supportFilterFeature.set(false)
        prefs.activeSupportFilter.friendsOnly.set(true)
        SupportListFilterController.init(context, prefs)
        try {
            settle()
            assertNull(kr.criteria())
            prefs.supportFilter(SupportFilterServer.KR).enabled.set(true)
            settle()
            assertEquals(SupportListCriteria(friendsOnly = true), kr.criteria())
            prefs.supportFilter(SupportFilterServer.KR).conditions.friendsOnly.set(false)
            prefs.supportFilter(SupportFilterServer.KR).conditions.minimumNpLevel.set(4)
            prefs.supportFilter(SupportFilterServer.KR).conditions.npLevelCheck.set(true)
            settle()
            assertEquals(SupportListCriteria(minimumNpLevel = 4), kr.criteria())
            prefs.supportFilter(SupportFilterServer.KR).enabled.set(false)
            settle()
            assertNull(kr.criteria())
            prefs.supportFilter(SupportFilterServer.KR).enabled.set(true)
            settle()
            assertEquals(SupportListCriteria(minimumNpLevel = 4), kr.criteria())
        } finally {
            SupportListFilterController.watcherForTesting?.cancel()
        }
    }

    @org.junit.After fun resetHooks() {
        SupportListFilterController.watcherForTesting?.cancel()
        SupportListFilterController.buildForTesting = null
        SupportFilterToggleMigration.stopAfterStepForTesting = Int.MAX_VALUE
    }

    private fun waitFor(timeoutMs: Long, condition: () -> Boolean): Boolean {
        val until = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < until) {
            if (condition()) return true
            Thread.sleep(20)
        }
        return condition()
    }

    private fun prefsSwitchedOn(): PrefsCore = prefs().apply {
        supportFilterToggleMigrated.set(true)
        activeSupportFilter.friendsOnly.set(true)
        prepareSupportFilters()
        supportFilter(SupportFilterServer.KR).enabled.set(true)
    }

    @Test fun switchingOffDuringABuildClearsAtOnceAndTheLateResultIsDropped() {
        val prefs = prefsSwitchedOn()
        val slow = java.util.concurrent.atomic.AtomicBoolean(false)
        val started = java.util.concurrent.Semaphore(0)
        val release = java.util.concurrent.CountDownLatch(1)
        SupportListFilterController.buildForTesting = { core ->
            if (slow.get()) {
                started.release()
                release.await(20, java.util.concurrent.TimeUnit.SECONDS)
            }
            buildSupportFilter(SupportFilterSettings.of(core), lookup)
        }
        SupportListFilterController.init(context, prefs)
        assertTrue(waitFor(10_000) { kr.criteria() == SupportListCriteria(friendsOnly = true) })
        slow.set(true)
        prefs.supportFilter(SupportFilterServer.KR).conditions.minimumNpLevel.set(4)
        prefs.supportFilter(SupportFilterServer.KR).conditions.npLevelCheck.set(true)
        assertTrue(started.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS))
        prefs.supportFilter(SupportFilterServer.KR).enabled.set(false)
        assertTrue(waitFor(3_000) { kr.criteria() == null })
        release.countDown()
        Thread.sleep(1_500)
        assertNull(kr.criteria())
    }

    @Test fun offThenOnInQuickSuccessionEndsWithTheFilterOn() {
        val prefs = prefsSwitchedOn()
        SupportListFilterController.buildForTesting =
            { core -> buildSupportFilter(SupportFilterSettings.of(core), lookup) }
        SupportListFilterController.init(context, prefs)
        val current = SupportListCriteria(friendsOnly = true)
        assertTrue(waitFor(10_000) { kr.criteria() == current })
        repeat(200) { round ->
            prefs.supportFilter(SupportFilterServer.KR).enabled.set(false)
            prefs.supportFilter(SupportFilterServer.KR).enabled.set(true)
        }
        assertTrue(waitFor(10_000) { kr.criteria() == current })
        Thread.sleep(500)
        assertEquals(current, kr.criteria())
    }

    @Test fun offThenOnWhileABuildIsBlockedClearsAtOnceAndEndsOn() {
        val prefs = prefsSwitchedOn()
        val slow = java.util.concurrent.atomic.AtomicBoolean(false)
        val started = java.util.concurrent.Semaphore(0)
        val release = java.util.concurrent.CountDownLatch(1)
        SupportListFilterController.buildForTesting = { core ->
            if (slow.getAndSet(false)) {
                started.release()
                release.await(20, java.util.concurrent.TimeUnit.SECONDS)
            }
            buildSupportFilter(SupportFilterSettings.of(core), lookup)
        }
        SupportListFilterController.init(context, prefs)
        assertTrue(waitFor(10_000) { kr.criteria() == SupportListCriteria(friendsOnly = true) })
        slow.set(true)
        prefs.supportFilter(SupportFilterServer.KR).conditions.minimumNpLevel.set(4)
        prefs.supportFilter(SupportFilterServer.KR).conditions.npLevelCheck.set(true)
        assertTrue(started.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS))
        prefs.supportFilter(SupportFilterServer.KR).enabled.set(false)
        assertTrue(waitFor(3_000) { kr.criteria() == null })
        prefs.supportFilter(SupportFilterServer.KR).enabled.set(true)
        val current = SupportListCriteria(minimumNpLevel = 4, friendsOnly = true)
        assertTrue(waitFor(10_000) { kr.criteria() == current })
        release.countDown()
        Thread.sleep(1_500)
        assertEquals(current, kr.criteria())
    }

    @Test fun anOffWhileABuildRunsThenAnOnAgainAlwaysRebuilds() {
        val prefs = prefsSwitchedOn()
        val slow = java.util.concurrent.atomic.AtomicBoolean(false)
        val started = java.util.concurrent.Semaphore(0)
        val release = java.util.concurrent.CountDownLatch(1)
        SupportListFilterController.buildForTesting = { core ->
            if (slow.getAndSet(false)) {
                started.release()
                release.await(20, java.util.concurrent.TimeUnit.SECONDS)
            }
            buildSupportFilter(SupportFilterSettings.of(core), lookup)
        }
        SupportListFilterController.init(context, prefs)
        assertTrue(waitFor(10_000) { kr.criteria() == SupportListCriteria(friendsOnly = true) })
        slow.set(true)
        prefs.supportFilter(SupportFilterServer.KR).conditions.minimumNpLevel.set(4)
        prefs.supportFilter(SupportFilterServer.KR).conditions.npLevelCheck.set(true)
        assertTrue(started.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS))
        prefs.supportFilter(SupportFilterServer.KR).enabled.set(false)
        release.countDown()
        prefs.supportFilter(SupportFilterServer.KR).enabled.set(true)
        assertTrue(
            waitFor(10_000) {
                kr.criteria() ==
                    SupportListCriteria(minimumNpLevel = 4, friendsOnly = true)
            },
        )
    }

    @Test fun aSecondInitNeverAppliesTheOldWatchersBuildEvenBeforeItsOwnFirstPass() {
        val prefs = prefsSwitchedOn()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val started = java.util.concurrent.Semaphore(0)
        val releaseOld = java.util.concurrent.CountDownLatch(1)
        val releaseNew = java.util.concurrent.CountDownLatch(1)
        val old = SupportListCriteria(setOf(7L))
        val fresh = SupportListCriteria(setOf(8L))
        SupportListFilterController.buildForTesting = {
            started.release()
            if (calls.getAndIncrement() == 0) {
                releaseOld.await(20, java.util.concurrent.TimeUnit.SECONDS)
                SupportFilterBuild.Ready(old)
            } else {
                releaseNew.await(20, java.util.concurrent.TimeUnit.SECONDS)
                SupportFilterBuild.Ready(fresh)
            }
        }
        SupportListFilterController.init(context, prefs)
        assertTrue(started.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS))
        SupportListFilterController.init(context, prefs)
        releaseOld.countDown()
        Thread.sleep(1_500)
        assertNull(kr.criteria())
        releaseNew.countDown()
        assertTrue(waitFor(10_000) { kr.criteria() == fresh })
    }

    @Test fun aSecondInitDropsTheLateBuildOfTheFirstWatcher() {
        val prefs = prefsSwitchedOn()
        val calls = java.util.concurrent.atomic.AtomicInteger()
        val started = java.util.concurrent.Semaphore(0)
        val release = java.util.concurrent.CountDownLatch(1)
        val old = SupportListCriteria(setOf(7L))
        val fresh = SupportListCriteria(setOf(8L))
        SupportListFilterController.buildForTesting = {
            if (calls.getAndIncrement() == 0) {
                started.release()
                release.await(20, java.util.concurrent.TimeUnit.SECONDS)
                SupportFilterBuild.Ready(old)
            } else {
                SupportFilterBuild.Ready(fresh)
            }
        }
        SupportListFilterController.init(context, prefs)
        assertTrue(started.tryAcquire(10, java.util.concurrent.TimeUnit.SECONDS))
        SupportListFilterController.init(context, prefs)
        assertTrue(waitFor(10_000) { kr.criteria() == fresh })
        release.countDown()
        Thread.sleep(1_500)
        assertEquals(fresh, kr.criteria())
    }

    private fun legacySetup(prefs: PrefsCore) {
        val (on, off) = configs(prefs, "cfg", "other")
        on.sharedPrefs.edit().putBoolean(key, true).commit()
        on.support.preferredServants.set(setOf("Merlin"))
        off.sharedPrefs.edit().putBoolean(key, false).commit()
        prefs.activeSupportFilterFile.edit().putBoolean(key, true).commit()
        prefs.activeSupportFilter.preferredServants.set(setOf("Arcueid"))
        prefs.activeSupportFilter.friendsOnly.set(true)
    }

    private fun endState(prefs: PrefsCore): List<Any?> {
        val profile = prefs.forSupportFilterProfile(SupportFilterToggleMigration.PROFILE_ID)
        return listOf(
            prefs.supportFilterOn.get(), prefs.supportFilterFeature.get(), prefs.supportFilterSource.get(),
            prefs.supportFilterSourceName.get(), prefs.supportFilterProfiles.get(), profile.name.get(),
            profile.support.preferredServants.get(), profile.support.friendsOnly.get(),
            prefs.activeSupportFilter.preferredServants.get(), prefs.activeSupportFilterFile.contains(key),
            prefs.forBattleConfig(
                "cfg",
            ).sharedPrefs.contains(key),
            prefs.forBattleConfig("other").sharedPrefs.contains(key),
            prefs.forBattleConfig("cfg").support.preferredServants.get(), prefs.supportFilterToggleMigrated.get(),
        )
    }

    @Test fun aMigrationThatStoppedAtAnyStepEndsAsAnUninterruptedOne() {
        val expected = prefs().let { prefs ->
            legacySetup(prefs)
            SupportFilterToggleMigration.run(prefs, "My filter")
            endState(prefs)
        }
        assertEquals(true, expected[0])
        for (step in 1..3) {
            val prefs = prefs()
            legacySetup(prefs)
            SupportFilterToggleMigration.stopAfterStepForTesting = step
            assertTrue(runCatching { SupportFilterToggleMigration.run(prefs, "My filter") }.isFailure)
            assertFalse(prefs.supportFilterToggleMigrated.get())
            SupportFilterToggleMigration.stopAfterStepForTesting = Int.MAX_VALUE
            val reloaded =
                PrefsCore(
                    PrefMaker(context.getSharedPreferences("support-filter-state", Context.MODE_PRIVATE)),
                    context,
                )
            assertTrue(SupportFilterToggleMigration.run(reloaded, "My filter"))
            assertEquals(expected, endState(reloaded), "stopped after step $step")
        }
    }

    @Test fun grandConditionsAreReadFromTheStoredSettings() {
        val prefs = prefs()
        val support = prefs.forBattleConfig("grand").support
        support.preferredServants.set(setOf("Arcueid"))
        support.grandServant.set(true)
        support.grandScore16Check.set(true)
        support.bondCEEffect.set(BondCEEffectEnum.NP)
        support.requireBothNormalAndRewardMatch.set(true)
        val settings = SupportFilterSettings.of(support)
        assertTrue(settings.grandServant)
        assertTrue(settings.grandScore16)
        assertEquals(BondCEEffectEnum.NP, settings.bondCeEffect)
        assertTrue(settings.bothCeSlots)
        assertEquals(SupportFilterBuild.UnknownClass(listOf("Arcueid")), buildSupportFilter(settings, lookup))
        support.grandScore16Check.set(false)
        assertEquals(
            SupportListCriteria(setOf(2300500L), grandServant = true),
            buildSupportFilter(SupportFilterSettings.of(support), lookup).applied,
        )
    }

    @Test fun theGrandBondTotalIsReadFromTheStoredSettings() {
        val support = prefs().forBattleConfig("bond").support
        assertEquals(0, SupportFilterSettings.of(support).grandBondTotalMin)
        support.grandServant.set(true)
        support.grandBondTotalMin.set(200)
        assertEquals(200, SupportFilterSettings.of(support).grandBondTotalMin)
        assertEquals(
            SupportListCriteria(grandServant = true, servantClassIds = mapOf(100100L to 1), grandBondTotalMin = 200),
            buildSupportFilter(SupportFilterSettings.of(support), lookup).applied,
        )
        support.grandServant.set(false)
        assertEquals(
            SupportListCriteria(),
            (buildSupportFilter(SupportFilterSettings.of(support), lookup) as SupportFilterBuild.Ready).criteria,
        )
    }
}
