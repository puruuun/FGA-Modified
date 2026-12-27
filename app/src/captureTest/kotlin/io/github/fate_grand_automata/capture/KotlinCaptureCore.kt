package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.battlelog.BattleLogEntry
import io.github.fate_grand_automata.capture.CaptureTracker.battleInbox
import io.github.fate_grand_automata.capture.CaptureTracker.clockSeconds
import io.github.fate_grand_automata.capture.CaptureTracker.lock
import io.github.fate_grand_automata.capture.CaptureTracker.notifyRosterChanged
import io.github.fate_grand_automata.capture.CaptureTracker.outsideWork
import io.github.fate_grand_automata.capture.CaptureTracker.periodId
import io.github.fate_grand_automata.capture.CaptureTracker.publish
import io.github.fate_grand_automata.capture.CaptureTracker.publishOutside
import io.github.fate_grand_automata.capture.CaptureTracker.running
import io.github.fate_grand_automata.capture.CaptureTracker.scheduleSave
import io.github.fate_grand_automata.capture.CaptureTracker.stored
import io.github.fate_grand_automata.capture.CaptureTracker.warnOutside
import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.CaptureNames
import io.github.fate_grand_automata.scripts.capture.CapturedBattle
import io.github.fate_grand_automata.scripts.capture.ICaptureParser
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.scripts.capture.applyParsed
import io.github.fate_grand_automata.scripts.capture.finish
import io.github.fate_grand_automata.scripts.capture.parse
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

internal val CaptureTracker.rustParser: RustCaptureParser
    get() = referenceParser

private val referenceParser = RustCaptureParser(BuildConfig.NATIVE_READER, RustCaptureNative)

@Volatile private var selectedParser: ICaptureParser = referenceParser
internal var CaptureTracker.parser: ICaptureParser
    get() = selectedParser
    set(value) {
        selectedParser = value
    }

internal class KotlinCaptureCore : CaptureCore {
    private var runSession = CaptureRunSession { clockSeconds() }
    private var outsideDelegate = lazy { newOutside() }
    private val outside get() = outsideDelegate.value
    override val engineUnavailable get() = referenceParser.unavailable
    override val stateUnavailable = MutableStateFlow<CaptureEngineUnavailable?>(null).asStateFlow()

    override fun storage(): CaptureAccounts.Storage {
        runSession = CaptureRunSession { clockSeconds() }
        outsideDelegate = lazy { newOutside() }
        return KotlinStorage()
    }

    private fun newOutside() = CaptureOutsideSession(
        stored,
        OutsideLogRepository::add,
        { clockSeconds() },
        warn = { warnOutside() },
        periodId = { periodId() },
        publishEntries = ::publishOutside,
    )

    private fun runState() = runSession.accountId?.let(stored::stateOf) ?: runSession.expectedServer?.let(stored::state)

    override fun snapshot(userId: String?, query: EventQuery?): Pair<String, AccountState>? {
        val (id, resident) = synchronized(lock) {
            val id = userId ?: stored.currentId ?: return null
            if (id !in stored) return null
            id to stored.residentState(id)
        }
        return (resident ?: stored.readState(id))?.let { id to it }
    }

    override fun loadState(userId: String): AccountState? = snapshot(userId)?.second

    override fun load(directory: File) = outside.load(directory)
    override fun prefetch() {
        stored.state
        stored.currentServers.keys.forEach(stored::state)
    }
    override fun setRunning(running: Boolean) {
        runSession.setRunning(running, runState())
        outsideWork { outside.setRunning(running) }
    }
    override fun deleteOutsideEntry(id: String) = outside.deleteEntry(id)
    override fun clearOutsideEntries() = outside.clear()
    override fun outsideScriptStart(battle: Boolean, server: String) = outside.scriptStart(battle, server)
    override fun serviceStop() = outside.serviceStop()
    override fun startRun(server: String) {
        outsideWork { outside.scriptStart(battle = true, server = server) }
        runSession.start(running.value, stored.state(server), stored.currentId(server), server)
    }
    override fun endRunCollection() {
        outside.scriptEnd()
        runSession.stopCollection(runState())
    }
    override fun finishRun(): RunGains? {
        outside.scriptEnd()
        return runSession.finish(runState())
    }
    override fun finishRun(entry: BattleLogEntry): BattleLogEntry {
        outside.scriptEnd()
        val id = runSession.accountId
        val name = id?.let { stored.displayName(it) ?: "#$it" }
        val gains = runSession.finish(runState())
        return entry.copy(
            gains = gains?.withRunCount(entry.timesRan),
            accountId = id.takeIf { gains != null },
            accountName = name.takeIf { gains != null },
        )
    }
    override fun discardRun() {
        outside.scriptEnd()
        runSession.discard()
    }
    override fun clear() = outside.clear()
    override fun rename() = outside.publish()
    override fun delete(id: String) = outside.delete(id)

    override fun onGameResponse(target: String, payload: ByteArray, contentEncoding: String?) {
        if (CaptureNames.isAccountPath(target) || CaptureNames.server(target) == null) return
        val path = CaptureNames.path(target)
        val parsed = selectedParser.parse(target, payload, contentEncoding) ?: return
        val body = parsed.view
        synchronized(lock) {
            val previousCurrent = stored.currentId
            val previousServers = stored.currentServers
            val now = clockSeconds()
            stored.recordFriendFields(target, body, now)
            stored.recordSupportListShape(target, body, now)
            val rosterId = stored.friendTarget(target, body)
            val rosterChanged = rosterId != null && stored.applyFriends(rosterId, target, body, now)
            if (rosterChanged) notifyRosterChanged()
            if (rosterId != null &&
                (rosterChanged || stored.isUnsaved(rosterId) || stored.currentServers != previousServers)
            ) {
                publish()
                scheduleSave(rosterId)
            }
            val response = stored.apply(target, body, now, loadPrevious = !parsed.replacesAccount) {
                AccountState.applyParsed(it, target, parsed, now)
            } ?: return
            runSession.collect(target, body, response.previous, response.next, response.id)
            if (path == "battle/result" && runSession.collectingFor(response.id) &&
                (runSession.expectedServer == null || CaptureNames.server(target) == runSession.expectedServer)
            ) {
                battleInbox.add(CapturedBattle.parse(body, response.previous))
            }
            outsideWork { outside.collect(target, response) }
            publish()
            if (response.next !== response.previous || stored.currentId != previousCurrent ||
                stored.currentServers != previousServers || stored.isUnsaved(response.id)
            ) {
                scheduleSave(response.id)
            }
        }
    }
}
