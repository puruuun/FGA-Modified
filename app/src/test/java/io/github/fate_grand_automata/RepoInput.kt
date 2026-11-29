package io.github.fate_grand_automata

import java.io.File

/**
 * A repository file that `app/build.gradle.kts` declares as an input of the unit test task and passes
 * by absolute path in a system property, so a change to the file alone reruns the tests (#687). Fails
 * with the property name when the test is not run through Gradle or the file is gone.
 */
fun repoInput(property: String): File {
    val path = checkNotNull(System.getProperty(property)) {
        "System property $property is not set; run the test through Gradle, which sets it and declares the file as a task input."
    }
    return File(path).also { check(it.isFile) { "$property points to $path, which is not a file." } }
}
