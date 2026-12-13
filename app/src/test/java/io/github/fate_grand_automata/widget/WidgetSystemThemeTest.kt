package io.github.fate_grand_automata.widget

import android.content.Context
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.RemoteViews
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.test.core.app.ApplicationProvider
import io.github.fate_grand_automata.R
import io.github.fate_grand_automata.prefs.core.WidgetTheme
import io.github.fate_grand_automata.scripts.capture.NameLegibility
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
class WidgetSystemThemeTest {
    private val context get() = ApplicationProvider.getApplicationContext<Context>()
    private val now = 1_800_000_000L
    private fun color(res: Int) = ContextCompat.getColor(context, res)
    private val settings = WidgetSettings(WidgetTheme.System, 0)

    private fun model(name: String) = ApWidgetModel(
        accountId = "7001",
        name = name,
        ap = 57,
        apMax = 142,
        fullAt = now + 3600,
        dataTime = now - 600,
    )

    private fun apWidget(theme: WidgetTheme = WidgetTheme.System, started: Boolean = false): View {
        val views = buildApWidgetViews(
            context,
            21,
            ApWidgetState.NoData,
            WidgetSettings(theme, 0),
            started,
            250,
            now = now,
        )
        return views.apply(context, FrameLayout(context))
    }

    private fun itemView(name: String, palette: WidgetPalette): View =
        buildApItemViews(context, apItemContent(context, model(name), now), palette, ApWidgetFields(12, 10))
            .apply(context, FrameLayout(context))

    private fun nameView(name: String, palette: WidgetPalette) =
        itemView(name, palette).findViewById<TextView>(R.id.ap_item_name)

    @Test fun dominantColourIsTheTagCoveringTheMostVisibleCharacters() {
        assertEquals(0xFF00FF00.toInt(), dominantNameColor("[00ff00]AAA[-]B"))
        assertEquals(0xFFFF0000.toInt(), dominantNameColor("[00ff00]A[-][ff0000]B C[-]"))
        assertEquals(0xFF00FF00.toInt(), dominantNameColor("[00ff00]AA[-]BB"))
        assertEquals(0xFF00FF00.toInt(), dominantNameColor("BB[00ff00]AA[-]"))
    }

    @Test fun untaggedOrMostlyUntaggedNameHasNoDominantColour() {
        assertNull(dominantNameColor("Plain"))
        assertNull(dominantNameColor("[00ff00]A[-]BBB"))
        assertNull(dominantNameColor("[00ff00] [-]"))
        assertNull(dominantNameColor(""))
    }

    @Test fun taggedNameTextHasNoTagAndTheTagColourAdjustedForTheDarkCard() {
        val dark = widgetPalette(WidgetTheme.Dark)
        val view = nameView("[2020ff]Master[-]", dark)
        assertEquals("Master", view.text.toString())
        assertEquals(NameLegibility.readable(0xFF2020FF.toInt(), color(R.color.widget_surface)), view.currentTextColor)
        assertNotEquals(0xFF2020FF.toInt(), view.currentTextColor)
    }

    @Test fun taggedNameColourIsAdjustedForTheLightCardToo() {
        val light = widgetPalette(WidgetTheme.Light)
        val view = nameView("[ffff00]Master[-]", light)
        assertEquals(
            NameLegibility.readable(0xFFFFFF00.toInt(), color(R.color.widget_light_surface)),
            view.currentTextColor,
        )
        assertNotEquals(0xFFFFFF00.toInt(), view.currentTextColor)
    }

    @Test fun untaggedNameUsesTheNormalTextColourOfTheTheme() {
        assertEquals(
            color(R.color.widget_on_surface),
            nameView("Master", widgetPalette(WidgetTheme.Dark)).currentTextColor,
        )
        assertEquals(
            color(R.color.widget_light_on_surface),
            nameView("Master", widgetPalette(WidgetTheme.Light)).currentTextColor,
        )
    }

    @Test fun apTextsAndModelKeepTheRawNameButTheTextIsPlain() {
        val m = model("[ff0000]Red[-]")
        assertEquals("[ff0000]Red[-]", m.name)
        assertEquals("Red", apWidgetTexts(context, m, now).name)
    }

    @Test fun allAccountsCellNameIsPlainAndColoured() {
        val views = RemoteViews(context.packageName, R.layout.widget_ap_root)
        addAllAccountsRow(
            context,
            views,
            listOf(model("[ffff00]Gold[-]")),
            widgetPalette(WidgetTheme.Light),
            1,
            false,
            now,
        )
        val root = views.apply(context, FrameLayout(context))
        val name = root.findViewById<TextView>(R.id.ap_all_name)
        assertEquals("Gold", name.text.toString())
        assertEquals(
            NameLegibility.readable(0xFFFFFF00.toInt(), color(R.color.widget_light_surface)),
            name.currentTextColor,
        )
    }

    @Config(sdk = [32])
    @Test
    fun systemThemeOnApi31SetsBothVariantsAndResolvesByTheHostNightMode() {
        val palette = widgetPalette(WidgetTheme.System)
        val night = assertNotNull(palette.night)
        assertEquals(widgetPalette(WidgetTheme.Dark), night)
        assertEquals(palette.secondary, widgetPalette(WidgetTheme.Light).secondary)
        assertTrue(palette.followsSystem)
        assertNotEquals(widgetPalette(WidgetTheme.Light).toggleCircle, palette.toggleCircle)
        assertEquals(
            color(R.color.widget_light_secondary),
            apWidget().findViewById<TextView>(R.id.ap_tile_label).currentTextColor,
        )
    }

    @Config(sdk = [32], qualifiers = "night")
    @Test
    fun systemThemeOnApi31InNightModeDrawsTheDarkPalette() {
        assertEquals(
            color(R.color.widget_secondary),
            apWidget().findViewById<TextView>(R.id.ap_tile_label).currentTextColor,
        )
        assertEquals(
            color(R.color.widget_secondary),
            apWidget(WidgetTheme.Dark).findViewById<TextView>(R.id.ap_tile_label).currentTextColor,
        )
        assertEquals(
            color(R.color.widget_light_secondary),
            apWidget(WidgetTheme.Light).findViewById<TextView>(R.id.ap_tile_label).currentTextColor,
        )
    }

    @Config(sdk = [32], qualifiers = "night")
    @Test
    fun systemCardAndTileAliasesResolveToTheDarkDrawablesInNightMode() {
        val system = widgetCardRes(settings)
        val dark = widgetCardRes(WidgetSettings(WidgetTheme.Dark, 0))
        assertNotEquals(dark, system)
        assertEquals(
            context.getDrawable(dark)!!.constantState!!.javaClass,
            context.getDrawable(system)!!.constantState!!.javaClass,
        )
        assertEquals(
            (context.getDrawable(dark) as android.graphics.drawable.GradientDrawable).colors!!.toList(),
            (context.getDrawable(system) as android.graphics.drawable.GradientDrawable).colors!!.toList(),
        )
    }

    @Config(sdk = [32])
    @Test
    fun systemCardAliasResolvesToTheLightDrawableByDay() {
        assertEquals(
            (
                context.getDrawable(
                    widgetCardRes(WidgetSettings(WidgetTheme.Light, 30)),
                ) as android.graphics.drawable.GradientDrawable
                ).colors!!.toList(),
            (
                context.getDrawable(
                    widgetCardRes(WidgetSettings(WidgetTheme.System, 30)),
                ) as android.graphics.drawable.GradientDrawable
                ).colors!!.toList(),
        )
    }

    @Config(sdk = [32], qualifiers = "night")
    @Test
    fun systemNameColourIsAdjustedPerVariantOnApi31() {
        val palette = widgetPalette(WidgetTheme.System)
        val colors = nameColors(context, "[ffff00]Gold[-]", palette)
        assertEquals(NameLegibility.readable(0xFFFFFF00.toInt(), color(R.color.widget_light_surface)), colors.day)
        assertEquals(NameLegibility.readable(0xFFFFFF00.toInt(), color(R.color.widget_surface)), colors.night)
        assertNotEquals(colors.day, colors.night)
        assertEquals(colors.night, nameView("[ffff00]Gold[-]", palette).currentTextColor)
    }

    @Config(sdk = [32])
    @Test
    fun systemNameColourByDayIsTheLightVariant() {
        val view = nameView("[ffff00]Gold[-]", widgetPalette(WidgetTheme.System))
        assertEquals(
            NameLegibility.readable(0xFFFFFF00.toInt(), color(R.color.widget_light_surface)),
            view.currentTextColor,
        )
    }

    @Config(sdk = [32], qualifiers = "night")
    @Test
    fun systemThemeBarIsTheSystemBar() {
        val view = itemView("Master", widgetPalette(WidgetTheme.System))
        assertEquals(View.VISIBLE, view.findViewById<View>(R.id.ap_item_bar_system).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.ap_item_bar_dark).visibility)
        assertEquals(View.GONE, view.findViewById<View>(R.id.ap_item_bar_light).visibility)
    }

    @Config(sdk = [29], qualifiers = "night")
    @Test
    fun systemThemeOnApi29InNightModeResolvesToTheDarkPalette() {
        assertEquals(widgetPalette(WidgetTheme.Dark), widgetPalette(WidgetTheme.System, isSystemNight(context)))
        assertNull(widgetPalette(WidgetTheme.System, isSystemNight(context)).night)
        assertEquals(
            widgetCardRes(WidgetSettings(WidgetTheme.Dark, 40)),
            widgetCardRes(WidgetSettings(WidgetTheme.System, 40), isSystemNight(context)),
        )
        assertEquals(
            color(R.color.widget_secondary),
            apWidget().findViewById<TextView>(R.id.ap_tile_label).currentTextColor,
        )
    }

    @Config(sdk = [29])
    @Test
    fun systemThemeOnApi29ByDayResolvesToTheLightPalette() {
        assertEquals(widgetPalette(WidgetTheme.Light), widgetPalette(WidgetTheme.System, isSystemNight(context)))
        assertEquals(
            widgetTileCardRes(WidgetSettings(WidgetTheme.Light, 40)),
            widgetTileCardRes(WidgetSettings(WidgetTheme.System, 40), isSystemNight(context)),
        )
        assertEquals(
            color(R.color.widget_light_secondary),
            apWidget().findViewById<TextView>(R.id.ap_tile_label).currentTextColor,
        )
    }

    @Config(sdk = [29], qualifiers = "night")
    @Test
    fun systemNameColourOnApi29UsesTheNightCard() {
        val view = nameView("[ffff00]Gold[-]", widgetPalette(WidgetTheme.System, isSystemNight(context)))
        assertEquals(NameLegibility.readable(0xFFFFFF00.toInt(), color(R.color.widget_surface)), view.currentTextColor)
    }

    @Test fun darkAndLightPalettesAreUnchangedBySystemSupport() {
        assertNull(widgetPalette(WidgetTheme.Dark).night)
        assertNull(widgetPalette(WidgetTheme.Light).night)
        assertEquals(R.color.widget_on_surface, widgetPalette(WidgetTheme.Dark).onSurface)
        assertEquals(R.drawable.widget_tile_background_light, widgetPalette(WidgetTheme.Light).tileBackground)
    }
}
