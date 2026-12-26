package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.models.FieldSlot
import kotlin.time.Duration.Companion.milliseconds

internal class FrontlineReader(api: IFgoAutomataApi) : IFgoAutomataApi by api {
    private fun readFrame(slots: List<FieldSlot>): Set<FieldSlot>? {
        val battle = locations.battle
        if (!battle.screenCheckRegion.exists(images[Images.BattleScreen])) return null
        val present = slots.filterTo(mutableSetOf()) {
            battle.servantHpRight(it).exists(images[Images.ServantExist], similarity = 0.70)
        }
        return slots.filterTo(present) {
            it !in present && battle.servantHpLeft(it).exists(images[Images.ServantHpLeft], similarity = 0.70)
        }
    }

    fun read(slots: List<FieldSlot>): Set<FieldSlot>? {
        val first = useSameSnapIn { readFrame(slots) }
        if (first?.size == slots.size) return first

        200.milliseconds.wait()
        val retry = useFreshSnapIn { readFrame(slots - first.orEmpty()) } ?: return first
        return first.orEmpty() + retry
    }
}
