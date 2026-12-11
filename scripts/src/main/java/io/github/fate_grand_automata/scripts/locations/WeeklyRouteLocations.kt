package io.github.fate_grand_automata.scripts.locations

import io.github.lib_automata.Location
import io.github.lib_automata.Region
import javax.inject.Inject

/**
 * Screens of the weekly route (design 0009), measured on the owner's 1280x720 normalized captures: 1440p = 720p * 2,
 * measured from the left edge or the right edge of the game area (the main screen, chapter lists and map keep their
 * buttons at the screen edges).
 */
class WeeklyRouteLocations @Inject constructor(transforms: IScriptAreaTransforms) :
    IScriptAreaTransforms by transforms {
    /**
     * The top-left button: notice (main screen), close (chapter list, quest panel open) or terminal (map).
     * Header UI: on wide screens it sits one safe-area inset further in (owner 21:9 captures 01-03: +85 px at 720p).
     */
    // Owner 2560x1080 captures include an extra 13px edge strip: the text crop ends at x266 at 720p.
    val topLeftButton = Region(10, 30, 380, 140).xFromLeftEdge()

    /** D-16: repeat dialog's RIGHT button is a signal only; never tap it when exiting the weekly repeat. */
    val repeatDialogSignal = Region(180, 1100, 560, 130).xFromCenter()

    /** LEFT close button centre, measured on owner frame 32 (720p: 443,583). */
    val repeatDialogClose = Location(-394, 1166).xFromCenter()

    /** The scrolling button column of the main screen and the chapter lists: everything right of the portrait, below the title. */
    val listArea = Region(-1500, 200, 1500, 1140).xFromRight()
    val homeOtherBanner = listArea.copy(height = 360)

    /**
     * What a list scroll must change: the panel column of the daily list, 20 px inside its edges (KR 16:9 capture:
     * panels from 655 to 50 px at 720p from the right edge). It leaves out the Chaldeas hologram and the mission board
     * at the left (about 0.03-0.07 share between two KR daily-list captures in x 530-625 at 720p) and the scrollbar
     * rail (-82..-8). Wide screens move the panels in by the edge inset like the rail, so the area follows
     * [xFromRightEdge].
     *
     * The background still shows between and below the panels: on 16:9 some still character art and the sky and snow,
     * which changed 0.027 between two KR captures in rows y 300-670. On an end screen with much background the
     * unmoved signal may then not fire, and the scrollbar bottom ends the scan instead.
     */
    val listMotionArea = Region(-1290, 200, 1170, 1140).xFromRightEdge()

    /**
     * End windows sized to the rail (beta.6, #90): the measured end positions of the upstream end templates (28x11 at
     * 720p) plus 4 px horizontally and 3 px vertically. Independent of the support screen. The rail is 36-37 px
     * (720p) in from the right edge on 16:9. beta.13 (#122): on wide screens it keeps following the right edge plus the
     * wide inset (about 216 px from the right edge at 1440p on 19.5:9), so the same boxes are moved by [xFromRightEdge]
     * on every ratio; the beta.6 centre anchor missed on 18:9 to 21:9. Rail caps: top y 92-94 (wide 92-96), bottom y 579.
     */
    val topScrollbarRegion = Region(-82, 178, 74, 38).xFromRightEdge()
    val bottomScrollbarRegion = Region(-82, 1152, 74, 34).xFromRightEdge()

    /** Where a list scroll starts and its finger travel: up 640 px moves the list down by 640 px. */
    val listScrollStart = Location(-700, 1180).xFromRight()
    val listScrollEnd = Location(-700, 540).xFromRight()

    /** Map-only central area for before/after feature displacement; excludes header, portrait, MENU and rail. */
    val mapMotion = Region(500, 360, scriptArea.width - 740, 600)

    /** The two-finger zoom-out is centred on the map and uses the middle part of the screen. */
    val pinchBounds = Region(400, 300, scriptArea.width - 800, 800)

    /** The panel column; used to look for Free Quest emblems of every panel slot. The panels move in with the right inset on wide screens. */
    val panelColumn = Region(-1330, 250, 330, 1100).xFromRightEdge()
}
