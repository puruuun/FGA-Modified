import org.gradle.api.attributes.java.TargetJvmVersion
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("java-library")
    id("java-test-fixtures")
    id("kotlin")
    alias(libs.plugins.ksp)
    alias(libs.plugins.kotlin.serialization)
}

dependencies {
//    implementation fileTree(dir: "libs", include: ["*.jar"])
    implementation(fileTree(mapOf("dir" to "libs", "include" to listOf("*.jar"))))
    api(project(":libautomata"))

    implementation(libs.kotlin.stdlib)
    // api: the @Serializable models are part of this module's public surface
    api(libs.kotlinx.serialization.core)
    implementation(libs.kotlinx.serialization.json)

    implementation(libs.dagger.hilt.core)
    ksp(libs.dagger.hilt.compiler)

    testFixturesImplementation(libs.kotlinx.serialization.json)

    testImplementation(platform(libs.junit.bom)) {
        because("kotlin-test comes with conflicting junit versions")
    }
    testImplementation(libs.kotlin.test)
    testImplementation(libs.willowtreeapps.assertk)
    testImplementation(libs.mockk)
    testImplementation(libs.junit.platform.launcher)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.opencv.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_11
    targetCompatibility = JavaVersion.VERSION_11
}

tasks.test {
    useJUnitPlatform()

    // #657
    val scoreRowTrim = rootProject.layout.projectDirectory.file(
        "native/fga-sensing/src/readers/support_score/row-trim.txt",
    )
    systemProperty("fga.scoreRowTrim", scoreRowTrim.asFile.path)
    inputs.file(scoreRowTrim).withPathSensitivity(PathSensitivity.NONE).withPropertyName("scoreRowTrim")

    val npCropSize = rootProject.layout.projectDirectory.file("native/fga-sensing/src/readers/np_level/crop-size.txt")
    systemProperty("fga.npCropSize", npCropSize.asFile.path)
    inputs.file(npCropSize).withPathSensitivity(PathSensitivity.NONE).withPropertyName("npCropSize")

    val skillCropSize = rootProject.layout.projectDirectory.file(
        "native/fga-sensing/src/readers/skill_level/crop-size.txt",
    )
    systemProperty("fga.skillCropSize", skillCropSize.asFile.path)
    inputs.file(skillCropSize).withPathSensitivity(PathSensitivity.NONE).withPropertyName("skillCropSize")

    val turnsCropSize = rootProject.layout.projectDirectory.file(
        "native/fga-sensing/src/readers/np_turns/crop-size.txt",
    )
    systemProperty("fga.turnsCropSize", turnsCropSize.asFile.path)
    inputs.file(turnsCropSize).withPathSensitivity(PathSensitivity.NONE).withPropertyName("turnsCropSize")

    val bondCropSize = rootProject.layout.projectDirectory.file("native/fga-sensing/src/readers/bond/crop-size.txt")
    systemProperty("fga.bondCropSize", bondCropSize.asFile.path)
    inputs.file(bondCropSize).withPathSensitivity(PathSensitivity.NONE).withPropertyName("bondCropSize")

    val weeklyCropSize = rootProject.layout.projectDirectory.file("native/fga-sensing/src/readers/weekly/crop-size.txt")
    systemProperty("fga.weeklyCropSize", weeklyCropSize.asFile.path)
    inputs.file(weeklyCropSize).withPathSensitivity(PathSensitivity.NONE).withPropertyName("weeklyCropSize")

    val giftCropSize = rootProject.layout.projectDirectory.file(
        "native/fga-sensing/src/readers/gift_count/crop-size.txt",
    )
    systemProperty("fga.giftCropSize", giftCropSize.asFile.path)
    inputs.file(giftCropSize).withPathSensitivity(PathSensitivity.NONE).withPropertyName("giftCropSize")

    val referenceImages = rootProject.layout.projectDirectory.dir("docs/reference-images")
    systemProperty("fga.referenceImages", referenceImages.asFile.path)
    inputs.dir(referenceImages).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("referenceImages")
    // docs/design/0027-capture-rust.md
    val captureCorpus = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/corpus")
    systemProperty("fga.captureCorpus", captureCorpus.asFile.path)
    inputs.dir(captureCorpus).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureCorpus")
    val captureC2Merge = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/c2/merge")
    systemProperty("fga.captureC2Merge", captureC2Merge.asFile.path)
    inputs.dir(captureC2Merge).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureC2Merge")
    val captureC2Calc = rootProject.layout.projectDirectory.dir("native/fga-capture/tests/c2/calc")
    systemProperty("fga.captureC2Calc", captureC2Calc.asFile.path)
    inputs.dir(captureC2Calc).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("captureC2Calc")
    val appAssets = rootProject.layout.projectDirectory.dir("app/src/main/assets")
    systemProperty("fga.appAssets", appAssets.asFile.path)
    inputs.dir(appAssets).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("appAssets")
}

// Unit tests run on the Gradle toolchain JVM (21) and never reach Android, so they may target a
// newer bytecode level than the library itself, which stays at 11 for `app`. JUnit >= 6 ships
// Java 17 bytecode, and Gradle's variant resolution rejects it against a Java 11 test compilation.
tasks.compileTestKotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

// Kotlin refuses to compile when the paired Java task disagrees, even with no Java test sources.
tasks.compileTestJava {
    sourceCompatibility = JavaVersion.VERSION_17.toString()
    targetCompatibility = JavaVersion.VERSION_17.toString()
    options.release.set(17)
}

listOf(configurations.testCompileClasspath, configurations.testRuntimeClasspath).forEach { config ->
    config.configure {
        attributes {
            attribute(TargetJvmVersion.TARGET_JVM_VERSION_ATTRIBUTE, 17)
        }
    }
}

tasks.register<JavaExec>("weeklyRouteReport") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.fate_grand_automata.scripts.WeeklyRouteReportKt")
    args(
        providers.gradleProperty("atlasCache").getOrElse("${rootProject.layout.buildDirectory.get()}/atlas-weekly"),
        "${rootProject.layout.buildDirectory.get()}/weekly-report-utf8.txt",
    )
    maxHeapSize = "2g"
}

tasks.register<JavaExec>("weeklyRouteStress") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.fate_grand_automata.scripts.WeeklyRouteStress")
    args(providers.gradleProperty("atlasCache").getOrElse("${rootProject.layout.buildDirectory.get()}/atlas-weekly"))
    maxHeapSize = "2g"
}

tasks.register<JavaExec>("panelAppendEvaluation") {
    dependsOn(tasks.testClasses)
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("io.github.fate_grand_automata.scripts.PanelAppendEvaluation")
    args(
        rootProject.projectDir.absolutePath,
        "${rootProject.layout.buildDirectory.get()}/panel-append-evaluation.json",
    )
}
