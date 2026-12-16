package io.github.fate_grand_automata.scripts.modules

import io.github.fate_grand_automata.scripts.enums.BraveChainEnum
import io.github.fate_grand_automata.scripts.enums.CardPrioritySplit
import io.github.fate_grand_automata.scripts.enums.CardPriorityStyle
import io.github.fate_grand_automata.scripts.enums.CommandStartMode
import io.github.fate_grand_automata.scripts.enums.ShuffleCardsEnum
import io.github.fate_grand_automata.scripts.models.AutoSkillAction
import io.github.fate_grand_automata.scripts.models.AutoSkillCommand
import io.github.fate_grand_automata.scripts.models.PerEntrySettings
import io.github.fate_grand_automata.scripts.prefs.IBattleConfig
import io.github.fate_grand_automata.scripts.prefs.IExecutionProfile

/** Why the servant face-card check is on. */
enum class FaceCardReasonKind {
    ServantStyle,
    ServantPriority,
    BraveChains,
    ChainPriority,
    NpMatchingShuffle,
    HakunoShuffle,
    CardCountStart,
}

/**
 * [entry] is the 0-based wave or turn entry where that applies. [profile] is the 0-based condition index. [turnSplit] tells whether the entry is a turn rather than a wave.
 */
data class FaceCardReason(
    val kind: FaceCardReasonKind,
    val entry: Int? = null,
    val profile: Int = 0,
    val turnSplit: Boolean = false,
)

data class FaceCardCheckDecision(val enabled: Boolean, val reason: FaceCardReason?) {
    /** A plain English line for the log, for example `face-card check: on (brave chains, entry 2)`. */
    fun toLogText(): String {
        if (!enabled || reason == null) return "face-card check: off"
        val name = when (reason.kind) {
            FaceCardReasonKind.ServantStyle -> "servant style"
            FaceCardReasonKind.ServantPriority -> "servant priority"
            FaceCardReasonKind.BraveChains -> "brave chains"
            FaceCardReasonKind.ChainPriority -> "chain priority"
            FaceCardReasonKind.NpMatchingShuffle -> "NP-matching shuffle"
            FaceCardReasonKind.HakunoShuffle -> "Hakuno shuffle"
            FaceCardReasonKind.CardCountStart -> "card-count start"
        }
        val entry = reason.entry?.let { ", entry ${it + 1}" } ?: ""
        val profile = when (reason.profile) {
            0 -> ""
            1 -> ", secondary"
            2 -> ", tertiary"
            else -> ", condition ${reason.profile + 1}"
        }
        return "face-card check: on ($name$entry$profile)"
    }
}

/**
 * Decides, once per script run, whether servant face cards have to be read. It is a pure function of the
 * battle config, shared by the battle ([ServantTracker]) and the battle config screen.
 */
object FaceCardCheckPolicy {
    /**
     * A stored Always counts as None while Chain Priority is hidden, as it did before the feature (#654). Shown, it
     * acts as With NP or Always, and both need the check.
     */
    fun braveChainsForCheck(stored: List<BraveChainEnum>, chainShown: Boolean) = if (chainShown) {
        stored
    } else {
        stored.map {
            ChainPriorityAvailability.effectiveBraveChain(it, chainShown = false, chainPriorityOn = false)
        }
    }

    /** The settings of one execution profile that matter to the decision, as stored (legacy values included). */
    data class ProfileInput(
        val skillCommand: String,
        /** Number of card priority entries. */
        val entryCount: Int,
        val prioritySplit: CardPrioritySplit,
        val legacyStyle: CardPriorityStyle,
        val styles: List<CardPriorityStyle>,
        val legacyServantPriority: Boolean,
        val servantPriorities: List<Boolean>,
        val braveChains: List<BraveChainEnum>,
        /** Chain Priority switch per entry; left empty while the feature is hidden. */
        val chainPriorities: List<Boolean> = emptyList(),
    ) {
        companion object {
            fun of(source: IExecutionProfile, chainShown: Boolean = ChainPriorityAvailability.SHOWN) = ProfileInput(
                skillCommand = source.skillCommand,
                entryCount = source.cardPriority.size,
                prioritySplit = source.cardPrioritySplit,
                legacyStyle = source.cardPriorityStyle,
                styles = source.cardPriorityStyles,
                legacyServantPriority = source.useServantPriority,
                servantPriorities = source.useServantPriorities,
                braveChains = braveChainsForCheck(source.braveChains, chainShown),
                chainPriorities = if (chainShown) source.useChainPriorities else emptyList(),
            )
        }
    }

    data class Input(
        val commandStartMode: CommandStartMode,
        val shuffleCards: ShuffleCardsEnum,
        val profiles: List<ProfileInput>,
    ) {
        companion object {
            fun of(config: IBattleConfig, chainShown: Boolean = ChainPriorityAvailability.SHOWN): Input {
                val cardCount = config.commandStartMode == CommandStartMode.CardCount
                val count = if (cardCount) config.commandStartConditions.size.coerceAtLeast(1) else 1
                return Input(
                    commandStartMode = config.commandStartMode,
                    shuffleCards = config.shuffleCards,
                    profiles = List(count) { index ->
                        ProfileInput.of(if (index == 0) config else config.executionProfile(index), chainShown)
                    },
                )
            }
        }
    }

    fun decide(config: IBattleConfig) = decide(Input.of(config))

    private fun profilesOf(input: Input): List<ProfileInput> =
        if (input.commandStartMode == CommandStartMode.CardCount) input.profiles else input.profiles.take(1)

    /**
     * Whether some entry of a profile this run can use has Chain Priority on. Only then are NP card types read,
     * which keeps every other run free of the extra reads and taps (#654).
     */
    fun usesChainPriority(input: Input): Boolean = profilesOf(input).any { profile ->
        val styles = PerEntrySettings.withLegacy(profile.styles, profile.legacyStyle)
        (0 until entryCount(profile)).any { entry ->
            PerEntrySettings.at(styles, entry, CardPriorityStyle.Affinity) != CardPriorityStyle.Servant &&
                PerEntrySettings.at(profile.chainPriorities, entry, false)
        }
    }

    fun decide(input: Input): FaceCardCheckDecision {
        val cardCount = input.commandStartMode == CommandStartMode.CardCount
        val profiles = profilesOf(input)

        fun on(reason: FaceCardReason) = FaceCardCheckDecision(true, reason)

        profiles.forEachIndexed { index, profile ->
            entryReason(profile, index)?.let { return on(it) }
        }
        if (input.shuffleCards == ShuffleCardsEnum.NoNPMatching) {
            return on(FaceCardReason(FaceCardReasonKind.NpMatchingShuffle))
        }
        profiles.forEachIndexed { index, profile ->
            if (hasHakunoShuffle(profile.skillCommand)) {
                return on(FaceCardReason(FaceCardReasonKind.HakunoShuffle, profile = index))
            }
        }
        if (cardCount) return on(FaceCardReason(FaceCardReasonKind.CardCountStart))
        return FaceCardCheckDecision(false, null)
    }

    private fun entryReason(profile: ProfileInput, index: Int): FaceCardReason? {
        val styles = PerEntrySettings.withLegacy(profile.styles, profile.legacyStyle)
        val flags = PerEntrySettings.withLegacy(profile.servantPriorities, profile.legacyServantPriority)
        val entries = entryCount(profile)
        val turnSplit = profile.prioritySplit == CardPrioritySplit.Turn

        fun reason(kind: FaceCardReasonKind, entry: Int) = FaceCardReason(kind, entry, index, turnSplit)

        for (entry in 0 until entries) {
            // A Servant-style entry ignores servant priority and brave chains; its face cards are read anyway.
            if (PerEntrySettings.at(styles, entry, CardPriorityStyle.Affinity) == CardPriorityStyle.Servant) {
                return reason(FaceCardReasonKind.ServantStyle, entry)
            }
            if (PerEntrySettings.at(flags, entry, false)) {
                return reason(FaceCardReasonKind.ServantPriority, entry)
            }
            if (PerEntrySettings.at(profile.braveChains, entry, BraveChainEnum.None) != BraveChainEnum.None) {
                return reason(FaceCardReasonKind.BraveChains, entry)
            }
            if (PerEntrySettings.at(profile.chainPriorities, entry, false)) {
                return reason(FaceCardReasonKind.ChainPriority, entry)
            }
        }
        return null
    }

    // The last value of every per-entry list repeats, so visiting each position covers every entry.
    private fun entryCount(profile: ProfileInput) = maxOf(
        1,
        profile.entryCount,
        profile.styles.size,
        profile.servantPriorities.size,
        profile.braveChains.size,
        profile.chainPriorities.size,
    )

    private fun hasHakunoShuffle(command: String): Boolean = runCatching {
        AutoSkillCommand.parse(command).stages.any { turns ->
            turns.any { actions -> actions.any { it is AutoSkillAction.ShuffleUntil } }
        }
    }.getOrDefault(false)
}
