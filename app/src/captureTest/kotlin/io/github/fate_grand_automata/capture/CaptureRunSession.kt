package io.github.fate_grand_automata.capture

import io.github.fate_grand_automata.scripts.capture.AccountState
import io.github.fate_grand_automata.scripts.capture.BattleGains
import io.github.fate_grand_automata.scripts.capture.RunGains
import io.github.fate_grand_automata.scripts.capture.add
import io.github.fate_grand_automata.scripts.capture.finish
import io.github.fate_grand_automata.scripts.capture.parse
import io.github.fate_grand_automata.scripts.capture.start
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.longOrNull

internal class CaptureRunSession(private val now: () -> Long = { System.currentTimeMillis() / 1000 }) {
    private var scriptActive = false
    private var running = false
    private var run: RunGains? = null
    private var endState: AccountState? = null
    private var questId: Long? = null
    var expectedServer: String? = null
        private set
    var accountId: String? = null
        private set

    fun collectingFor(id: String) = scriptActive && running && accountId == id

    fun start(vpnRunning: Boolean, state: AccountState?, currentId: String? = null, server: String? = null) {
        discard()
        scriptActive = true
        expectedServer = server
        accountId = currentId
        setRunning(vpnRunning, state)
    }

    fun setRunning(value: Boolean, state: AccountState?) {
        running = value
        if (scriptActive && value && run == null) run = RunGains.start(state)
        if (scriptActive && !value) endState = state
    }

    fun collect(
        target: String,
        body: JsonObject,
        previous: AccountState?,
        next: AccountState?,
        routedId: String? = null,
    ) {
        if (!scriptActive || !running) return
        val server = io.github.fate_grand_automata.scripts.capture.CaptureNames.server(target)
        if (expectedServer != null && server != expectedServer) return
        if (accountId == null) accountId = routedId
        if (accountId != routedId) return
        val path = io.github.fate_grand_automata.scripts.capture.CaptureNames.path(target)
        if (path == "battle/setup") {
            val updated = (body["cache"] as? JsonObject)?.get("updated") as? JsonObject
            questId = listOf("userQuest", "battle", "userBattle").firstNotNullOfOrNull { table ->
                ((updated?.get(table) as? JsonArray)?.firstOrNull() as? JsonObject)?.get("questId")
                    ?.let { (it as? JsonPrimitive)?.longOrNull }
            }
        }
        if (path == "battle/result") {
            BattleGains.parse(body, previous, now())?.let { battle ->
                run = run?.add(battle.copy(questId = battle.questId ?: questId))
            }
        }
        endState = next
    }

    fun finish(state: AccountState?): RunGains? {
        val result = run?.finish(if (scriptActive && running) state else endState)
        discard()
        return result
    }

    fun stopCollection(state: AccountState?) {
        if (running) endState = state
        scriptActive = false
        running = false
    }

    fun discard() {
        scriptActive = false
        running = false
        run = null
        endState = null
        questId = null
        expectedServer = null
        accountId = null
    }
}
