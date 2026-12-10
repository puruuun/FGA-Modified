package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.scripts.event.*
import io.github.fate_grand_automata.scripts.weekly.RouteQuest

internal object WalkFixtures {
    fun text(name: String) = checkNotNull(WalkFixtures::class.java.getResource("/event/walk/$name")).readText()

    fun textOrNull(name: String) = WalkFixtures::class.java.getResource("/event/walk/$name")?.readText()

    val war9169 by lazy { EventQuestParser.parseWar(text("war-9169-kr.json")) }
    val war9192 by lazy { EventQuestParser.parseWar(text("war-9192-kr.json")) }

}
