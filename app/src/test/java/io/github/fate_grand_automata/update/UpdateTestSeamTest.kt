package io.github.fate_grand_automata.update

import io.github.fate_grand_automata.BuildConfig
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdateTestSeamTest {
    private val idle = UpdateConditions(
        scriptBusy = false,
        chaldeaJob = false,
        overlayOn = false,
        captureOn = false,
        accessibilityOn = true,
        fgoLastWindow = false,
        screenOn = true,
    )

    private fun seamDir(): File = Files.createTempDirectory("seam").toFile().apply {
        resolve(UpdateTestSeam.RELEASE_JSON).writeText("[]")
        resolve("FGA-beta-1.8.7-beta.2-arm.apk").writeBytes(ByteArray(4))
        listOf(
            UpdateTestSeam.SCRIPT_RUNNING,
            UpdateTestSeam.SCRIPT_STARTING,
            UpdateTestSeam.CHALDEA_JOB,
            UpdateTestSeam.FGO_WINDOW,
        ).forEach { resolve(it).writeText("") }
    }

    @Test fun `the unit test build is not the deviceTest build`() {
        assertEquals("ci", BuildConfig.BUILD_TYPE)
        assertFalse(UpdateTestSeam.seamBuildType(BuildConfig.BUILD_TYPE))
    }

    @Test fun `the seam is absent in stable beta ci and rust builds even with its files present`() {
        val dir = seamDir()
        for (buildType in listOf("release", "ci", "beta", "rust", "debug", BuildConfig.BUILD_TYPE)) {
            val seam = UpdateTestSeam(buildType, dir)
            assertFalse(seam.enabled, buildType)
            assertFalse(seam.active, buildType)
            assertNull(seam.releaseSource(), buildType)
            assertNull(seam.assetFile("FGA-beta-1.8.7-beta.2-arm.apk"), buildType)
            assertEquals(idle, seam.applyTo(idle), buildType)
        }
        dir.deleteRecursively()
    }

    @Test fun `the deviceTest build reads the local release and forced states`() {
        val dir = seamDir()
        val seam = UpdateTestSeam("deviceTest", dir)
        assertTrue(seam.active)
        assertNotNull(seam.releaseSource())
        assertNotNull(seam.assetFile("FGA-beta-1.8.7-beta.2-arm.apk"))
        assertNull(seam.assetFile("../FGA-beta-1.8.7-beta.2-arm.apk"))
        val forced = seam.applyTo(idle)
        assertTrue(forced.scriptBusy)
        assertTrue(forced.chaldeaJob)
        assertTrue(forced.fgoLastWindow)
        assertFalse(UpdatePolicy.automaticInstallAllowed(forced))
        dir.deleteRecursively()
    }

    @Test fun `each forced state flag is read on its own`() {
        val dir = Files.createTempDirectory("seam").toFile()
        val seam = UpdateTestSeam("deviceTest", dir)
        assertEquals(idle, seam.applyTo(idle))
        dir.resolve(UpdateTestSeam.SCRIPT_STARTING).writeText("")
        assertEquals(UpdateBlock.Script, UpdatePolicy.manualBlock(seam.applyTo(idle)))
        dir.resolve(UpdateTestSeam.SCRIPT_STARTING).delete()
        dir.resolve(UpdateTestSeam.FGO_WINDOW).writeText("")
        assertNull(UpdatePolicy.manualBlock(seam.applyTo(idle)))
        assertFalse(UpdatePolicy.automaticInstallAllowed(seam.applyTo(idle)))
        assertTrue(UpdatePolicy.automaticInstallAllowed(seam.applyTo(idle.copy(screenOn = false))))
        dir.deleteRecursively()
    }
}
