package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.locations.QuestPanelLocations
import io.github.fate_grand_automata.scripts.locations.WeeklyRouteLocations
import io.github.fate_grand_automata.scripts.modules.QuestPanelReader
import io.github.fate_grand_automata.scripts.modules.WeeklyRepeatDialog
import io.github.fate_grand_automata.scripts.modules.WeeklyRouteDriver
import io.github.fate_grand_automata.scripts.modules.WeeklyRouteScreens
import io.github.fate_grand_automata.scripts.weekly.AtlasAssets
import io.github.fate_grand_automata.scripts.weekly.ListScrollbar
import io.github.fate_grand_automata.scripts.weekly.MapLocalizer
import io.github.fate_grand_automata.scripts.weekly.MapView
import io.github.fate_grand_automata.scripts.weekly.MapZoom
import org.json.JSONArray
import org.json.JSONObject

internal fun FixtureApi.verifyWeeklyNavigation(): JSONObject {
    check(!live) { "navigation QA is offline only" }
    val loc = WeeklyRouteLocations(locations)
    val actual = JSONObject()
    when (case.getString("view")) {
        "scrollbar" -> {
            val state = ListScrollbar.read(this, loc)
            actual.put("top", state.top).put("bottom", state.bottom)
                .put("scores", state.toString())
        }

        "spotPanel" -> {
            val names = JSONArray(fixtureText(imports.getJSONArray("names:JP").getString(0))).let { a ->
                (0 until a.length()).map { a.getString(it) }
            }
            val warSpots = case.getJSONArray("spotNames").let { a -> (0 until a.length()).map { a.getString(it) } }
            val spotQuests =
                case.optJSONArray("spotQuests")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            verifyWeeklyEngineSpot(names, warSpots, spotQuests, actual)
        }

        "evidence" -> useColor {
            val reader = QuestPanelReader(this, QuestPanelLocations(locations))
            val anchor = reader.anchors().firstOrNull()
            val image = anchor?.let { reader.evidence(it) }
            actual.put("found", anchor != null).put("made", image != null)
            image?.use { actual.put("width", it.width).put("height", it.height).put("color", it.grayPixels() == null) }
        }

        "edgeSpot" -> {
            val width = loc.scriptArea.width / 2
            val height = loc.scriptArea.height / 2
            val drag = MapView.edgeDrag(case.getDouble("spotX"), case.getDouble("spotY"), width, height)
            actual.put("needsScroll", drag != null).put("dragY", drag?.y ?: 0.0)
                .put("screen", WeeklyRouteScreens(this, loc).read().name)
        }

        "spotTappable" -> {
            val x = case.getDouble("spotX")
            val y = case.getDouble("spotY")
            val width = loc.scriptArea.width / 2
            val height = loc.scriptArea.height / 2
            actual.put("tappable", MapView.isTappable(x, y, width, height))
                .put("needsScroll", MapView.dragToward(x, y, width, height) != null)
                .put("fallback", MapView.visibleTap(x, y, width, height) != null)
                .put("screen", WeeklyRouteScreens(this, loc).read().name)
        }

        "mapMotion" -> useSameSnapIn {
            // #653
            val shiftX = case.optInt("shiftX720", 0)
            val shiftY = case.optInt("shiftY720", 0)
            val scale = case.optDouble("scale", 1.0)
            loc.mapMotion.getPattern("map motion before").use { before ->
                val moved = (loc.mapMotion - io.github.lib_automata.Location(shiftX * 2, shiftY * 2)).getPattern(
                    "map motion moved",
                )
                val after = if (scale == 1.0) {
                    moved
                } else {
                    moved.use {
                        it.resize(
                            io.github.lib_automata.Size(
                                Math.round(it.width * scale).toInt(),
                                Math.round(it.height * scale).toInt(),
                            ),
                        )
                    }
                }
                after.use {
                    val matches =
                        before.featureMatches(after, io.github.lib_automata.Region(0, 0, after.width, after.height))
                    val expectedScaleX = after.width.toDouble() / before.width
                    val expectedScaleY = after.height.toDouble() / before.height
                    val expectedOriginX = (shiftX + 0.5) * expectedScaleX - 0.5
                    val expectedOriginY = (shiftY + 0.5) * expectedScaleY - 0.5
                    actual.put("matches", matches.size).put("width", before.width).put("height", before.height)
                        .put("expectedScaleX", "%.4f".format(expectedScaleX)).put(
                            "expectedScaleY",
                            "%.4f".format(expectedScaleY),
                        )
                        .put("expectedOriginX", "%.2f".format(expectedOriginX)).put(
                            "expectedOriginY",
                            "%.2f".format(expectedOriginY),
                        )
                    val drag = case.optString("use") == "drag"
                    val fit = if (drag) MapLocalizer.fit(matches, 0.98..1.02) else MapLocalizer.fit(matches)
                    actual.put("fit", fit != null)
                    if (fit != null) {
                        actual.put("inliers", fit.inliers).put("ratio", "%.3f".format(fit.score)).put(
                            "rms",
                            "%.3f".format(fit.rms),
                        )
                            .put("scaleX", "%.4f".format(fit.scaleX)).put("scaleY", "%.4f".format(fit.scaleY))
                            .put("originX", "%.2f".format(fit.originX)).put("originY", "%.2f".format(fit.originY))
                        if (drag) {
                            val dragY = fit.takeIf { kotlin.math.abs(it.originX) <= 2.0 }?.originY
                            actual.put("dragY", dragY?.let { "%.2f".format(it) } ?: "none")
                            actual.put(
                                "withinTolerance",
                                dragY != null && kotlin.math.abs(dragY - expectedOriginY) <= 1.0 &&
                                    kotlin.math.abs(fit.originX - expectedOriginX) <= 1.0,
                            )
                        } else {
                            val frameScale = fit.takeIf { kotlin.math.abs(it.scaleX / it.scaleY - 1) <= 0.05 }?.let {
                                (it.scaleX + it.scaleY) / 2
                            }
                            val expectedScale = (expectedScaleX + expectedScaleY) / 2
                            actual.put("frameScale", frameScale?.let { "%.4f".format(it) } ?: "none")
                                .put("atMinimum", MapZoom.atMinimum(frameScale))
                                .put(
                                    "withinTolerance",
                                    frameScale != null && kotlin.math.abs(frameScale - expectedScale) <= 0.01,
                                )
                        }
                    }
                }
            }
        }

        "pinch" -> {
            val plan = io.github.lib_automata.PinchGesture.zoomOut(io.github.lib_automata.Region(200, 150, 880, 400))
            val gesture = io.github.fate_grand_automata.accessibility.PinchGestureBuilder.build(plan)
            actual.put("strokes", gesture.strokeCount).put(
                "simultaneous",
                gesture.getStroke(0).startTime == 0L && gesture.getStroke(1).startTime == 0L,
            )
                .put("duration", gesture.getStroke(0).duration).put("converges", plan.endSpan < plan.startSpan)
        }

        "screen" -> actual.put("screen", WeeklyRouteScreens(this, loc).read().name)

        // #836
        "panelClosed" -> useSameSnapIn {
            val anchors = QuestPanelReader(this, QuestPanelLocations(locations)).anchors().size
            actual.put("panelClosed", WeeklyRouteScreens.panelClosed(WeeklyRouteScreens(this, loc).read(), anchors))
        }

        "engineText" -> verifyWeeklyEngineText(actual)

        "repeatExit" -> {
            actual.put("visible", WeeklyRepeatDialog(this, loc).visible())
                .put("closeX", loc.repeatDialogClose.x / 2)
                .put("closeY", loc.repeatDialogClose.y / 2)
        }

        "button" -> useColor {
            val image = Images.valueOf(case.getString("image"))
            val score = loc.listArea.findAll(images[image], 0.1).maxOfOrNull { it.score } ?: 0.0
            actual.put("match", score >= WeeklyRouteDriver.BUTTON_SIMILARITY).put("score", score)
        }

        "bannerRaw" -> useColor {
            fixturePattern(imports.getJSONArray(case.getString("asset")).getString(0), true).use { full ->
                full.crop(AtlasAssets.BANNER_BODY).use { body ->
                    body.resize(
                        io.github.lib_automata.Size(
                            (body.width * AtlasAssets.BANNER_SCALE).toInt(),
                            (body.height * AtlasAssets.BANNER_SCALE).toInt(),
                        ),
                    ).use { pattern ->
                        val best = loc.listArea.findAll(pattern, 0.1).maxByOrNull { it.score }
                        actual.put("match", (best?.score ?: 0.0) >= WeeklyRouteDriver.BANNER_SIMILARITY).put(
                            "score",
                            best?.score ?: 0.0,
                        )
                            .put("x", best?.region?.center?.x ?: -1).put("y", best?.region?.center?.y ?: -1)
                    }
                }
            }
        }

        "banner" -> useColor {
            fixturePattern(imports.getJSONArray(case.getString("asset")).getString(0), true).use { pattern ->
                val score = loc.listArea.findAll(pattern, 0.1).maxOfOrNull { it.score } ?: 0.0
                actual.put("match", score >= WeeklyRouteDriver.BANNER_SIMILARITY).put("score", score)
            }
        }

        "anchoredPanel" -> {
            val region =
                if (prefs.gameServer is io.github.fate_grand_automata.scripts.enums.GameServer.Kr) "KR" else "JP"
            val lexicon = JSONArray(fixtureText(imports.getJSONArray("names:$region").getString(0)))
            verifyWeeklyEngineAnchored((0 until lexicon.length()).map { lexicon.getString(it) }, actual)
        }

        else -> error("unknown weekly navigation QA view")
    }
    if (actual.has("skipped")) return actual
    val expected = case.getJSONObject("expected")
    for (key in expected.keys()) {
        check(actual.get(key).toString() == expected.get(key).toString()) {
            "weekly navigation $key actual=$actual expected=$expected"
        }
    }
    return actual
}
