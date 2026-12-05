package io.github.fate_grand_automata

import java.io.File

// app/build.gradle.kts, #687
fun repoInput(property: String): File {
    val path = checkNotNull(System.getProperty(property)) {
        "System property $property is not set; run the test through Gradle, which sets it and declares the file as a task input."
    }
    return File(path).also { check(it.isFile) { "$property points to $path, which is not a file." } }
}
