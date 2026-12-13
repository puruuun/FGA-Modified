package io.github.fate_grand_automata.qa.suites

import io.github.fate_grand_automata.qa.FixtureApi
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.entrypoints.isInSupport
import io.github.fate_grand_automata.scripts.enums.SupportClass
import io.github.fate_grand_automata.scripts.modules.RealSupportScreen
import io.github.fate_grand_automata.scripts.supportSelection.FirstSupportSelection
import io.github.lib_automata.Location
import io.github.lib_automata.Pattern
import io.github.lib_automata.PinchPlan
import io.github.lib_automata.Region
import io.github.lib_automata.Swiper
import org.json.JSONObject
import kotlin.math.abs
import kotlin.time.Duration

internal fun FixtureApi.verifySupportLayout(): JSONObject = useSameSnapIn {
    check(!live && !isCrop) { "Support layout QA requires a saved full frame" }
    val expected = case.getJSONObject("expected")
    val clicks = mutableListOf<Location>()
    val vanished = mutableListOf<Pattern>()
    val delegate: IFgoAutomataApi = this
    val recorder = object : IFgoAutomataApi by delegate {
        override fun Location.click(times: Int) {
            clicks += this
        }
        override fun Region.waitVanish(image: Pattern, timeout: Duration, similarity: Double?): Boolean {
            vanished += image
            return with(delegate) { this@waitVanish.waitVanish(image, timeout, similarity) }
        }
    }
    val failures = mutableListOf<String>()
    val result = JSONObject()
    fun best(region: Region, image: Images) = region.findAll(images[image], 0.01).maxOfOrNull { it.score } ?: 0.0
    val support = locations.support
    result.put(
        "scores",
        JSONObject()
            .put("extra", best(support.extraRegion, Images.SupportExtra))
            .put("extraCompact", best(support.extraRegion, Images.SupportExtraCompact))
            .put("screen", best(support.screenCheckRegion, Images.SupportScreen))
            .put("screenCompact", best(support.screenCheckRegion, Images.SupportScreenCompact)),
    )
    val scoreText = result.getJSONObject("scores").toString()

    val inSupport = recorder.isInSupport()
    result.put("inSupport", inSupport)
    if (inSupport !=
        expected.getBoolean("inSupport")
    ) {
        failures +=
            "isInSupport=$inSupport, expected ${expected.getBoolean("inSupport")}"
    }

    if (expected.has("layout")) {
        val screen = RealSupportScreen(
            recorder,
            object : Swiper {
                override fun invoke(start: Location, end: Location) = error("Swipe blocked in layout QA")
                override fun scroll(start: Location, end: Location) = error("Swipe blocked in layout QA")
                override fun pinch(plan: PinchPlan): Boolean = error("Pinch blocked in layout QA")
            },
        )
        val dialogOpen = screen.isAnyDialogOpen()
        result.put("anyDialogOpen", dialogOpen)
        if (dialogOpen !=
            expected.getBoolean("anyDialogOpen")
        ) {
            failures +=
                "isAnyDialogOpen=$dialogOpen, expected ${expected.getBoolean("anyDialogOpen")}"
        }

        val tabs11 = expected.getInt("layout") == 11
        val tolerance = expected.optInt("tolerance1440", 5)
        val centres = expected.optJSONObject("tabCentres1440")
        val classes = (
            listOf(SupportClass.All, SupportClass.Caster, SupportClass.Mix) +
                (centres?.keys()?.asSequence()?.map { SupportClass.valueOf(it) } ?: emptySequence())
            ).distinct()
        val taps = JSONObject()
        for (cls in classes) {
            clicks.clear()
            screen.click(cls)
            val tap = clicks.singleOrNull()
            if (tap == null) {
                failures += "$cls: expected one tap, got ${clicks.size}"
                continue
            }
            taps.put(cls.name, tap.x)
            val own = support.locate(cls, tabs11)
            val other = support.locate(cls, !tabs11)
            if (tap != own) failures += "$cls: tap $tap is not the ${if (tabs11) 11 else 10}-tab location $own"
            if (abs(tap.x - other.x) <=
                tolerance
            ) {
                failures += "$cls: tap x ${tap.x} is within $tolerance of the other layout's ${other.x}"
            }
            val centre = centres?.optInt(cls.name, -1) ?: -1
            if (centre >= 0 &&
                abs(tap.x - centre) > tolerance
            ) {
                failures +=
                    "$cls: tap x ${tap.x} is more than $tolerance from the measured centre $centre"
            }
            if (centre >= 0 &&
                abs(other.x - centre) <= tolerance
            ) {
                failures +=
                    "$cls: the other layout's x ${other.x} is also within $tolerance of $centre"
            }
            if (centres != null &&
                abs(tap.y - expected.getInt("tabY1440")) > tolerance
            ) {
                failures +=
                    "$cls: tap y ${tap.y} vs measured ${expected.getInt("tabY1440")}"
            }
        }
        result.put("tapX", taps)

        vanished.clear()
        clicks.clear()
        FirstSupportSelection(recorder).select()
        val waitedOn = vanished.singleOrNull()
        val compact = images[Images.SupportScreenCompact]
        val standard = images[Images.SupportScreen]
        val header = when {
            waitedOn === compact -> "compact"
            waitedOn === standard -> "standard"
            else -> "other"
        }
        result.put("header", header)
        if (header !=
            expected.getString("header")
        ) {
            failures +=
                "FirstSupportSelection waits on the $header header, expected ${expected.getString("header")}"
        }
    }
    check(failures.isEmpty()) { "Support layout: ${failures.joinToString("; ")} (scores $scoreText)" }
    result
}
