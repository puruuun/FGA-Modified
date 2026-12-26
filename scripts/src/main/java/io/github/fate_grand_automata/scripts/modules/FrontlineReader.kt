package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.entrypoints.AutoBattle
import io.github.fate_grand_automata.scripts.models.FieldSlot
import kotlin.time.Duration.Companion.milliseconds

internal class FrontlineReader(api: IFgoAutomataApi) : IFgoAutomataApi by api {
    private enum class Marker { Right, Left, Missing }

    private fun readFrame(): Map<FieldSlot, Marker>? {
        val battle = locations.battle
        if (!battle.screenCheckRegion.exists(images[Images.BattleScreen])) return null
        return FieldSlot.list.associateWith { slot ->
            when {
                battle.servantHpRight(slot).exists(images[Images.ServantExist], similarity = 0.70) -> Marker.Right
                battle.servantHpLeft(slot).exists(images[Images.ServantHpLeft], similarity = 0.80) -> Marker.Left
                else -> Marker.Missing
            }
        }
    }

    fun read(): Set<FieldSlot> {
        val first = useSameSnapIn { readFrame() }
        if (first != null && first.values.all { it == Marker.Right }) return first.keys

        200.milliseconds.wait()
        val second = useFreshSnapIn { readFrame() } ?: fail()
        val present = second.filter { (slot, marker) ->
            when {
                marker == Marker.Right -> true
                first?.get(slot) != marker -> fail()
                else -> marker == Marker.Left
            }
        }.keys
        if (present.isEmpty()) fail()
        return present
    }

    fun confirmSwap(expected: Set<FieldSlot>) {
        if (read() != expected) fail()
    }

    private fun fail(): Nothing = throw AutoBattle.BattleExitException(AutoBattle.ExitReason.FrontlineUnconfirmed)
}
