package io.github.fate_grand_automata.capture

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.SupportFilterScope
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.prefs.core.SupportFilterSource
import io.github.fate_grand_automata.scripts.capture.SupportListCounts
import io.github.fate_grand_automata.scripts.enums.GameServer
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [32])
class SupportFilterServerTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private fun file(name: String) = context.getSharedPreferences(name, Context.MODE_PRIVATE)
    private fun reopen() = PrefsCore(PrefMaker(file("filter-server-test")), context)
    private val kr = SupportFilterServer.KR
    private val jp = SupportFilterServer.JP

    @Before fun reset() {
        for (name in listOf(
            "filter-server-test",
            PrefsCore.MANUAL_SUPPORT_FILTER_FILE,
            "support_list_filter_KR",
            "support_list_filter_JP",
            "support_filter_profile_old",
            "support_filter_links",
        )) {
            file(name).edit().clear().commit()
        }
    }

    @Test fun anUnreadyFilterDoesNotChangeSourceOrBindAProfile() {
        val prefs = reopen()
        prefs.battleConfigList.set(setOf("daily"))
        val profile = prefs.addSupportFilterProfile("Event", "event")
        val accepted = prefs.loadSupportFilter(profile, kr, "daily")
        prefs.applyBattleFilter(jp, "daily")
        assertEquals(false to SupportFilterSource.None, accepted to prefs.supportFilter(jp).source.get())
        assertEquals(SupportFilterSource.None, prefs.supportFilter(kr).source.get())
        prefs.prepareSupportFilters()
        prefs.applyBattleFilter(kr, "daily")
        assertEquals(SupportFilterSource.Config, prefs.supportFilter(kr).source.get())
    }

    @Test fun aRemovedScriptCannotTakeOverEitherServer() {
        val prefs = reopen().apply { prepareSupportFilters() }
        val profile = prefs.addSupportFilterProfile("Event", "event")
        val accepted = prefs.loadSupportFilter(profile, kr, "missing")
        prefs.applyBattleFilter(jp, "missing")
        assertEquals(false to SupportFilterSource.None, accepted to prefs.supportFilter(jp).source.get())
        assertEquals(SupportFilterSource.None, prefs.supportFilter(kr).source.get())
    }

    @Test fun toolsDoNotRebindScriptsAndRemovalClearsBothServers() {
        val prefs = reopen()
        val event = prefs.addSupportFilterProfile("Event", "event")
        val manual = prefs.addSupportFilterProfile("Manual", "manual")
        event.support.displayedAscensions.set(setOf("s1|Arcueid"))
        event.support.grandBondTotalMin.set(200)
        val id = "farming"
        prefs.battleConfigList.set(setOf(id, "twin"))
        val source = prefs.forBattleConfig(id)
        source.name.set("Farming")
        prefs.forBattleConfig("twin").name.set("Farming")
        source.support.preferredServants.set(setOf("Arcueid"))
        prefs.prepareSupportFilters()
        assertTrue(prefs.loadSupportFilter(event, kr, id))
        assertTrue(prefs.loadSupportFilter(event, jp, id))
        assertTrue(prefs.loadSupportFilter(manual, kr))
        val loaded = reopen().apply { prepareSupportFilters() }
        val active = loaded.supportFilter(kr)
        assertEquals("Manual", active.sourceName.get())
        loaded.applyBattleFilter(kr, "twin")
        assertEquals(SupportFilterSource.Config, active.source.get())
        assertEquals("Farming", active.sourceName.get())
        loaded.forBattleConfig(id).name.set("Renamed")
        loaded.applyBattleFilter(kr, id)
        assertEquals("Event", active.sourceName.get())
        assertEquals(setOf("s1|Arcueid"), active.conditions.displayedAscensions.get())
        assertEquals(200, active.conditions.grandBondTotalMin.get())
        loaded.removeBattleConfig(id)
        loaded.forBattleConfig(id).name.set("New")
        for (server in listOf(kr, jp)) {
            loaded.applyBattleFilter(server, id)
            val current = loaded.supportFilter(server)
            assertEquals("New", current.sourceName.get())
            assertEquals(SupportFilterSource.Config, current.source.get())
            assertEquals(emptySet(), current.conditions.displayedAscensions.get())
            assertEquals(0, current.conditions.grandBondTotalMin.get())
        }
    }

    @Test fun aMissingFileOrBlankProfileDoesNotReplaceTheSelectedScript() {
        val prefs = reopen().apply { prepareSupportFilters() }
        val id = "daily"
        prefs.battleConfigList.set(setOf(id))
        prefs.forBattleConfig(id).name.set("Daily")
        val profile = prefs.addSupportFilterProfile("Shared", "old")
        assertTrue(prefs.loadSupportFilter(profile, kr, id))
        profile.name.set(" ")
        assertFalse(prefs.loadSupportFilter(profile, kr, id))
        prefs.applyBattleFilter(kr, id)
        assertEquals("Daily", prefs.supportFilter(kr).sourceName.get())
        profile.name.set("Changed")
        prefs.applyBattleFilter(kr, id)
        assertEquals("Daily", prefs.supportFilter(kr).sourceName.get())
    }

    @Test fun existingProfileAndCopiedConditionsSurviveAnInterruptedUpgrade() {
        val original = reopen()
        original.supportFilterProfiles.set(setOf("old"))
        file("support_filter_profile_old").edit().putString("support_filter_profile_name", "Daily")
            .putBoolean("support_friends_only", true).commit()
        original.activeSupportFilter.preferredServants.set(setOf("#468"))
        original.activeSupportFilter.displayedAscensions.set(setOf("s1|#468"))
        original.activeSupportFilter.grandServant.set(true)
        original.activeSupportFilter.grandBondTotalMin.set(200)
        original.supportFilterOn.set(true)
        original.supportFilterSource.set(SupportFilterSource.Config)
        original.supportFilterSourceName.set("Before")
        original.prepareSupportFilters()
        original.supportFilter(kr).enabled.set(false)
        val profile = original.supportFilterProfilesToShow().single()
        assertEquals(SupportFilterScope.All, profile.scope.get())
        assertTrue(original.loadSupportFilter(profile, kr))
        file("support_list_filter_JP").edit().clear().commit()

        val after = reopen()
        after.prepareSupportFilters()
        assertEquals(setOf("old"), after.supportFilterProfiles.get())
        assertEquals("Daily", after.supportFilterProfilesToShow().single().name.get())
        assertFalse(after.supportFilter(kr).enabled.get())
        assertTrue(after.supportFilter(kr).conditions.friendsOnly.get())
        assertEquals("Daily", after.supportFilter(kr).sourceName.get())
        val japan = after.supportFilter(jp)
        assertTrue(japan.enabled.get())
        assertEquals("Before", japan.sourceName.get())
        assertEquals(SupportFilterSource.Config, japan.source.get())
        assertEquals(setOf("#468"), japan.conditions.preferredServants.get())
        assertEquals(setOf("s1|#468"), japan.conditions.displayedAscensions.get())
        assertEquals(200, japan.conditions.grandBondTotalMin.get())
        assertFalse(japan.conditions.friendsOnly.get())
        assertEquals("Before", after.supportFilterSourceName.get())
        japan.enabled.set(false)
        val restart = reopen()
        restart.prepareSupportFilters()
        assertFalse(restart.supportFilter(jp).enabled.get())
    }

    @Test fun loadingRequiresCurrentMembershipAndDoesNotMutateTheOtherServer() {
        val prefs = reopen()
        val profile = prefs.addSupportFilterProfile("First", "old")
        profile.support.friendsOnly.set(true)
        assertFalse(prefs.loadSupportFilter(profile, kr))
        prefs.prepareSupportFilters()
        assertTrue(prefs.loadSupportFilter(profile, kr))
        profile.scope.set(SupportFilterScope.JP)
        profile.name.set("Second")
        profile.support.friendsOnly.set(false)
        profile.support.score62Check.set(true)
        assertFalse(prefs.loadSupportFilter(profile, kr))
        assertTrue(prefs.loadSupportFilter(profile, jp))
        prefs.removeSupportFilterProfile(profile.id)
        assertFalse(prefs.loadSupportFilter(profile, jp))
        assertEquals("First", prefs.supportFilter(kr).sourceName.get())
        assertTrue(prefs.supportFilter(kr).conditions.friendsOnly.get())
        assertFalse(prefs.supportFilter(kr).conditions.score62Check.get())
        assertEquals("Second", prefs.supportFilter(jp).sourceName.get())
        assertFalse(prefs.supportFilter(jp).conditions.friendsOnly.get())
        assertTrue(prefs.supportFilter(jp).conditions.score62Check.get())
        assertFalse(prefs.supportFilter(kr).enabled.get())
        assertFalse(prefs.supportFilter(jp).enabled.get())
    }

    @Test fun aLateResponseCannotOverwriteNewResultsOrRepublishAfterAnOffOnCycle() {
        val state = ServerFilterState()
        val result = state.result
        val old = result.revision
        state.clear()
        val ready = SupportFilterBuild.Ready(
            io.github.fate_grand_automata.scripts.capture.SupportListCriteria(friendsOnly = true),
        )
        state.offer(state.request(), ready) { true }
        val new = SupportListLastResult.Result.Filtered(SupportListCounts(10, 2))
        assertTrue(result.record(result.revision, new))
        assertFalse(result.record(old, SupportListLastResult.Result.Unchanged))
        assertEquals(new, result.last.value)
    }

    @Test fun onlyTheTwoSupportedGamesSelectAnActiveFilter() {
        assertEquals(kr, SupportFilterServer.forGame(GameServer.Kr))
        assertEquals(jp, SupportFilterServer.forGame(GameServer.Jp.Original))
        assertNull(SupportFilterServer.forGame(GameServer.Jp.BetterFGO))
        assertNull(SupportFilterServer.forGame(GameServer.En.Original))
        assertNull(SupportFilterServer.forGame(GameServer.Cn))
        assertNull(SupportFilterServer.forGame(GameServer.Tw))
    }
}
