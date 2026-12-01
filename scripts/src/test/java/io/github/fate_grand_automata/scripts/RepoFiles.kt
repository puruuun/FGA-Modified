package io.github.fate_grand_automata.scripts

import java.io.File

/**
 * Repository folders that tests read outside their own resources. The paths come from system
 * properties that `scripts/build.gradle.kts` sets next to the matching task inputs, so a file a test
 * reads is always a declared input of `:scripts:test` and a change to it reruns the tests (#622, #687).
 * A test that cannot find its folder fails with the property name instead of reading nothing.
 */
object RepoFiles {
    val referenceImages: File get() = folder("fga.referenceImages")
    val appAssets: File get() = folder("fga.appAssets")

    /** native/fga-sensing/src/readers/np_level/crop-size.txt, the NP level engine's crop sizes. */
    val npCropSize: File get() = singleFile("fga.npCropSize")

    /** native/fga-sensing/src/readers/skill_level/crop-size.txt, the skill level engine's crop sizes. */
    val skillCropSize: File get() = singleFile("fga.skillCropSize")

    /** native/fga-sensing/src/readers/np_turns/crop-size.txt, the NP change turns engine's crop sizes. */
    val turnsCropSize: File get() = singleFile("fga.turnsCropSize")

    /** native/fga-sensing/src/readers/bond/crop-size.txt, the bond engine's crop sizes. */
    val bondCropSize: File get() = singleFile("fga.bondCropSize")

    /** native/fga-sensing/src/readers/weekly/crop-size.txt, the weekly route engine's crop sizes. */
    val weeklyCropSize: File get() = singleFile("fga.weeklyCropSize")

    /** native/fga-sensing/src/readers/gift_count/crop-size.txt, the gift box count engine's crop size. */
    val giftCropSize: File get() = singleFile("fga.giftCropSize")

    fun referenceImage(relative: String): File = file(referenceImages, relative)
    fun appAsset(relative: String): File = file(appAssets, relative)

    private fun folder(property: String): File {
        val path = checkNotNull(System.getProperty(property)) {
            "System property $property is not set; run the test through Gradle, which sets it and declares the folder as a task input."
        }
        return File(path).also { check(it.isDirectory) { "$property points to $path, which is not a folder." } }
    }

    private fun singleFile(property: String): File {
        val path = checkNotNull(System.getProperty(property)) {
            "System property $property is not set; run the test through Gradle, which sets it and declares the file as a task input."
        }
        return File(path).also { check(it.isFile) { "$property points to $path, which is not a file." } }
    }

    private fun file(root: File, relative: String): File =
        File(root, relative).also { check(it.isFile) { "Missing repository file: $it" } }
}
