package io.github.fate_grand_automata.prefs.core

object MasterSkillDelayMigration {
    fun run(done: Pref<Boolean>, legacyDelay: Pref<Int>, currentDelay: Pref<Int>): Boolean {
        if (done.get()) return false

        if (legacyDelay.isSet()) {
            if (currentDelay.isNotSet()) {
                currentDelay.set(legacyDelay.get().coerceIn(MASTER_SKILL_DELAY_MIN_MS, MASTER_SKILL_DELAY_MAX_MS))
            }
            legacyDelay.delete()
        }

        done.set(true)
        return true
    }
}
