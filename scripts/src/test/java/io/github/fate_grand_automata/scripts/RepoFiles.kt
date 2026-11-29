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

    fun referenceImage(relative: String): File = file(referenceImages, relative)
    fun appAsset(relative: String): File = file(appAssets, relative)

    private fun folder(property: String): File {
        val path = checkNotNull(System.getProperty(property)) {
            "System property $property is not set; run the test through Gradle, which sets it and declares the folder as a task input."
        }
        return File(path).also { check(it.isDirectory) { "$property points to $path, which is not a folder." } }
    }

    private fun file(root: File, relative: String): File =
        File(root, relative).also { check(it.isFile) { "Missing repository file: $it" } }
}
