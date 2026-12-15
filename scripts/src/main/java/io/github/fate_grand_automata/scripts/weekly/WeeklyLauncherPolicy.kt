package io.github.fate_grand_automata.scripts.weekly

// docs/design/0009-weekly-mission-route.md
enum class ListSearchDirection {
    Down,
    Up,
    ;

    fun fingerY(start: Int, end: Int): Pair<Int, Int> =
        if (this == Down) maxOf(start, end) to minOf(start, end) else minOf(start, end) to maxOf(start, end)
}

object WeeklyCandidateSettings {
    fun chapterKey(server: String, war: Int) = "$server:war:$war"
    fun questKey(server: String, quest: Int) = "$server:quest:$quest"
    fun candidates(server: String, quests: List<RouteQuest>, disabled: Set<String>) = quests.filter {
        it.warId !in WeeklyRouteSolver.EXCLUDED_WARS &&
            chapterKey(server, it.warId) !in disabled && questKey(server, it.id) !in disabled
    }
}

object WeeklyLauncherPolicy {
    enum class Action { Battle, Weekly, Empty }
    fun offered(featureEnabled: Boolean, useShizuku: Boolean, jpOrKr: Boolean): Boolean =
        featureEnabled && !useShizuku && jpOrKr
    fun action(panelOpen: Boolean, counts: List<Int>, probe: Boolean = false): Action = when {
        !panelOpen -> Action.Battle
        probe || counts.any { it > 0 } -> Action.Weekly
        else -> Action.Empty
    }
    fun weekly(panelOpen: Boolean, positiveRouteCounts: List<Int>, probe: Boolean = false): Boolean =
        action(panelOpen, positiveRouteCounts, probe) == Action.Weekly
}
