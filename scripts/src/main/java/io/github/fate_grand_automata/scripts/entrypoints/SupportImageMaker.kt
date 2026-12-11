package io.github.fate_grand_automata.scripts.entrypoints

import io.github.fate_grand_automata.IStorageProvider
import io.github.fate_grand_automata.scripts.IFgoAutomataApi
import io.github.fate_grand_automata.scripts.Images
import io.github.fate_grand_automata.scripts.locations.SupportNpLayout
import io.github.fate_grand_automata.scripts.modules.Support
import io.github.fate_grand_automata.scripts.supportSelection.SupportBounds
import io.github.fate_grand_automata.scripts.supportSelection.SupportNpLevelReader
import io.github.fate_grand_automata.scripts.supportSelection.SupportSelectionGrandChecker
import io.github.lib_automata.EntryPoint
import io.github.lib_automata.ExitManager
import io.github.lib_automata.Pattern
import io.github.lib_automata.Region
import io.github.lib_automata.dagger.ScriptScope
import java.io.File
import javax.inject.Inject

@ScriptScope
class SupportImageMaker @Inject constructor(
    storageProvider: IStorageProvider,
    exitManager: ExitManager,
    api: IFgoAutomataApi,
    private val grandChecker: SupportSelectionGrandChecker,
    private val npLevelReader: SupportNpLevelReader
) : EntryPoint(exitManager), IFgoAutomataApi by api {
    companion object {
        fun getServantImgPath(dir: File, Index: Int): File {
            return File(dir, "servant_${Index}.png")
        }

        fun getCeImgPath(dir: File, Index: Int): File {
            return File(dir, "ce_${Index}.png")
        }

        fun getFriendImgPath(dir: File, Index: Int): File {
            return File(dir, "friend_${Index}.png")
        }

        fun getNpImgPath(dir: File, Index: Int): File {
            return File(dir, "np_${Index}.png")
        }
    }

    sealed class ExitReason {
        object Success: ExitReason()
        object NotFound: ExitReason()
    }

    class ExitException(val reason: ExitReason) : Exception()

    private val dir = storageProvider.supportImageTempDir

    override fun script(): Nothing {
        cleanExtractFolder()

        val isInSupport = isInSupport()

        // At max two Servant+CE are completely on screen, so only use those
        val rows = locations.scriptArea
            .findAll(
                images[Images.SupportConfirmSetupButton],
                Support.SUPPORT_REGION_TOOL_SIMILARITY
            )
            .map {
                Pair(
                    Region(
                        if (isInSupport) -2072 else -2064,
                        // in the friend screen, the "Confirm Support Setup" button is higher
                        if (isInSupport) 66 else 82,
                        284,
                        220
                    ) + it.region.location,
                    it.region
                )
            }
            .filter { it.first in locations.scriptArea }
            .take(2)
            .sortedBy { it.first }

        for ((i, row) in rows.withIndex()) {
            val (region, button) = row
            region.getPattern().use {
                extractServantImage(it, i)

                val grand = isGrandServant(region)
                if (grand) {
                    extractGrandCeImage(region, i)
                    extractGrandFriendNameImage(region, i)
                } else {
                    extractCeImage(it, i*3)
                    extractFriendNameImage(region, isInSupport, i)
                }
                // The NP band is read from the same row bounds the selection uses (0006 D-2).
                extractNoblePhantasmImage(SupportBounds(locations.support.defaultBounds.copy(y = button.y - 70)), grand, i)
            }
        }

        if (rows.isEmpty()) {
            throw ExitException(ExitReason.NotFound)
        }

        throw ExitException(ExitReason.Success)
    }

    private fun cleanExtractFolder() {
        dir.listFiles()?.forEach {
            it.delete()
        }
    }

    private fun Pattern.save(path: File) = use {
        path.outputStream().use { stream ->
            save(stream)
        }
    }

    private fun extractServantImage(supportBoundImage: Pattern, i: Int) {
        val servant = supportBoundImage.crop(Region(0, 0, 125, 44))
        servant.save(getServantImgPath(dir, i))
    }

    private fun isGrandServant(supportBound: Region): Boolean {
        val grandCeLabelRegion = locations.support.grandCeLabelRegion
            .copy(y = supportBound.y - 98)
        return grandChecker.isGrandPresent(grandCeLabelRegion)
    }

    private fun extractCeImage(supportRegionImage: Pattern, i: Int) {
        val ce = supportRegionImage.crop(Region(0, 80, supportRegionImage.width, 25))
        ce.save(getCeImgPath(dir, i))
    }

    private fun extractGrandCeImage(supportBound: Region, i: Int) {
        val clipRegion = locations.support.grandCeClipRegion
            .copy(y = supportBound.y + locations.support.grandCeClipRegion.y)

        clipRegion.getPattern().use {
            val bounds = listOf(
                Region(0, 0, 142, 25),
                Region(0, 92, 142, 25)
            )
            for ((j, bound) in bounds.withIndex()) {
                val ce = it.crop(bound)
                ce.save(getCeImgPath(dir, i * 3 + j + 1))
            }
        }
    }

    private  fun extractGrandFriendNameImage(supportBound: Region, i: Int) {
        val friendBound = Region(supportBound.x + 662, supportBound.y - 95, 400, 110)
        val friendPattern = friendBound.getPattern()
        friendPattern.save(getFriendImgPath(dir, i))
    }

    private fun extractFriendNameImage(supportBound: Region, isInSupport: Boolean, i: Int) {
        // the friend name is further to the left in the friend screen
        val friendNameX = supportBound.x + (if (isInSupport) 364 else 344)
        val friendBound = Region(friendNameX, supportBound.y - 95, 400, 110)

        val friendPattern = friendBound.getPattern()
        friendPattern.save(getFriendImgPath(dir, i))
    }

    /**
     * Saves the NP name of one row (0006 D-2). Rows without a readable "Lv." marker are skipped.
     * The servant, CE and friend images are still saved for them.
     */
    private fun extractNoblePhantasmImage(bounds: SupportBounds, grand: Boolean, i: Int) {
        val prefix = npLevelReader.findLevelPrefix(bounds) ?: return
        val crop = SupportNpLayout.noblePhantasmCrop(bounds.region, grand, prefix)
        if (crop !in locations.scriptArea) return
        crop.getPattern().save(getNpImgPath(dir, i))
    }
}
