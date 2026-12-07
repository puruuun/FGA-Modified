package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject

@ScriptScope
class CommandCodeReward @Inject constructor(
    api: IFgoAutomataApi
) : IFgoAutomataApi by api {
    var pending = false
        private set

    val isSupportedServer get() = prefs.gameServer.let { it is GameServer.Kr || it is GameServer.Jp }

    fun isRewardScreen() =
        isSupportedServer &&
            locations.resultCommandCodeRegion.exists(images[Images.CommandCodeLabel], similarity = 0.75)

    fun onReward() {
        locations.scriptArea.center.click()
        pending = true
    }

    fun isDetailAfterReward() = pending

    fun clear() {
        pending = false
    }
}
