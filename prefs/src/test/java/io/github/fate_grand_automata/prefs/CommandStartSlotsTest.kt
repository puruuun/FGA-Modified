package io.github.fate_grand_automata.prefs

import android.content.SharedPreferences
import assertk.assertThat
import assertk.assertions.isEqualTo
import io.github.fate_grand_automata.prefs.core.BattleConfigCore
import io.github.fate_grand_automata.prefs.core.CommandStartSlotsCore
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.scripts.enums.CommandStartCombineMode
import io.github.fate_grand_automata.scripts.models.CommandStartLines
import kotlin.test.Test

class CommandStartSlotsTest {
    private fun slots(store: MemoryPrefs) = CommandStartSlotsCore(PrefMaker(store))

    private fun lines(text: String) = CommandStartLines.parse(text)

    @Test
    fun `a config without the new keys reads its count and lines from the old fields`() {
        val store = MemoryPrefs()
        store.data["secondary_start_enabled"] = true
        store.data["command_start_card_count"] = 3
        store.data["secondary_start_card_count"] = 0
        store.data["secondary_start_arts"] = 2
        val slots = slots(store)
        assertThat(slots.count).isEqualTo(2)
        assertThat(slots.conditions().map { it.lines }).isEqualTo(listOf(lines("Any>=3"), lines("A>=2")))
        assertThat(slots.conditions().map { it.position }).isEqualTo(listOf(1, 2))
    }

    @Test
    fun `a third condition needs the second one on to be counted`() {
        val store = MemoryPrefs()
        store.data["tertiary_start_enabled"] = true
        assertThat(slots(store).count).isEqualTo(1)
        store.data["secondary_start_enabled"] = true
        assertThat(slots(store).count).isEqualTo(3)
    }

    @Test
    fun `adding conditions writes the count and keeps the old enabled keys in step`() {
        val store = MemoryPrefs()
        val slots = slots(store)
        repeat(3) { slots.add() }
        assertThat(slots.count).isEqualTo(4)
        assertThat(store.data["command_start_condition_count"]).isEqualTo(4)
        assertThat(store.data["secondary_start_enabled"]).isEqualTo(true)
        assertThat(store.data["tertiary_start_enabled"]).isEqualTo(true)
        assertThat(store.data["condition_3_start_servant"]).isEqualTo(1)
        assertThat(store.data["condition_3_start_lines"]).isEqualTo("Any>=2")
        assertThat(slots.conditions()[3].lines).isEqualTo(lines("Any>=2"))
    }

    @Test
    fun `condition keys beyond the third use their own prefixes for the command and priority`() {
        val store = MemoryPrefs()
        val slots = slots(store)
        repeat(3) { slots.add() }
        slots.slot(3).profile.skillCommand.set("abc")
        slots.slot(3).lines.set("B>=1;Q<=0")
        assertThat(store.data["condition_3_autoskill_cmd"]).isEqualTo("abc")
        assertThat(slots.conditions()[3].lines).isEqualTo(lines("B>=1;Q<=0"))
        assertThat(slots.slot(0).profile.skillCommand.get()).isEqualTo("")
    }

    @Test
    fun `writing lines leaves the old fields alone`() {
        val store = MemoryPrefs()
        store.data["command_start_card_count"] = 4
        val slots = slots(store)
        slots.slot(0).lines.set("Q<=0")
        assertThat(store.data["command_start_card_count"]).isEqualTo(4)
        assertThat(slots.conditions()[0].lines).isEqualTo(lines("Q<=0"))
    }

    private fun threeSlots(): Pair<MemoryPrefs, CommandStartSlotsCore> {
        val store = MemoryPrefs()
        val slots = slots(store)
        repeat(2) { slots.add() }
        listOf("a", "b", "c").forEachIndexed { index, command ->
            slots.slot(index).profile.skillCommand.set(command)
            slots.slot(index).lines.set("Any>=${index + 1}")
            slots.slot(index).servant.set(3 - index)
            slots.slot(index).colours.combineMode.set(
                if (index == 1) CommandStartCombineMode.Or else CommandStartCombineMode.And,
            )
        }
        return store to slots
    }

    @Test
    fun `deleting a middle condition pulls the later ones forward and clears the last slot`() {
        val (store, slots) = threeSlots()
        slots.delete(1)
        assertThat(slots.count).isEqualTo(2)
        assertThat(slots.slot(0).profile.skillCommand.get()).isEqualTo("a")
        assertThat(slots.slot(1).profile.skillCommand.get()).isEqualTo("c")
        assertThat(slots.conditions().map { it.lines }).isEqualTo(listOf(lines("Any>=1"), lines("Any>=3")))
        assertThat(slots.conditions().map { it.position }).isEqualTo(listOf(3, 1))
        assertThat(store.data.containsKey("tertiary_autoskill_cmd")).isEqualTo(false)
        assertThat(store.data.containsKey("tertiary_start_lines")).isEqualTo(false)
        assertThat(store.data["secondary_start_enabled"]).isEqualTo(true)
        assertThat(store.data["tertiary_start_enabled"]).isEqualTo(false)
    }

    @Test
    fun `moving a condition carries its command priority and lines together`() {
        val (_, slots) = threeSlots()
        slots.move(0, 1)
        assertThat(slots.slot(0).profile.skillCommand.get()).isEqualTo("b")
        assertThat(slots.slot(1).profile.skillCommand.get()).isEqualTo("a")
        assertThat(slots.conditions().map { it.lines }).isEqualTo(
            listOf(lines("Any>=2"), lines("Any>=1"), lines("Any>=3")),
        )
        assertThat(slots.conditions().map { it.combine }).isEqualTo(
            listOf(CommandStartCombineMode.Or, CommandStartCombineMode.And, CommandStartCombineMode.And),
        )
        assertThat(slots.count).isEqualTo(3)
    }

    @Test
    fun `copying a condition appends an equal one with its command`() {
        val (_, slots) = threeSlots()
        slots.copy(0)
        assertThat(slots.count).isEqualTo(4)
        assertThat(slots.slot(3).profile.skillCommand.get()).isEqualTo("a")
        assertThat(slots.conditions()[3]).isEqualTo(slots.conditions()[0])
    }

    private fun legacyThree(): Pair<MemoryPrefs, CommandStartSlotsCore> {
        val store = MemoryPrefs()
        store.data["secondary_start_enabled"] = true
        store.data["tertiary_start_enabled"] = true
        return store to slots(store)
    }

    @Test
    fun `copying a condition whose target was never saved keeps the shown target`() {
        val store = MemoryPrefs()
        val slots = slots(store)
        slots.copy(0)
        assertThat(slots.conditions().map { it.position }).isEqualTo(listOf(1, 1))
    }

    @Test
    fun `moving conditions with unsaved targets keeps each target`() {
        val (_, slots) = legacyThree()
        assertThat(slots.conditions().map { it.position }).isEqualTo(listOf(1, 2, 3))
        slots.move(0, 1)
        assertThat(slots.conditions().map { it.position }).isEqualTo(listOf(2, 1, 3))
        slots.move(1, 0)
        assertThat(slots.conditions().map { it.position }).isEqualTo(listOf(1, 2, 3))
        slots.move(2, 1)
        assertThat(slots.conditions().map { it.position }).isEqualTo(listOf(1, 3, 2))
    }

    @Test
    fun `deleting the first of three conditions with unsaved targets keeps the others targets`() {
        val (_, slots) = legacyThree()
        slots.delete(0)
        assertThat(slots.conditions().map { it.position }).isEqualTo(listOf(2, 3))
    }

    @Test
    fun `copying a later condition with an unsaved target keeps its target`() {
        val (_, slots) = legacyThree()
        slots.copy(2)
        assertThat(slots.conditions().map { it.position }).isEqualTo(listOf(1, 2, 3, 3))
    }

    @Test
    fun `old switched off flags win over the stored count`() {
        val store = MemoryPrefs()
        store.data["command_start_condition_count"] = 3
        store.data["secondary_start_enabled"] = true
        store.data["tertiary_start_enabled"] = false
        assertThat(slots(store).count).isEqualTo(2)
        store.data["secondary_start_enabled"] = false
        store.data["tertiary_start_enabled"] = true
        assertThat(slots(store).count).isEqualTo(1)
        store.data["secondary_start_enabled"] = true
        store.data["tertiary_start_enabled"] = true
        store.data["command_start_condition_count"] = 4
        assertThat(slots(store).count).isEqualTo(4)
    }

    @Test
    fun `a new condition does not inherit values left behind by a switched off old one`() {
        val store = MemoryPrefs()
        store.data["tertiary_start_card_count"] = 5
        store.data["tertiary_start_servant"] = 2
        store.data["tertiary_autoskill_cmd"] = "old"
        val slots = slots(store)
        repeat(2) { slots.add() }
        assertThat(slots.slot(2).profile.skillCommand.get()).isEqualTo("")
        assertThat(slots.conditions()[2].position).isEqualTo(1)
        assertThat(slots.conditions()[2].lines).isEqualTo(lines("Any>=2"))
        assertThat(store.data.containsKey("tertiary_start_card_count")).isEqualTo(false)
    }

    @Test
    fun `stored out of range values are bounded`() {
        val store = MemoryPrefs()
        store.data["command_start_servant"] = 99
        store.data["command_start_card_count"] = 99
        store.data["command_start_buster"] = -4
        val condition = slots(store).conditions().single()
        assertThat(condition.position).isEqualTo(3)
        assertThat(condition.lines).isEqualTo(lines("Any>=5"))
    }

    @Test
    fun `an old export imports and a new export round trips through the file format`() {
        val old = MemoryPrefs()
        old.edit().also {
            it.import(
                BattleConfigFile.decode(
                    """{"command_start_mode":"CardCount","command_start_card_count":3,"secondary_start_enabled":true,"secondary_start_buster":2}""",
                ),
            )
        }.apply()
        assertThat(slots(old).conditions().map { it.lines }).isEqualTo(listOf(lines("Any>=3"), lines("Any>=2;B>=2")))

        val (store, source) = threeSlots()
        source.add()
        source.slot(3).profile.skillCommand.set("d")
        source.preCommand.set("x")
        val copy = MemoryPrefs()
        copy.edit().also { it.import(BattleConfigFile.decode(BattleConfigFile.encode(store.all))) }.apply()
        val target = slots(copy)
        assertThat(target.count).isEqualTo(4)
        assertThat(target.conditions()).isEqualTo(source.conditions())
        assertThat(target.slot(3).profile.skillCommand.get()).isEqualTo("d")
        assertThat(target.preCommand.get()).isEqualTo("x")
    }

    @Test
    fun `the schema knows the new keys so a wrong type in an imported file is refused`() {
        val types = BattleConfigCore.prefTypes
        assertThat(
            types["command_start_condition_count"],
        ).isEqualTo(io.github.fate_grand_automata.prefs.core.PrefType.Int)
        assertThat(types["command_start_pre_cmd"]).isEqualTo(io.github.fate_grand_automata.prefs.core.PrefType.String)
        assertThat(types["secondary_start_lines"]).isEqualTo(io.github.fate_grand_automata.prefs.core.PrefType.String)
    }

    private class MemoryPrefs : SharedPreferences {
        val data = mutableMapOf<String, Any?>()
        override fun getAll(): MutableMap<String, *> = data.toMutableMap()
        override fun getString(key: String?, defValue: String?) = data[key] as? String ?: defValue
        override fun getInt(key: String?, defValue: Int) = data[key] as? Int ?: defValue
        override fun getLong(key: String?, defValue: Long) = data[key] as? Long ?: defValue
        override fun getFloat(key: String?, defValue: Float) = data[key] as? Float ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean) = data[key] as? Boolean ?: defValue

        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, defValues: MutableSet<String>?) =
            (data[key] as? Set<String>)?.toMutableSet() ?: defValues
        override fun contains(key: String?) = data.containsKey(key)
        override fun registerOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) {}
        override fun unregisterOnSharedPreferenceChangeListener(
            listener: SharedPreferences.OnSharedPreferenceChangeListener?,
        ) {}
        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val changes = mutableMapOf<String, Any?>()
            private var clear = false
            private fun put(key: String?, value: Any?): SharedPreferences.Editor {
                changes[checkNotNull(key)] = value
                return this
            }
            override fun putString(key: String?, value: String?) = put(key, value)
            override fun putStringSet(key: String?, values: MutableSet<String>?) = put(key, values?.toSet())
            override fun putInt(key: String?, value: Int) = put(key, value)
            override fun putLong(key: String?, value: Long) = put(key, value)
            override fun putFloat(key: String?, value: Float) = put(key, value)
            override fun putBoolean(key: String?, value: Boolean) = put(key, value)
            override fun remove(key: String?) = put(key, null)
            override fun clear(): SharedPreferences.Editor {
                clear = true
                return this
            }
            override fun commit(): Boolean {
                apply()
                return true
            }
            override fun apply() {
                if (clear) data.clear()
                for ((key, value) in changes) if (value == null) data.remove(key) else data[key] = value
            }
        }
    }
}
