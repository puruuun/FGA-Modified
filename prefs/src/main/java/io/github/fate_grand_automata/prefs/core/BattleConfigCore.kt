package io.github.fate_grand_automata.prefs.core

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import com.fredporciuncula.flow.preferences.Serializer
import io.github.fate_grand_automata.prefs.import
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.GameServers
import io.github.fate_grand_automata.scripts.enums.MaterialEnum

class BattleConfigCore private constructor(
    val id: String,
    private val _context: Context?,
    private val _sharedPrefs: SharedPreferences?,
    private val maker: PrefMaker
) {
    constructor(id: String, context: Context) : this(
        id = id,
        context = context,
        sharedPrefs = context.getSharedPreferences(id, Context.MODE_PRIVATE)
    )

    private constructor(
        id: String,
        context: Context,
        sharedPrefs: SharedPreferences
    ) : this(
        id = id,
        _context = context,
        _sharedPrefs = sharedPrefs,
        maker = PrefMaker(sharedPrefs)
    )

    val context: Context get() = requireNotNull(_context)
    val sharedPrefs: SharedPreferences get() = requireNotNull(_sharedPrefs)

    // A copy inside the app (export, then import) of a config the #695 migration has not reached yet would otherwise
    // carry the retired switch along; `.fga` files lose it in BattleConfigFile.decode.
    fun import(map: Map<String, *>) =
        sharedPrefs.edit {
            import(map - PrefsCore.LEGACY_SUPPORT_LIST_FILTER_KEY)
        }

    fun export(): Map<String, *> = sharedPrefs.all

    val name = maker.string("autoskill_name", "--")

    /** Folder the config is filed under in the config list and launcher. "" means no folder. */
    val folder = maker.string("battle_config_folder", "")
    val execution = ExecutionProfileCore(maker)
    val secondaryExecution = ExecutionProfileCore(maker, "secondary_")
    val tertiaryExecution = ExecutionProfileCore(maker, "tertiary_")
    fun executionProfile(index: Int): ExecutionProfileCore = when (index) {
        0 -> execution
        1 -> secondaryExecution
        2 -> tertiaryExecution
        else -> error("Invalid execution profile: $index")
    }
    val skillCommand get() = execution.skillCommand
    val cardPriority get() = execution.cardPriority
    val cardPrioritySplit get() = execution.cardPrioritySplit
    val cardPriorityStyle get() = execution.cardPriorityStyle
    val cardPriorityStyles get() = execution.cardPriorityStyles
    val servantCardPriority get() = execution.servantCardPriority
    val useServantPriority get() = execution.useServantPriority
    val useServantPriorities get() = execution.useServantPriorities
    val servantPriority get() = execution.servantPriority
    val rearrangeCards get() = execution.rearrangeCards
    val braveChains get() = execution.braveChains
    val useChainPriorities get() = execution.useChainPriorities
    val chainPriority get() = execution.chainPriority
    val cardSwapDetection = maker.bool("card_swap_detection")
    private val shuffle = ShuffleConfigCore(maker)
    val shuffleCards get() = shuffle.mode
    val shuffleCardsWave get() = shuffle.wave
    val spam = SpamConfigCore(maker).spam
    val commandStartMode = maker.enum("command_start_mode", CommandStartMode.Basic)
    val commandStartServant = maker.int("command_start_servant", 1)
    val commandStartCardCount = maker.int("command_start_card_count", 2)
    private val commandStartColours = CommandStartColoursCore(maker, "command_start_")
    val commandStartBuster get() = commandStartColours.buster
    val commandStartArts get() = commandStartColours.arts
    val commandStartQuick get() = commandStartColours.quick
    val commandStartCombineMode get() = commandStartColours.combineMode
    val commandStartMaxTurns = maker.int("command_start_max_turns", 0)
    val commandStartStunEnabled = maker.bool("command_start_stun", false)
    val commandStartStunTarget = maker.int("command_start_stun_target", 0)
    val secondaryStartEnabled = maker.bool("secondary_start_enabled")
    val secondaryStartServant = maker.int("secondary_start_servant", 2)
    val secondaryStartCardCount = maker.int("secondary_start_card_count", 2)
    private val secondaryStartColours = CommandStartColoursCore(maker, "secondary_start_")
    val secondaryStartBuster get() = secondaryStartColours.buster
    val secondaryStartArts get() = secondaryStartColours.arts
    val secondaryStartQuick get() = secondaryStartColours.quick
    val secondaryStartCombineMode get() = secondaryStartColours.combineMode
    val tertiaryStartEnabled = maker.bool("tertiary_start_enabled")
    val tertiaryStartServant = maker.int("tertiary_start_servant", 3)
    val tertiaryStartCardCount = maker.int("tertiary_start_card_count", 2)
    private val tertiaryStartColours = CommandStartColoursCore(maker, "tertiary_start_")
    val tertiaryStartBuster get() = tertiaryStartColours.buster
    val tertiaryStartArts get() = tertiaryStartColours.arts
    val tertiaryStartQuick get() = tertiaryStartColours.quick
    val tertiaryStartCombineMode get() = tertiaryStartColours.combineMode
    val bond = BondPrefsCore(maker)
    val notes = maker.string("autoskill_notes")

    val party = maker.stringAsInt("autoskill_party", -1)
    val materials = maker.stringSet("battle_config_mat").map(
        defaultValue = emptySet(),
        convert = {
            it
                .mapNotNull { mat ->
                    try {
                        enumValueOf<MaterialEnum>(mat)
                    } catch (e: Exception) {
                        null
                    }
                }
                .toSet()
        },
        reverse = {
            it
                .map { m -> m.name }
                .toSet()
        }
    )

    sealed class Server {
        class Set(val server: GameServer) : Server()
        object NotSet : Server()

        fun asGameServer() = when (this) {
            NotSet -> null
            is Set -> server
        }
    }

    val server = maker.serialized(
        "battle_config_server",
        serializer = object : Serializer<Server> {
            override fun deserialize(serialized: String) =
                try {
                    GameServers.deserialize(serialized)?.let { Server.Set(it) } ?: Server.NotSet
                } catch (e: Exception) {
                    Server.NotSet
                }

            override fun serialize(value: Server) =
                when (value) {
                    Server.NotSet -> ""
                    is Server.Set -> value.server.serialize()
                }
        },
        default = Server.NotSet
    )

    val support = SupportPrefsCore(maker)

    val autoChooseTarget = maker.bool("auto_choose_target")

    val addRaidTurnDelay = maker.bool("add_raid_delay")

    val raidTurnDelaySeconds = maker.stringAsInt("raid_delay_seconds", 3)

    val turnLimitRetreatEnabled = maker.bool("turn_limit_retreat_enabled")

    val turnLimitRetreatTurns = maker.stringAsInt("turn_limit_retreat_turns", 0)

    val turnLimitRetreatStopAfterStreak = maker.bool("turn_limit_retreat_stop_after_streak")

    /** Retreats in a row that stop the script when [turnLimitRetreatStopAfterStreak] is on (1-99). */
    val turnLimitRetreatStreakCount = maker.int(STREAK_COUNT_KEY, DEFAULT_STREAK_COUNT)

    companion object {
        const val STREAK_COUNT_KEY = "turn_limit_retreat_streak_count"
        const val DEFAULT_STREAK_COUNT = 3

        /**
         * Declared preference types keyed by SharedPreferences key, derived from [BattleConfigCore]'s
         * own [PrefMaker] definitions so validation stays in sync with the schema.
         */
        val prefTypes: Map<String, PrefType> by lazy {
            BattleConfigCore(
                id = "",
                _context = null,
                _sharedPrefs = null,
                maker = PrefMaker.schemaOnly()
            ).maker.types.toMap()
        }
    }
}
