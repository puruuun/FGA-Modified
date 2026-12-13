package io.github.fate_grand_automata.scripts.locations

import io.github.fate_grand_automata.scripts.modules.SkillLevelMode
import io.github.lib_automata.Location
import io.github.lib_automata.Region
import javax.inject.Inject

/**
 * 1440p coordinates, centered on the 16:9 game area, measured on the owner's 1280x720 normalized captures
 * (x1440 = (x720 - 640) * 2, y1440 = y720 * 2). KR and JP share the layout. Window chrome is never included.
 * The enhance / unlock button is [Locations.enhancementClick] (the same bottom-right button as the servant screens).
 */
class SkillLevelLocations @Inject constructor(transforms: IScriptAreaTransforms) : IScriptAreaTransforms by transforms {
    /**
     * Wide screens (design 0012, owner 21:9 JP skill screen): the title and the re-select button are header UI at the
     * right / left edge, the servant card and the panel stay centred but sit higher (slots 22 px at 720p),
     * and the bottom-right button moves in and up like [Locations.enhancementClick]. Owner 2560x1080 captures 15, 16 and 32-35
     * show the dialogs and results (centred, same heights as 16:9) and the append screen, whose five slot icons rise by the
     * same 22 px as the skill ones.
     */
    // Append measured independently on capture 33: lock top 216 vs 238 at 720p, the same rise as skill.
    private val slotRise = if (isWide) 44 else 0

    // The label sits 25 px (720p) higher on wide screens, like the other centred header items.
    private val labelRise = if (isWide) 50 else 0

    /**
     * Centre-left label above the material list ("items needed to enhance the skill" / "... the append skill"): tells the
     * skill screen from the append screen. It does not depend on the header art or the window chrome. Owner captures
     * (20, KR and JP, 16:9 and 21:9): the label's top-left is at x 385 (append) / 390 (skill) and y 383 at 720p,
     * i.e. x -510..-500 from the centre and y 766 at 1440p; on 21:9 the same x from the centre and y 358 (50 less at 1440p).
     * Templates are 278x34 / 418x34 (JP) and 277x34 / 362x34 (KR) at 720p, the widest is 836 px at 1440p. This region spans
     * x -560..680 from the centre and y 730..870 (680..820 wide), so every template fits with margin on both shapes.
     */
    val label = Region(-560, 730 - labelRise, 1240, 140).xFromCenter()

    /** Top-left "re-select servant" button: only on screen once a servant is selected. */
    val reselect = Region(340, 0, 340, 180).xFromLeftEdge()

    /** Bottom-right button label: "unlock", or the JP red "cannot enhance any more". */
    val buttonLabel = (
        if (isWide) {
            Region(
                -500 - WIDE_ACTION_INSET,
                1200,
                500,
                180,
            )
        } else {
            Region(-500, 1260, 500, 180)
        }
        ).xFromRight()

    private val skillSlotX = listOf(473, 759, 1047)
    private val appendSlotX = listOf(473, 650, 828, 1005, 1183)
    private fun slotX(mode: SkillLevelMode) = if (mode == SkillLevelMode.Skill) skillSlotX else appendSlotX

    /** Icon centre, tapped to select the slot (icon centre y is 261 at 720p). */
    fun slotClick(mode: SkillLevelMode, slot: Int) =
        Location((slotX(mode)[slot] - 640) * 2, 522 - slotRise).xFromCenter()

    /**
     * Four sample lines around the slot icon, in the order top, bottom, left, right: each is 73 px long at 720p (146 px at 1440p),
     * 1 px thick, centred on its side and 60 px (720p) from the icon centre, where a selected slot shows its glow (#504).
     * Same centre as [slotClick], so they follow [slotRise] and the centre-based X.
     */
    fun slotGlowSides(mode: SkillLevelMode, slot: Int): List<Region> {
        val cx = (slotX(mode)[slot] - 640) * 2
        val cy = 522 - slotRise
        return listOf(
            Region(cx - 72, cy - 120, 146, 2).xFromCenter(),
            Region(cx - 72, cy + 120, 146, 2).xFromCenter(),
            Region(cx - 120, cy - 72, 2, 146).xFromCenter(),
            Region(cx + 120, cy - 72, 2, 146).xFromCenter(),
        )
    }

    /** The padlock sits in the icon centre. */
    fun slotLock(mode: SkillLevelMode, slot: Int) =
        Region((slotX(mode)[slot] - 40 - 640) * 2, 410 - slotRise, 160, 224).xFromCenter()

    /** Panel level row, before Enhance. Same icon coordinates on real/exchange 0021 captures.
     * Skill includes the Lv. and /10 text; Append isolates the current outlined glyph column.
     * 16:10 uses the same 16:9 game-area coordinates after letterbox removal. */
    fun panelLevel(mode: SkillLevelMode, slot: Int): Region {
        require(slot in slotX(mode).indices)
        val x = slotX(mode)[slot] - 640
        return (
            if (mode == SkillLevelMode.Skill) {
                Region((x + 65) * 2, 584 - slotRise, 290, 68)
            } // Native 0021 KR/JP 16:9 captures place this row at y=294, not 295 (720p).
            // Its text baseline rises 21 px on wide; retain the validated wide crop at y=273.
            else {
                Region((x - 5) * 2, if (isWide) 590 - slotRise else 588, 66, 42)
            }
            ).xFromCenter()
    }

    /** Confirm dialog: the "confirmation" watermark sits lower in the skill dialog than in the append dialog. */
    val dialogWatermark = Region(-240, 1180, 500, 120).xFromCenter()
    fun dialogTitle(mode: SkillLevelMode) = when (mode) {
        SkillLevelMode.Skill -> Region(-80, 268, 320, 112)
        SkillLevelMode.Append -> Region(60, 216, 320, 112)
    }.xFromCenter()

    /** Digits only; the yellow "Lv." label is left of both. The next level can have two digits ("10"). */
    // The tablet append 2 is not clipped: the old crop includes the Lv. period and background icons,
    // producing a confident 4 at threshold 0.6. 0019 shifts the same-width digit column left 1 px
    // at 720p for even outline padding on tablet and wide KR/JP, while excluding the Lv. period.
    fun currentLevel(mode: SkillLevelMode) = (
        if (mode == SkillLevelMode.Append) {
            Region(-206, levelTop(mode), 64, 120)
        } else {
            Region(-208, levelTop(mode), 104, 120)
        }
        ).xFromCenter()
    fun nextLevel(mode: SkillLevelMode) = (
        when (mode) {
            // Tablet append 9 -> 10: glyph top 522, right 371; retain clear padding on both sides.
            SkillLevelMode.Append -> Region(216, 508, 192, 136)

            SkillLevelMode.Skill -> Region(216, levelTop(mode), 164, 120)
        }
        ).xFromCenter()
    private fun levelTop(mode: SkillLevelMode) = if (mode == SkillLevelMode.Skill) 624 else 524
    fun dialogCancel(mode: SkillLevelMode) = Location(-390, dialogButtonY(mode)).xFromCenter()
    fun dialogConfirm(mode: SkillLevelMode) = Location(400, dialogButtonY(mode)).xFromCenter()
    private fun dialogButtonY(mode: SkillLevelMode) = if (mode == SkillLevelMode.Skill) 1180 else 1132

    /** Tapped to skip the animation and the result: the title area, which does nothing on the skill screens. */
    val skipClick = Location(720, 72).xFromCenter()

    /** "Touch the screen" prompt of the result. */
    val result = Region(-520, 1280, 1120, 140).xFromCenter()
}
