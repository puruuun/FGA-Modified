package io.github.fate_grand_automata.scripts.locations

import io.github.fate_grand_automata.scripts.enums.SupportClass
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import io.github.lib_automata.dagger.ScriptScope
import javax.inject.Inject
import kotlin.math.roundToInt

@ScriptScope
class SupportScreenLocations @Inject constructor(scriptAreaTransforms: IScriptAreaTransforms) :
    IScriptAreaTransforms by scriptAreaTransforms {
    private val headerOffset = Location(edgeInset, 0)

    val screenCheckRegion = Region(0, 0, 200, 400) + headerOffset

    val extraRegion = Region(1200, 200, 130, 130) + headerOffset

    val updateClick = Location(1865, 260) + headerOffset
    val skillDisplaySwitchClick = Location(1695, 260) + headerOffset

    val listTopClick = Location(if (isWide) -218 else -80, 360).xFromRight()

    val firstSupportClick = Location(0, 500).xFromCenter()

    val updateYesClick = Location(200, 1110).xFromCenter()

    // Support Screen offset
    // For wide-screen: centered in this region: 305 left to 270 right
    // For 16:9 - 94 left to 145 right
    private val supportOffset =
        if (isWide) {
            val width = 2560 - 94 - 145
            val total = scriptArea.width - 305 - 270
            val border = ((total - width) / 2.0).roundToInt()

            Location(305 + border, 0)
        } else {
            Location(94, 0)
        }

    val skillDisplayLabelsRegion = Region(1550, 332, 500, 1091) + supportOffset

    val listRegion = Region(-24, 332, 378, 1091) + supportOffset
    val grandCeListRegion = Region(335, 332, 342, 1091) + supportOffset
    val bondCeRegion = Region(348, 192, 53, 55) + supportOffset
    val grandCeLabelRegion = Region(335, 0, 60, 60) + supportOffset
    val grandCeRegion1 = Region(346, 100, 320, 94) + supportOffset
    val grandCeRegion2 = Region(346, 192, 320, 94) + supportOffset
    val grandCeRegion3 = Region(346, 284, 320, 94) + supportOffset
    val grandCeClipRegion = Region(354, -34, 284, 270) + supportOffset
    val grandLimitBreakRegion = Region(611, 0, 40, 90) + supportOffset
    val friendRegion = Region(
        2140,
        listRegion.y,
        120,
        listRegion.height,
    ) + supportOffset

    val friendsRegion = Region(354, 332, 1210, 1091) + supportOffset

    val maxAscendedRegion = Region(270, 0, 40, 170) + supportOffset
    val limitBreakRegion = Region(270, 0, 40, 90) + supportOffset

    val confirmSetupButtonRegion = Region(2006, 0, 370, 1440) + supportOffset
    val defaultBounds = Region(-18, 0, 2356, 428) + supportOffset
    val defaultCeBounds = Region(-18, 270, 378, 150) + supportOffset
    val notFoundRegion = Region(-180, 810, 360, 166).xFromCenter()

    val listSwipeStart = Location(-59, if (canLongSwipe) 1000 else 1190) + supportOffset
    val listSwipeEnd = Location(-89, if (canLongSwipe) 300 else 660) + supportOffset

    // Quests with the Recommended (オススメ) tab at index 0 fit 11 scaled-down tabs into the same header span
    // as the usual 10 tabs, shifting every class tab center rightward (pitch 135 -> ~122 px at 1440p).
    fun locate(supportClass: SupportClass, hasRecommendedTab: Boolean = false) = when (supportClass) {
        SupportClass.None -> 0
        SupportClass.All -> if (hasRecommendedTab) 300 else 184
        SupportClass.Saber -> if (hasRecommendedTab) 421 else 320
        SupportClass.Archer -> if (hasRecommendedTab) 543 else 454
        SupportClass.Lancer -> if (hasRecommendedTab) 664 else 568
        SupportClass.Rider -> if (hasRecommendedTab) 786 else 724
        SupportClass.Caster -> if (hasRecommendedTab) 907 else 858
        SupportClass.Assassin -> if (hasRecommendedTab) 1029 else 994
        SupportClass.Berserker -> if (hasRecommendedTab) 1150 else 1130
        SupportClass.Extra -> if (hasRecommendedTab) 1272 else 1264
        SupportClass.Mix -> if (hasRecommendedTab) 1394 else 1402
    }.let { x -> Location(x, 256) + headerOffset }

    val topScrollbarRegion = when (isWide) {
        true -> Region(-255, 325, 140, 55).xFromRight()
        false -> Region(1195, 325, 100, 55).xFromCenter()
    }

    val bottomScrollbarRegion = when (isWide) {
        true -> Region(-255, 1390, 140, 55).xFromRight()
        false -> Region(1195, 1390, 100, 55).xFromCenter()
    }

    val refreshRegion = Region(1770, 195, 175, 165) + headerOffset

    companion object {
        /**
         * The top edge of the band across the bottom of the support screen, which covers the lower
         * part of a row scrolled under it. Issue #657 measured it on 65 crops (tablet 3040x1904 and
         * MuMu 1920x1080, JP and KR) at 1418 to 1422, mode 1420; this is the lowest value, so a rule
         * built on it errs towards "covered". It is kept although it also refuses whole JP fields at
         * bounds.y 1058 (planner, 2026-11-24): bounds.y carries about one 720p pixel of match error,
         * and a limit at 1058 would leave no margin before the first cut JP position (1060). Only y: script y spans 0..1440 of the game area on every
         * aspect ratio (FgoGameAreaManager scales a screen wider than 16:9 by its height and a
         * narrower one by its width, with bars above and below), so it needs no wide value and no X
         * anchor. Wide aspect ratios and devices other than those two were not measured.
         */
        const val BOTTOM_BAND_TOP_Y = 1418
    }
}
