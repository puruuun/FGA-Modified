package io.github.fate_grand_automata.scripts

import io.github.fate_grand_automata.SupportImageKind
import io.github.fate_grand_automata.scripts.enums.GameServer
import io.github.fate_grand_automata.scripts.enums.MaterialEnum
import io.github.lib_automata.Pattern

interface IImageLoader {
    operator fun get(img: Images, gameServer: GameServer? = null): Pattern

    /** Whether [gameServer] has its own file for [img]; otherwise [get] serves the En file for it. */
    fun hasOwnImage(img: Images, gameServer: GameServer): Boolean

    fun loadSupportPattern(kind: SupportImageKind, name: String): List<Pattern>

    fun loadMaterial(material: MaterialEnum): Pattern

    fun clearImageCache()

    fun clearSupportCache()
}
