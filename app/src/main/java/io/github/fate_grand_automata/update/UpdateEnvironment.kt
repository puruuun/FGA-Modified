package io.github.fate_grand_automata.update

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.PowerManager
import io.github.fate_grand_automata.BuildConfig
import io.github.fate_grand_automata.accessibility.TapperService
import io.github.fate_grand_automata.capture.CaptureController
import io.github.fate_grand_automata.capture.CaptureProxyStatus
import io.github.fate_grand_automata.capture.CaptureTracker
import io.github.fate_grand_automata.capture.chaldea.ChaldeaJobTracker
import io.github.fate_grand_automata.runner.ScriptRunnerService
import io.github.fate_grand_automata.util.GitHubReleaseSource
import io.github.fate_grand_automata.util.UpdateReleaseSource
import java.io.File

data class NetworkState(val connected: Boolean, val metered: Boolean)

interface UpdateEnvironment {
    val sdk: Int
    val installedVersion: String
    val betaChannel: Boolean
    fun nowMs(): Long
    fun conditions(): UpdateConditions
    fun network(): NetworkState
    fun canInstallPackages(): Boolean
    fun downloadDir(): File
    fun seam(): UpdateTestSeam
    fun releaseSource(): UpdateReleaseSource
    fun inspector(): ApkInspector
    fun commitInstall(file: File, onSession: (Int) -> Unit)
    fun abandonSessions()
    fun abandonSession(sessionId: Int)
    fun scheduleDaily(enabled: Boolean)
    fun scheduleRetry(enabled: Boolean)
}

class AndroidUpdateEnvironment(private val context: Context) : UpdateEnvironment {
    override val sdk: Int = Build.VERSION.SDK_INT
    override val installedVersion: String = BuildConfig.VERSION_NAME
    override val betaChannel: Boolean = betaChannel(BuildConfig.BUILD_TYPE)

    override fun nowMs() = System.currentTimeMillis()

    override fun conditions(): UpdateConditions {
        val power = context.getSystemService(PowerManager::class.java)
        val proxy = CaptureProxyStatus.state.value
        return seam().applyTo(
            UpdateConditions(
                scriptBusy = InstallGuard.scriptBusy.value,
                chaldeaJob = ChaldeaJobTracker.active.value,
                overlayOn = ScriptRunnerService.serviceStarted.value,
                captureOn = UpdatePolicy.captureActive(
                    CaptureTracker.running.value,
                    CaptureTracker.starting,
                    CaptureController.isVpnActive(),
                    proxy,
                ),
                accessibilityOn = TapperService.instance != null,
                fgoLastWindow = ForegroundGame.lastWindowIsFgo,
                screenOn = power?.isInteractive ?: true,
            ),
        )
    }

    override fun network(): NetworkState {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return NetworkState(false, true)
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        val connected = caps?.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
        return NetworkState(connected, cm.isActiveNetworkMetered)
    }

    override fun canInstallPackages(): Boolean =
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && context.packageManager.canRequestPackageInstalls()

    override fun downloadDir() = File(context.cacheDir, "update")

    override fun seam(): UpdateTestSeam {
        val dir = if (UpdateTestSeam.seamBuildType(BuildConfig.BUILD_TYPE)) {
            context.getExternalFilesDir(UpdateTestSeam.DIR_NAME)
        } else {
            null
        }
        return UpdateTestSeam(BuildConfig.BUILD_TYPE, dir)
    }

    override fun releaseSource(): UpdateReleaseSource = GitHubReleaseSource()

    override fun inspector(): ApkInspector = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
        AndroidApkInspector(context)
    } else {
        object : ApkInspector {
            override fun installed(): PackageFacts? = null
            override fun archive(file: File): PackageFacts? = null
        }
    }

    override fun commitInstall(file: File, onSession: (Int) -> Unit) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) error("In-app install needs Android 9")
        UpdateInstaller(context).commit(file, onSession)
    }

    override fun abandonSessions() = UpdateInstaller(context).abandonOwnSessions()

    override fun abandonSession(sessionId: Int) = UpdateInstaller(context).abandon(sessionId)

    override fun scheduleDaily(enabled: Boolean) = UpdateWork.scheduleDaily(context, enabled)

    override fun scheduleRetry(enabled: Boolean) = UpdateWork.scheduleRetry(context, enabled)

    companion object {
        fun betaChannel(buildType: String) = buildType == "beta" || buildType == "deviceTest"
    }
}
