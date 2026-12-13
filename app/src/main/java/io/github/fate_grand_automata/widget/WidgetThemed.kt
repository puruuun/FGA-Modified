package io.github.fate_grand_automata.widget

import android.content.Context
import android.os.Build
import android.widget.RemoteViews
import androidx.annotation.ColorInt
import androidx.core.content.ContextCompat
import io.github.fate_grand_automata.scripts.capture.NameLegibility
import io.github.fate_grand_automata.scripts.capture.PlayerName

// #915
internal fun dominantNameColor(name: String): Int? {
    val counts = LinkedHashMap<Int?, Int>()
    PlayerName.segments(name).forEach { segment ->
        val visible = segment.text.count { !it.isWhitespace() }
        if (visible > 0) counts[segment.argb] = (counts[segment.argb] ?: 0) + visible
    }
    return counts.entries.maxWithOrNull(compareBy({ it.value }, { if (it.key != null) 1 else 0 }))?.key
}

internal data class NameColors(@param:ColorInt val day: Int, @param:ColorInt val night: Int?)

internal fun nameColors(context: Context, rawName: String, palette: WidgetPalette): NameColors {
    val tag = dominantNameColor(rawName)
    fun colorOn(p: WidgetPalette): Int {
        val surface = ContextCompat.getColor(context, p.surface)
        return if (tag == null) ContextCompat.getColor(context, p.onSurface) else NameLegibility.readable(tag, surface)
    }
    return NameColors(colorOn(palette), palette.night?.let { colorOn(it) })
}

internal fun RemoteViews.setThemedColor(
    context: Context,
    viewId: Int,
    method: String,
    palette: WidgetPalette,
    select: (WidgetPalette) -> Int,
) {
    val day = ContextCompat.getColor(context, select(palette))
    val night = palette.night?.let { ContextCompat.getColor(context, select(it)) }
    setColorPair(viewId, method, day, night)
}

internal fun RemoteViews.setColorPair(viewId: Int, method: String, @ColorInt day: Int, @ColorInt night: Int?) {
    if (night != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        setColorInt(viewId, method, day, night)
    } else {
        setInt(viewId, method, day)
    }
}

internal fun RemoteViews.setNameColor(context: Context, viewId: Int, rawName: String, palette: WidgetPalette) {
    val colors = nameColors(context, rawName, palette)
    setColorPair(viewId, "setTextColor", colors.day, colors.night)
}

internal fun RemoteViews.setThemedText(
    context: Context,
    viewId: Int,
    palette: WidgetPalette,
    select: (WidgetPalette) -> Int,
) = setThemedColor(context, viewId, "setTextColor", palette, select)

internal fun RemoteViews.setThemedFilter(
    context: Context,
    viewId: Int,
    palette: WidgetPalette,
    select: (WidgetPalette) -> Int,
) = setThemedColor(context, viewId, "setColorFilter", palette, select)
