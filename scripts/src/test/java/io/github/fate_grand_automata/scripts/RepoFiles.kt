package io.github.fate_grand_automata.scripts

import java.io.File

// scripts/build.gradle.kts, #622, #687
object RepoFiles {
    val referenceImages: File get() = folder("fga.referenceImages")
    val appAssets: File get() = folder("fga.appAssets")

    // native/fga-sensing/src/readers/np_level/crop-size.txt
    val npCropSize: File get() = singleFile("fga.npCropSize")

    // native/fga-sensing/src/readers/skill_level/crop-size.txt
    val skillCropSize: File get() = singleFile("fga.skillCropSize")

    // native/fga-sensing/src/readers/np_turns/crop-size.txt
    val turnsCropSize: File get() = singleFile("fga.turnsCropSize")

    // native/fga-sensing/src/readers/bond/crop-size.txt
    val bondCropSize: File get() = singleFile("fga.bondCropSize")

    // native/fga-sensing/src/readers/weekly/crop-size.txt
    val weeklyCropSize: File get() = singleFile("fga.weeklyCropSize")

    // native/fga-sensing/src/readers/gift_count/crop-size.txt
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
