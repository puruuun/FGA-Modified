package io.github.fate_grand_automata.prefs

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.prefs.core.CompletedRunsHolder
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.PrefsCore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.CyclicBarrier
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [32])
class BattleConfigConcurrencyTest {
    private val context = ApplicationProvider.getApplicationContext<Application>()
    private val core = PrefsCore(
        PrefMaker(context.getSharedPreferences("parallel", Context.MODE_PRIVATE)),
        context,
    )
    private val prefs = PreferencesImpl(core, CompletedRunsHolder())

    private fun <T> concurrent(action: (Int) -> T): List<T> {
        val count = 6
        val start = CyclicBarrier(count)
        val pool = Executors.newFixedThreadPool(count)
        return try {
            List(count) { index ->
                pool.submit<T> {
                    start.await(10, TimeUnit.SECONDS)
                    action(index)
                }
            }.map { it.get(15, TimeUnit.SECONDS) }
        } finally {
            pool.shutdownNow()
        }
    }

    @Test fun importAndDeletionKeepEveryUnrelatedConfig() {
        prefs.addBattleConfig("keep").name = "KR"
        repeat(3) { prefs.addBattleConfig("old-$it") }
        concurrent { index ->
            if (index < 3) prefs.removeBattleConfig("old-$index") else prefs.addBattleConfig("new-$index").name = "JP"
        }
        val expected = setOf("keep", "new-3", "new-4", "new-5")
        assertEquals(expected, core.battleConfigList.get())
        assertEquals(expected, prefs.battleConfigs.map { it.id }.toSet())
        assertEquals("KR", prefs.forBattleConfig("keep").name)
    }

    @Test fun simultaneousFirstReadsShareTheSameConfigAndCore() {
        val cores = concurrent { core.forBattleConfig("direct") }
        cores.forEach { assertSame(cores.first(), it) }
        val configs = concurrent { prefs.forBattleConfig("wrapped") }
        configs.forEach { assertSame(configs.first(), it) }
    }
}
