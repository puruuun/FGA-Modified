package io.github.fate_grand_automata.widget

import android.content.Context
import android.content.SharedPreferences
import android.content.res.Configuration
import android.os.Build
import androidx.annotation.ColorRes
import androidx.annotation.DrawableRes
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.PrefMaker
import io.github.fate_grand_automata.prefs.core.WidgetDisplayStyle
import io.github.fate_grand_automata.prefs.core.WidgetTheme

data class WidgetSettings(
    val theme: WidgetTheme = WidgetTheme.System,
    val transparencyPercent: Int = 0,
    val showLogButton: Boolean = true,
    val displayStyle: WidgetDisplayStyle = WidgetDisplayStyle.OneAccount,
    val showServiceButton: Boolean = true,
    val showServer: Boolean = false,
) {
    companion object {
        const val TRANSPARENCY_STEP = 10
    }
}

fun loadWidgetSettings(context: Context): WidgetSettings =
    readWidgetSettings(context.getSharedPreferences("${context.packageName}_preferences", Context.MODE_PRIVATE))

internal fun readWidgetSettings(prefs: SharedPreferences): WidgetSettings {
    val maker = PrefMaker(prefs)
    return WidgetSettings(
        theme = maker.enum("widget_theme", WidgetTheme.System).get(),
        transparencyPercent = normalizeTransparency(maker.int("widget_background_transparency", 0).get()),
        showLogButton = maker.bool("widget_show_log_button", true).get(),
        displayStyle = maker.enum("widget_display_style", WidgetDisplayStyle.OneAccount).get(),
        showServiceButton = maker.bool("widget_show_service_button", true).get(),
        showServer = maker.bool("widget_show_server", false).get(),
    )
}

fun normalizeTransparency(percent: Int): Int = (
    percent.coerceIn(0, 100) + WidgetSettings.TRANSPARENCY_STEP / 2
    ) / WidgetSettings.TRANSPARENCY_STEP * WidgetSettings.TRANSPARENCY_STEP

fun cardAlpha(transparencyPercent: Int): Int = (255 * (100 - normalizeTransparency(transparencyPercent)) + 50) / 100

data class WidgetPalette(
    @param:ColorRes val onSurface: Int,
    @param:ColorRes val secondary: Int,
    @param:ColorRes val fullAt: Int,
    @param:ColorRes val accent: Int,
    @param:ColorRes val on: Int,
    @param:ColorRes val surface: Int,
    @param:DrawableRes val tileBackground: Int,
    @param:DrawableRes val toggleCircle: Int,
    @param:DrawableRes val toggleCircleOn: Int,
    val light: Boolean,
    val night: WidgetPalette? = null,
    val followsSystem: Boolean = false,
)

private val darkPalette = WidgetPalette(
    onSurface = R.color.widget_on_surface,
    secondary = R.color.widget_secondary,
    fullAt = R.color.widget_full_at,
    accent = R.color.widget_accent,
    on = R.color.widget_on,
    surface = R.color.widget_surface,
    tileBackground = R.drawable.widget_tile_background,
    toggleCircle = R.drawable.widget_toggle_circle,
    toggleCircleOn = R.drawable.widget_toggle_circle_on,
    light = false,
)

private val lightPalette = WidgetPalette(
    onSurface = R.color.widget_light_on_surface,
    secondary = R.color.widget_light_secondary,
    fullAt = R.color.widget_light_full_at,
    accent = R.color.widget_light_accent,
    on = R.color.widget_light_on,
    surface = R.color.widget_light_surface,
    tileBackground = R.drawable.widget_tile_background_light,
    toggleCircle = R.drawable.widget_toggle_circle_light,
    toggleCircleOn = R.drawable.widget_toggle_circle_on_light,
    light = true,
)

private val systemPalette = lightPalette.copy(
    tileBackground = R.drawable.widget_system_tile_background,
    toggleCircle = R.drawable.widget_system_toggle_circle,
    toggleCircleOn = R.drawable.widget_system_toggle_circle_on,
    light = false,
    night = darkPalette,
    followsSystem = true,
)

internal fun hostSwitchesWithSystem(theme: WidgetTheme) =
    theme == WidgetTheme.System && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S // #915

fun widgetPalette(theme: WidgetTheme, systemNight: Boolean = false): WidgetPalette = when (theme) {
    WidgetTheme.Dark -> darkPalette

    WidgetTheme.Light -> lightPalette

    WidgetTheme.System -> when {
        hostSwitchesWithSystem(theme) -> systemPalette
        systemNight -> darkPalette
        else -> lightPalette
    }
}

fun isSystemNight(context: Context): Boolean =
    context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES

private val darkCards = intArrayOf(
    R.drawable.widget_card_dark_0,
    R.drawable.widget_card_dark_1,
    R.drawable.widget_card_dark_2,
    R.drawable.widget_card_dark_3,
    R.drawable.widget_card_dark_4,
    R.drawable.widget_card_dark_5,
    R.drawable.widget_card_dark_6,
    R.drawable.widget_card_dark_7,
    R.drawable.widget_card_dark_8, R.drawable.widget_card_dark_9, R.drawable.widget_card_dark_10,
)
private val lightCards = intArrayOf(
    R.drawable.widget_card_light_0,
    R.drawable.widget_card_light_1,
    R.drawable.widget_card_light_2,
    R.drawable.widget_card_light_3,
    R.drawable.widget_card_light_4,
    R.drawable.widget_card_light_5,
    R.drawable.widget_card_light_6,
    R.drawable.widget_card_light_7,
    R.drawable.widget_card_light_8, R.drawable.widget_card_light_9, R.drawable.widget_card_light_10,
)
private val systemCards = intArrayOf(
    R.drawable.widget_system_card_0,
    R.drawable.widget_system_card_1,
    R.drawable.widget_system_card_2,
    R.drawable.widget_system_card_3,
    R.drawable.widget_system_card_4,
    R.drawable.widget_system_card_5,
    R.drawable.widget_system_card_6,
    R.drawable.widget_system_card_7,
    R.drawable.widget_system_card_8, R.drawable.widget_system_card_9, R.drawable.widget_system_card_10,
)
private val darkTileCards = intArrayOf(
    R.drawable.widget_tile_card_dark_0,
    R.drawable.widget_tile_card_dark_1,
    R.drawable.widget_tile_card_dark_2,
    R.drawable.widget_tile_card_dark_3,
    R.drawable.widget_tile_card_dark_4,
    R.drawable.widget_tile_card_dark_5,
    R.drawable.widget_tile_card_dark_6,
    R.drawable.widget_tile_card_dark_7,
    R.drawable.widget_tile_card_dark_8, R.drawable.widget_tile_card_dark_9, R.drawable.widget_tile_card_dark_10,
)
private val lightTileCards = intArrayOf(
    R.drawable.widget_tile_card_light_0,
    R.drawable.widget_tile_card_light_1,
    R.drawable.widget_tile_card_light_2,
    R.drawable.widget_tile_card_light_3,
    R.drawable.widget_tile_card_light_4,
    R.drawable.widget_tile_card_light_5,
    R.drawable.widget_tile_card_light_6,
    R.drawable.widget_tile_card_light_7,
    R.drawable.widget_tile_card_light_8, R.drawable.widget_tile_card_light_9, R.drawable.widget_tile_card_light_10,
)
private val systemTileCards = intArrayOf(
    R.drawable.widget_system_tile_card_0,
    R.drawable.widget_system_tile_card_1,
    R.drawable.widget_system_tile_card_2,
    R.drawable.widget_system_tile_card_3,
    R.drawable.widget_system_tile_card_4,
    R.drawable.widget_system_tile_card_5,
    R.drawable.widget_system_tile_card_6,
    R.drawable.widget_system_tile_card_7,
    R.drawable.widget_system_tile_card_8, R.drawable.widget_system_tile_card_9, R.drawable.widget_system_tile_card_10,
)

@DrawableRes
fun widgetCardRes(settings: WidgetSettings, systemNight: Boolean = false): Int {
    val step = normalizeTransparency(settings.transparencyPercent) / WidgetSettings.TRANSPARENCY_STEP
    val palette = widgetPalette(settings.theme, systemNight)
    return (
        if (palette.followsSystem) {
            systemCards
        } else if (palette.light) {
            lightCards
        } else {
            darkCards
        }
        )[step]
}

@DrawableRes
fun widgetTileCardRes(settings: WidgetSettings, systemNight: Boolean = false): Int {
    val step = normalizeTransparency(settings.transparencyPercent) / WidgetSettings.TRANSPARENCY_STEP
    val palette = widgetPalette(settings.theme, systemNight)
    return (
        if (palette.followsSystem) {
            systemTileCards
        } else if (palette.light) {
            lightTileCards
        } else {
            darkTileCards
        }
        )[step]
}
