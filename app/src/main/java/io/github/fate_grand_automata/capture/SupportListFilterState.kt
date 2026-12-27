package io.github.fate_grand_automata.capture

import android.content.Context
import androidx.core.content.edit
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.ActiveSupportFilter
import io.github.fate_grand_automata.prefs.core.PrefsCore
import io.github.fate_grand_automata.prefs.core.SupportFilterProfileCore
import io.github.fate_grand_automata.prefs.core.SupportFilterServer
import io.github.fate_grand_automata.prefs.core.SupportFilterSource
import io.github.fate_grand_automata.prefs.core.SupportFilterStatus
import io.github.fate_grand_automata.prefs.core.SupportPrefsCore
import io.github.fate_grand_automata.scripts.capture.SupportListCriteria
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import timber.log.Timber

object SupportListFilterState {
    private val states = SupportFilterServer.entries.associateWith { ServerFilterState() }

    operator fun get(server: SupportFilterServer) = states.getValue(server)

    fun criteria(server: SupportFilterServer): SupportListCriteria? = get(server).criteria()

    fun clearResults() = states.values.forEach { it.result.clear() }

    fun clear() = states.values.forEach { it.clear() }
}

class ServerFilterState {
    val result = SupportListLastResult()

    @Volatile
    private var active: SupportListCriteria? = null

    private var generation = 0L

    fun criteria(): SupportListCriteria? = active

    @Synchronized
    fun clear() {
        generation++
        active = null
        result.clear()
    }

    @Synchronized
    fun request(): Long = ++generation

    @Synchronized
    fun offer(token: Long, build: SupportFilterBuild, switchesOn: () -> Boolean): Boolean {
        if (token != generation || !switchesOn()) return false
        val next = build.applied
        if (next != active) {
            active = next
            result.clear()
        }
        return true
    }
}

object SupportListFilterController {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watcher: Job? = null
    internal val watcherForTesting: Job? get() = watcher
    internal val passesForTesting = java.util.concurrent.atomic.AtomicInteger()

    @Volatile
    internal var buildForTesting: ((SupportPrefsCore) -> SupportFilterBuild)? = null

    @Synchronized
    fun init(context: Context, prefs: PrefsCore) {
        val app = context.applicationContext
        watcher?.cancel()
        SupportListFilterState.clear()
        watcher = scope.launch {
            try {
                if (!prefs.supportFilterMigrated.get()) {
                    SupportFilterMigration.run(prefs, SupportIdLookup.load(app))
                }
                ensureActive()
                SupportFilterToggleMigration.run(prefs, app.getString(R.string.support_filter_profile_migrated))
                ensureActive()
                prefs.prepareSupportFilters()
            } catch (e: Exception) {
                ensureActive()
                prefs.supportFilterInitFailed()
                Timber.w(e, "Support list filter: preferences unavailable")
                return@launch
            }
            for (server in SupportFilterServer.entries) {
                launch { watch(app, prefs.supportFilter(server)) }
            }
        }
    }

    private suspend fun watch(context: Context, filter: ActiveSupportFilter) = coroutineScope {
        val state = SupportListFilterState[filter.server]
        val signals = Channel<Boolean>(Channel.CONFLATED)
        val unregister = filter.watch { toggle ->
            if (isActive) {
                state.clear()
                signals.trySend(toggle)
            }
        }
        var running: Job? = null
        try {
            signals.trySend(true)
            for (toggle in signals) {
                ensureActive()
                running?.cancel()
                if (filter.enabled.get()) {
                    val token = state.request()
                    running = launch {
                        if (!toggle) delay(200)
                        val build = build(context, filter.conditions)
                        if (isActive) state.offer(token, build) { filter.enabled.get() }
                    }
                }
                passesForTesting.incrementAndGet()
            }
        } finally {
            unregister()
            signals.close()
        }
    }

    private fun build(context: Context, config: SupportPrefsCore): SupportFilterBuild = try {
        buildForTesting?.invoke(config)
            ?: buildSupportFilter(SupportFilterSettings.of(config), SupportIdLookup.load(context))
    } catch (e: Exception) {
        Timber.w(e, "Support list filter: criteria not built")
        SupportFilterBuild.Off
    }
}

fun PrefsCore.loadSupportFilter(profile: SupportFilterProfileCore, server: SupportFilterServer): Boolean {
    if (supportFilterStatus.value != SupportFilterStatus.Ready || profile.id !in supportFilterProfiles.get() ||
        !profile.scope.get().allows(server)
    ) {
        return false
    }
    supportFilter(server).load(profile.support, SupportFilterSource.Profile, profile.name.get())
    return true
}

object SupportFilterMigration {
    fun run(prefs: PrefsCore, lookup: SupportIdLookup): Boolean {
        if (prefs.supportFilterMigrated.get()) return false
        val servants = prefs.legacySupportFilterServants.get().mapNotNull { it.toLongOrNull() }.filter { it > 0 }
        val ces = prefs.legacySupportFilterCes.get().mapNotNull { it.toLongOrNull() }.filter { it > 0 }
        val manual = prefs.activeSupportFilter
        if (servants.isNotEmpty()) {
            manual.preferredServants.set(manual.preferredServants.get() + servants.map(lookup::servantEntry))
        }
        if (ces.isNotEmpty()) manual.preferredCEs.set(manual.preferredCEs.get() + ces.map(lookup::ceEntry))
        prefs.legacySupportFilterEnabled.resetToDefault()
        prefs.legacySupportFilterServants.resetToDefault()
        prefs.legacySupportFilterCes.resetToDefault()
        prefs.supportFilterMigrated.set(true)
        return true
    }
}

object SupportFilterToggleMigration {
    const val PROFILE_ID = "migrated"

    internal var stopAfterStepForTesting = Int.MAX_VALUE

    private class Stopped : RuntimeException()

    fun run(prefs: PrefsCore, profileName: String): Boolean {
        if (prefs.supportFilterToggleMigrated.get()) return false
        val key = PrefsCore.LEGACY_SUPPORT_LIST_FILTER_KEY
        val activeFile = prefs.activeSupportFilterFile
        val manualKnown = activeFile.contains(key)
        val manualOn = activeFile.getBoolean(key, false)
        val hasConditions = activeFile.all.keys.any { it != key }
        val configs = prefs.battleConfigList.get().map { prefs.forBattleConfig(it).sharedPrefs }
        val anyConfigOn = configs.any { it.getBoolean(key, false) }
        fun step(n: Int) {
            if (n >= stopAfterStepForTesting) throw Stopped()
        }

        if (hasConditions) {
            val profile = prefs.addSupportFilterProfile(profileName, PROFILE_ID)
            profile.support.copyConditionsFrom(prefs.activeSupportFilter)
            profile.commit()
            prefs.supportFilterSourceName.set(profileName)
            prefs.supportFilterSource.set(SupportFilterSource.Profile)
        }
        if (manualKnown) prefs.supportFilterOn.set(manualOn)
        if (manualOn || anyConfigOn) prefs.supportFilterFeature.set(true)
        prefs.commitMainFile()
        step(1)
        for (config in configs) {
            if (config.contains(key)) config.edit(commit = true) { remove(key) }
        }
        step(2)
        if (activeFile.contains(key)) activeFile.edit(commit = true) { remove(key) }
        step(3)
        prefs.supportFilterToggleMigrated.set(true)
        prefs.commitMainFile()
        return true
    }
}
