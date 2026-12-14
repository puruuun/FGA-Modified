package io.github.fate_grand_automata.imaging

import android.view.Surface
import io.github.lib_automata.Size

interface ResizableScreenMirror : ScreenMirror {
    val density: Int

    val canResize: Boolean

    fun resize(size: Size, density: Int, surface: Surface)

    fun rendersInto(surface: Surface): Boolean
}
