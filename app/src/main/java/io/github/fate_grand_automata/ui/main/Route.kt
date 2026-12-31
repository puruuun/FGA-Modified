package io.github.fate_grand_automata.ui.main

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/** The destinations of the [FgaApp] navigation graph. */
sealed interface Route : NavKey {
    /**
     * The screens that edit one battle config.
     *
     * [BattleConfig.ID_ARG] also names the `Intent` extra `SkillMakerActivity` is launched with,
     * since that's a separate Activity outside the nav graph.
     */
    sealed interface BattleConfig : Route {
        val id: String

        companion object {
            const val ID_ARG = "id"
            const val PROFILE_ARG = "profile"
        }
    }

    @Serializable
    data object Home : Route

    @Serializable
    data object Onboarding : Route

    @Serializable
    data object BattleConfigList : Route

    @Serializable
    data object MoreOptions : Route

    @Serializable
    data object Settings : Route

    @Serializable
    data object Help : Route

    @Serializable
    data object Logs : Route

    @Serializable
    data object Tools : Route

    @Serializable
    data object ScriptManagement : Route

    @Serializable
    data class EventProgress(val eventId: Int = 0, val userId: String? = null) : Route

    @Serializable
    data class AccountDashboard(val userId: String) : Route

    @Serializable
    data class AccountArchive(val userId: String? = null) : Route

    @Serializable
    data object WeeklyRouteSettings : Route

    @Serializable
    data object WidgetSettings : Route

    @Serializable
    data object UpdateSettings : Route

    @Serializable
    data object GainsTracker : Route

    @Serializable
    data class FriendManager(val userId: String? = null) : Route

    @Serializable
    data object FineTune : Route

    @Serializable
    data object SupportListFilter : Route

    @Serializable
    data class SupportFilterProfile(val id: String) : Route

    @Serializable
    data object AddedFeatureTuning : Route

    @Serializable
    data object License : Route

    @Serializable
    data object HomeSettings : Route

    @Serializable
    data class BattleConfigItem(override val id: String) : BattleConfig

    @Serializable
    data class CardPriority(override val id: String, val profileIndex: Int = 0) : BattleConfig

    @Serializable
    data class PreferredSupport(override val id: String) : BattleConfig

    @Serializable
    data class Spam(override val id: String) : BattleConfig
}
