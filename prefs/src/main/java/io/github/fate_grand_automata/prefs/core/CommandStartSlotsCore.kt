package io.github.fate_grand_automata.prefs.core

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.fate_grand_automata.scripts.models.CommandStartCondition
import io.github.fate_grand_automata.scripts.models.CommandStartLine
import io.github.fate_grand_automata.scripts.models.CommandStartLines
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine

// owner 2026-12-16, docs/design/0035-command-start-conditions.md
class ConditionSlotCore(maker: PrefMaker, val index: Int) {
    val conditionPrefix = when (index) {
        0 -> "command_start_"
        1 -> "secondary_start_"
        2 -> "tertiary_start_"
        else -> "condition_${index}_start_"
    }
    val profilePrefix = when (index) {
        0 -> ""
        1 -> "secondary_"
        2 -> "tertiary_"
        else -> "condition_${index}_"
    }
    val servant = maker.int(conditionPrefix + "servant", if (index in 0..2) index + 1 else 1)
    val cardCount = maker.int(conditionPrefix + "card_count", 2)
    val colours = CommandStartColoursCore(maker, conditionPrefix)
    val lines = maker.string(conditionPrefix + "lines")
    val profile = ExecutionProfileCore(maker, profilePrefix)

    fun lineList(): List<CommandStartLine> = if (lines.isSet()) {
        CommandStartLines.parse(lines.get())
    } else {
        CommandStartLines.fromLegacy(
            cardCount.get(),
            colours.buster.get(),
            colours.arts.get(),
            colours.quick.get(),
        )
    }

    fun condition() = CommandStartCondition(servant.get().coerceIn(1..3), lineList(), colours.combineMode.get())
}

class CommandStartSlotsCore(private val maker: PrefMaker) {
    val preCommand = maker.string(PRE_COMMAND_KEY)
    private val countPref = maker.int(COUNT_KEY, 0)
    private val secondaryEnabled = maker.bool(SECONDARY_ENABLED_KEY)
    private val tertiaryEnabled = maker.bool(TERTIARY_ENABLED_KEY)
    private val slots = mutableMapOf<Int, ConditionSlotCore>()

    init {
        repeat(3) { slot(it) }
    }

    private val prefs: SharedPreferences get() = maker.prefs

    fun slot(index: Int): ConditionSlotCore = slots.getOrPut(index) { ConditionSlotCore(maker, index) }

    private fun derivedCount(secondary: Boolean, tertiary: Boolean) =
        1 + (if (secondary) 1 else 0) + (if (secondary && tertiary) 1 else 0)

    private fun effectiveCount(stored: Int?, secondary: Boolean, tertiary: Boolean): Int {
        val cap = when {
            !secondary -> 1
            !tertiary -> 2
            else -> Int.MAX_VALUE
        }
        return minOf(stored?.coerceAtLeast(1) ?: derivedCount(secondary, tertiary), cap)
    }

    val count: Int
        get() = effectiveCount(
            countPref.get().takeIf { countPref.isSet() },
            secondaryEnabled.get(),
            tertiaryEnabled.get(),
        )

    fun countFlow(): Flow<Int> = combine(
        countPref.asFlow(),
        secondaryEnabled.asFlow(),
        tertiaryEnabled.asFlow(),
    ) { stored, secondary, tertiary ->
        effectiveCount(stored.takeIf { countPref.isSet() }, secondary, tertiary)
    }

    fun conditions(): List<CommandStartCondition> = (0 until count).map { slot(it).condition() }

    private fun slotKeys(index: Int): List<Map.Entry<String, PrefType>> {
        val schema = PrefMaker.schemaOnly()
        ConditionSlotCore(schema, index)
        return schema.types.entries.toList()
    }

    private fun read(index: Int): List<Any?> {
        val all = prefs.all
        val servantKey = slot(index).conditionPrefix + "servant"
        return slotKeys(index).map { if (it.key == servantKey) slot(index).servant.get() else all[it.key] }
    }

    private fun SharedPreferences.Editor.write(index: Int, values: List<Any?>) {
        slotKeys(index).forEachIndexed { position, entry ->
            when (val value = values[position]) {
                null -> remove(entry.key)
                is String -> putString(entry.key, value)
                is Int -> putInt(entry.key, value)
                is Boolean -> putBoolean(entry.key, value)
                is Collection<*> -> putStringSet(entry.key, value.map { it.toString() }.toSet())
            }
        }
    }

    private fun SharedPreferences.Editor.writeCount(count: Int) {
        putInt(COUNT_KEY, count)
        putBoolean(SECONDARY_ENABLED_KEY, count >= 2)
        putBoolean(TERTIARY_ENABLED_KEY, count >= 3)
    }

    private fun blank(index: Int) = List(slotKeys(index).size) { null }

    fun add() {
        val last = count
        prefs.edit {
            write(last, blank(last))
            putInt(slot(last).conditionPrefix + "servant", 1)
            putString(slot(last).conditionPrefix + "lines", "Any>=2")
            writeCount(last + 1)
        }
    }

    fun copy(index: Int) {
        val last = count
        require(index in 0 until last)
        val values = read(index)
        prefs.edit {
            write(last, values)
            writeCount(last + 1)
        }
    }

    fun delete(index: Int) {
        val total = count
        require(index in 0 until total && total > 1)
        val values = (0 until total).map { read(it) }
        prefs.edit {
            for (slot in index until total - 1) write(slot, values[slot + 1])
            write(total - 1, blank(total - 1))
            writeCount(total - 1)
        }
    }

    fun move(from: Int, to: Int) {
        val total = count
        require(from in 0 until total && to in 0 until total)
        if (from == to) return
        val values = (0 until total).map { read(it) }.toMutableList()
        values.add(to, values.removeAt(from))
        prefs.edit {
            values.forEachIndexed { slot, slotValues -> write(slot, slotValues) }
            writeCount(total)
        }
    }

    companion object {
        const val COUNT_KEY = "command_start_condition_count"
        const val PRE_COMMAND_KEY = "command_start_pre_cmd"
        const val SECONDARY_ENABLED_KEY = "secondary_start_enabled"
        const val TERTIARY_ENABLED_KEY = "tertiary_start_enabled"
    }
}
