package io.github.fate_grand_automata.update

import io.github.fate_grand_automata.capture.CaptureProxySnapshot
import io.github.fate_grand_automata.capture.CaptureProxyState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class UpdatePolicyTest {
    private val minute = 60_000L
    private val idle = UpdateConditions(
        scriptBusy = false,
        chaldeaJob = false,
        overlayOn = false,
        captureOn = false,
        accessibilityOn = true,
        fgoLastWindow = false,
        screenOn = true,
    )

    @Test fun `GitHub is called at most once per 1 hour`() {
        val last = 1_000_000L
        assertTrue(UpdatePolicy.shouldCallGitHub(last, null))
        assertFalse(UpdatePolicy.shouldCallGitHub(last + 59 * minute, last))
        assertFalse(UpdatePolicy.shouldCallGitHub(last + 60 * minute - 1, last))
        assertTrue(UpdatePolicy.shouldCallGitHub(last + 60 * minute, last))
        assertTrue(UpdatePolicy.shouldCallGitHub(last - minute, last))
    }

    @Test fun `a manual check may call GitHub once per minute`() {
        val last = 1_000_000L
        assertTrue(UpdatePolicy.manualMayCallGitHub(last, null))
        assertFalse(UpdatePolicy.manualMayCallGitHub(last + minute - 1, last))
        assertTrue(UpdatePolicy.manualMayCallGitHub(last + minute, last))
        assertTrue(UpdatePolicy.manualMayCallGitHub(last - 1, last))
    }

    @Test fun `Later hides only that version for 24 hours`() {
        val now = 5_000_000L
        val until = now + 24 * 60 * minute
        assertTrue(UpdatePolicy.isHidden("1.8.7", "", "1.8.7", until, now))
        assertTrue(UpdatePolicy.isHidden("1.8.7", "", "1.8.7", until, until - 1))
        assertFalse(UpdatePolicy.isHidden("1.8.7", "", "1.8.7", until, until))
        assertFalse(UpdatePolicy.isHidden("1.8.8", "", "1.8.7", until, now))
        assertFalse(UpdatePolicy.isHidden("1.8.7", "", "1.8.7", null, now))
        assertFalse(UpdatePolicy.isHidden("1.8.7", "", "1.8.7", now + 48 * 60 * minute, now))
    }

    @Test fun `Skip this version hides that version for good and no other`() {
        assertTrue(UpdatePolicy.isHidden("1.8.7", "1.8.7", "", null, Long.MAX_VALUE))
        assertFalse(UpdatePolicy.isHidden("1.8.8", "1.8.7", "", null, 0))
    }

    @Test fun `a running script blocks manual and automatic installs`() {
        val c = idle.copy(scriptBusy = true)
        assertEquals(UpdateBlock.Script, UpdatePolicy.manualBlock(c))
        assertFalse(UpdatePolicy.automaticInstallAllowed(c))
    }

    @Test fun `a Chaldea sync job blocks manual and automatic installs`() {
        val c = idle.copy(chaldeaJob = true)
        assertEquals(UpdateBlock.ChaldeaSync, UpdatePolicy.manualBlock(c))
        assertFalse(UpdatePolicy.automaticInstallAllowed(c))
    }

    @Test fun `the overlay service on with no script counts as idle`() {
        val c = idle.copy(overlayOn = true)
        assertNull(UpdatePolicy.manualBlock(c))
        assertTrue(UpdatePolicy.automaticInstallAllowed(c))
    }

    @Test fun `FGA's own screen in front blocks automatic installs only`() {
        val c = idle.copy(appInFront = true)
        assertNull(UpdatePolicy.manualBlock(c))
        assertFalse(UpdatePolicy.automaticInstallAllowed(c))
        assertTrue(UpdatePolicy.automaticInstallAllowed(c.copy(appInFront = false)))
    }

    @Test fun `log capture counts as on while the root rules, their cleanup, the drain or a start are pending`() {
        val idle = CaptureProxySnapshot(state = CaptureProxyState.Listening(8080))
        assertFalse(UpdatePolicy.captureActive(false, false, false, idle))
        assertTrue(UpdatePolicy.captureActive(true, false, false, idle))
        assertTrue(UpdatePolicy.captureActive(false, true, false, idle))
        assertTrue(UpdatePolicy.captureActive(false, false, true, idle))
        assertTrue(UpdatePolicy.captureActive(false, false, false, idle.copy(reading = true)))
        assertTrue(UpdatePolicy.captureActive(false, false, false, idle.copy(rootRulesActive = true)))
        assertTrue(UpdatePolicy.captureActive(false, false, false, idle.copy(rootCleanupRetrying = true)))
        assertTrue(UpdatePolicy.captureActive(false, false, false, idle.copy(rootDraining = true)))
    }

    @Test fun `an open Skill Maker blocks automatic installs only`() {
        val c = idle.copy(editorOpen = true)
        assertNull(UpdatePolicy.manualBlock(c))
        assertFalse(UpdatePolicy.automaticInstallAllowed(c))
        assertTrue(UpdatePolicy.automaticInstallAllowed(c.copy(editorOpen = false)))
    }

    @Test fun `a declined version is held for 24 hours and a clock set back does not stretch it`() {
        val day = 24 * 60 * 60_000L
        assertTrue(UpdatePolicy.declinedHold("1.8.7", "1.8.7", 1_000L + day, 1_000L))
        assertFalse(UpdatePolicy.declinedHold("1.8.7", "1.8.7", 1_000L + day, 1_000L + day))
        assertFalse(UpdatePolicy.declinedHold("1.8.8", "1.8.7", 1_000L + day, 1_000L))
        assertFalse(UpdatePolicy.declinedHold("1.8.7", "1.8.7", 1_000L + day, 1_000L - day))
        assertFalse(UpdatePolicy.declinedHold("1.8.7", "1.8.7", null, 1_000L))
    }

    @Test fun `log capture blocks automatic installs only`() {
        val c = idle.copy(captureOn = true)
        assertNull(UpdatePolicy.manualBlock(c))
        assertFalse(UpdatePolicy.automaticInstallAllowed(c))
    }

    @Test fun `FGO as the last window with the screen on blocks automatic installs only`() {
        val c = idle.copy(fgoLastWindow = true)
        assertNull(UpdatePolicy.manualBlock(c))
        assertFalse(UpdatePolicy.automaticInstallAllowed(c))
    }

    @Test fun `screen off counts as not playing`() {
        assertTrue(UpdatePolicy.automaticInstallAllowed(idle.copy(fgoLastWindow = true, screenOn = false)))
    }

    @Test fun `without the accessibility service automatic installs wait for the screen to be off`() {
        assertFalse(UpdatePolicy.automaticInstallAllowed(idle.copy(accessibilityOn = false)))
        assertTrue(UpdatePolicy.automaticInstallAllowed(idle.copy(accessibilityOn = false, screenOn = false)))
    }

    @Test fun `automatic downloads use metered networks only with the mobile data setting`() {
        assertTrue(UpdatePolicy.downloadAllowed(connected = true, metered = false, mobileDataAllowed = false))
        assertFalse(UpdatePolicy.downloadAllowed(connected = true, metered = true, mobileDataAllowed = false))
        assertTrue(UpdatePolicy.downloadAllowed(connected = true, metered = true, mobileDataAllowed = true))
        assertFalse(UpdatePolicy.downloadAllowed(connected = false, metered = false, mobileDataAllowed = true))
    }

    @Test fun `Update now on a metered network waits for Wi-Fi unless mobile data is allowed`() {
        assertTrue(UpdatePolicy.manualDownloadHeld(metered = true, mobileDataAllowed = false))
        assertFalse(UpdatePolicy.manualDownloadHeld(metered = true, mobileDataAllowed = true))
        assertFalse(UpdatePolicy.manualDownloadHeld(metered = false, mobileDataAllowed = false))
    }

    @Test fun `redirects are followed only to GitHub release asset hosts over https`() {
        assertTrue(
            UpdatePolicy.allowedRedirect("https://release-assets.githubusercontent.com/github-production/x?sig=1"),
        )
        assertTrue(
            UpdatePolicy.allowedRedirect("https://objects.githubusercontent.com/github-production-release-asset/x"),
        )
        for (url in listOf(
            "http://release-assets.githubusercontent.com/x",
            "https://evil.example/x",
            "https://release-assets.githubusercontent.com.evil.example/x",
            "https://user@release-assets.githubusercontent.com/x",
            "https://release-assets.githubusercontent.com:8443/x",
            "https://github.com/puruuun/FGA-Modified/releases/download/v1/x.apk",
            "not a url",
        )) {
            assertFalse(UpdatePolicy.allowedRedirect(url), url)
        }
    }

    @Test fun `in-app installs need Android 9 and silent installs Android 12`() {
        assertFalse(UpdatePolicy.inAppInstallSupported(24))
        assertFalse(UpdatePolicy.inAppInstallSupported(27))
        assertTrue(UpdatePolicy.inAppInstallSupported(28))
        assertFalse(UpdatePolicy.silentInstallSupported(30))
        assertTrue(UpdatePolicy.silentInstallSupported(31))
    }
}
