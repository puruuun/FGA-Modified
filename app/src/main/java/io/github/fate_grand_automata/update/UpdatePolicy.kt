package io.github.fate_grand_automata.update

import io.github.fate_grand_automata.capture.CaptureProxySnapshot
import java.net.URI
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes

enum class UpdateBlock {
    Script,
    ChaldeaSync,
}

data class UpdateConditions(
    val scriptBusy: Boolean,
    val chaldeaJob: Boolean,
    val overlayOn: Boolean,
    val captureOn: Boolean,
    val accessibilityOn: Boolean,
    val fgoLastWindow: Boolean,
    val screenOn: Boolean,
    val appInFront: Boolean = false,
    val editorOpen: Boolean = false,
)

object UpdatePolicy {
    val checkInterval: Duration = 1.hours
    val manualCheckInterval: Duration = 1.minutes
    val laterDuration: Duration = 24.hours
    const val IN_APP_MIN_SDK = 28
    const val SILENT_MIN_SDK = 31

    private val assetHosts = setOf(
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com",
        "github-releases.githubusercontent.com",
    )

    fun shouldCallGitHub(nowMs: Long, lastCheckMs: Long?): Boolean =
        lastCheckMs == null || nowMs < lastCheckMs || nowMs - lastCheckMs >= checkInterval.inWholeMilliseconds

    fun manualMayCallGitHub(nowMs: Long, lastManualMs: Long?): Boolean =
        lastManualMs == null || nowMs < lastManualMs || nowMs - lastManualMs >= manualCheckInterval.inWholeMilliseconds

    fun isHidden(
        version: String,
        skippedVersion: String,
        laterVersion: String,
        laterUntilMs: Long?,
        nowMs: Long,
    ): Boolean {
        if (version == skippedVersion) return true
        return laterHold(version, laterVersion, laterUntilMs, nowMs)
    }

    fun laterHold(version: String, laterVersion: String, laterUntilMs: Long?, nowMs: Long): Boolean {
        if (version != laterVersion || laterUntilMs == null) return false
        return nowMs < laterUntilMs && laterUntilMs - nowMs <= laterDuration.inWholeMilliseconds
    }

    fun declinedHold(version: String, declinedVersion: String, declinedUntilMs: Long?, nowMs: Long): Boolean {
        if (version != declinedVersion || declinedUntilMs == null) return false
        return nowMs < declinedUntilMs && declinedUntilMs - nowMs <= laterDuration.inWholeMilliseconds
    }

    fun manualBlock(c: UpdateConditions): UpdateBlock? = when {
        c.scriptBusy -> UpdateBlock.Script
        c.chaldeaJob -> UpdateBlock.ChaldeaSync
        else -> null
    }

    fun gamePlaying(c: UpdateConditions): Boolean = c.screenOn && (!c.accessibilityOn || c.fgoLastWindow)

    fun captureActive(running: Boolean, starting: Boolean, vpnActive: Boolean, proxy: CaptureProxySnapshot): Boolean =
        running ||
            starting ||
            vpnActive ||
            proxy.reading ||
            proxy.rootRulesActive ||
            proxy.rootCleanupRetrying ||
            proxy.rootDraining

    fun automaticInstallAllowed(c: UpdateConditions): Boolean =
        manualBlock(c) == null && !c.captureOn && !gamePlaying(c) && !c.appInFront && !c.editorOpen

    fun downloadAllowed(connected: Boolean, metered: Boolean, mobileDataAllowed: Boolean): Boolean =
        connected && !manualDownloadHeld(metered, mobileDataAllowed)

    fun manualDownloadHeld(metered: Boolean, mobileDataAllowed: Boolean): Boolean = metered && !mobileDataAllowed

    fun inAppInstallSupported(sdk: Int): Boolean = sdk >= IN_APP_MIN_SDK

    fun silentInstallSupported(sdk: Int): Boolean = sdk >= SILENT_MIN_SDK

    fun allowedRedirect(location: String): Boolean = runCatching {
        val uri = URI(location)
        uri.scheme == "https" && uri.host in assetHosts && uri.port == -1 && uri.userInfo == null
    }.getOrDefault(false)
}
