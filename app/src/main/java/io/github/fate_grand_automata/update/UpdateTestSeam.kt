package io.github.fate_grand_automata.update

import io.github.fate_grand_automata.util.UpdateReleaseSource
import java.io.File

class UpdateTestSeam(buildType: String, private val dir: File?) {
    val enabled: Boolean = seamBuildType(buildType)

    private val releaseFile: File? get() = if (enabled) dir?.let { File(it, RELEASE_JSON) } else null

    val active: Boolean get() = releaseFile?.isFile == true

    fun releaseSource(): UpdateReleaseSource? {
        val file = releaseFile?.takeIf { it.isFile } ?: return null
        return object : UpdateReleaseSource {
            override suspend fun releasesJson(beta: Boolean): String = file.readText()
        }
    }

    fun assetFile(apkName: String): File? {
        if (!active || apkName.isEmpty() || apkName.contains('/') || apkName.contains('\\')) return null
        return dir?.let { File(it, apkName) }?.takeIf { it.isFile }
    }

    fun forced(flag: String): Boolean = enabled && dir != null && File(dir, flag).exists()

    fun applyTo(c: UpdateConditions): UpdateConditions = if (!enabled) {
        c
    } else {
        c.copy(
            scriptBusy = c.scriptBusy || forced(SCRIPT_RUNNING) || forced(SCRIPT_STARTING),
            chaldeaJob = c.chaldeaJob || forced(CHALDEA_JOB),
            fgoLastWindow = c.fgoLastWindow || forced(FGO_WINDOW),
        )
    }

    companion object {
        const val DIR_NAME = "update-test"
        const val RELEASE_JSON = "release.json"
        const val SCRIPT_RUNNING = "script-running"
        const val SCRIPT_STARTING = "script-starting"
        const val CHALDEA_JOB = "chaldea-job"
        const val FGO_WINDOW = "fgo-window"

        fun seamBuildType(buildType: String): Boolean = buildType == "deviceTest"
    }
}
