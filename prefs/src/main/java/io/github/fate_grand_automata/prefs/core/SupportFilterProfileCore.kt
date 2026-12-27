package io.github.fate_grand_automata.prefs.core

import android.content.SharedPreferences
import androidx.core.content.edit
import io.github.fate_grand_automata.scripts.enums.GameServer

class SupportFilterProfileCore(val id: String, internal val sharedPrefs: SharedPreferences) {
    private val maker = PrefMaker(sharedPrefs)

    val name = maker.string("support_filter_profile_name", "")
    val scope = maker.enum("support_filter_profile_server", SupportFilterScope.All)

    val support = SupportPrefsCore(maker)

    fun commit() = sharedPrefs.edit(commit = true) { }
}

enum class SupportFilterSource {
    None,
    Config,
    Profile,
}

enum class SupportFilterServer(val game: GameServer) {
    KR(GameServer.Kr),
    JP(GameServer.Jp.Original),
    ;

    companion object {
        fun forGame(server: GameServer) = entries.firstOrNull { it.game == server }
    }
}

enum class SupportFilterScope(val server: SupportFilterServer?) {
    All(null),
    KR(SupportFilterServer.KR),
    JP(SupportFilterServer.JP),
    ;

    fun allows(target: SupportFilterServer): Boolean = server == null || server == target
}
