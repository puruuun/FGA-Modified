package io.github.fate_grand_automata.root

import android.content.Context
import android.content.Intent
import android.os.IBinder
import androidx.annotation.Keep
import com.topjohnwu.superuser.ipc.RootService
import io.github.fate_grand_automata.shizuku.ShizukuUserService

@Keep
class PrivilegedRootService : RootService() {
    private var service: RootUserService? = null

    override fun onBind(intent: Intent): IBinder = RootUserService(this).also { service = it }

    override fun onUnbind(intent: Intent): Boolean {
        service?.releaseMirrors()
        service = null
        return false
    }

    override fun onDestroy() {
        service?.releaseMirrors()
        service = null
        super.onDestroy()
    }

    private class RootUserService(context: Context) : ShizukuUserService(context) {
        override fun destroy() {
            releaseMirrors()
        }

        override fun foregroundPackage(): String? =
            runCatching { super.foregroundPackage() }.getOrNull() ?: readFocusedPackageFromDumpsys()

        private fun readFocusedPackageFromDumpsys(): String? {
            val process = runCatching {
                ProcessBuilder("/system/bin/dumpsys", "window", "displays").redirectErrorStream(true).start()
            }.getOrNull() ?: return null

            return try {
                process.inputStream.bufferedReader().useLines(::focusedPackageFromLines)
            } catch (_: Exception) {
                null
            } finally {
                process.destroy()
            }
        }
    }
}

private val CURRENT_FOCUS_REGEX = Regex("""mCurrentFocus=Window\{[^}]*\s+([A-Za-z0-9_.]+)/""")
private val FOCUSED_APP_REGEX = Regex("""mFocusedApp=ActivityRecord\{[^}]*\s+([A-Za-z0-9_.]+)/""")
private val DISPLAY_ID = Regex("""^\s*Display:\s+mDisplayId=(\d+)\b""")

internal fun focusedPackageFromLines(lines: Sequence<String>): String? {
    fun Regex.packageName(line: String) = find(line)?.groupValues?.get(1)
        ?.takeUnless { it == "null" || it == "com.android.systemui" }

    var primary = true
    var fallback: String? = null
    for (line in lines) {
        if ("mDisplayId=" in line) {
            DISPLAY_ID.find(line)?.let { primary = it.groupValues[1] == "0" }
        }
        if (!primary) continue
        if ("mCurrentFocus=" in line) CURRENT_FOCUS_REGEX.packageName(line)?.let { return it }
        if ("mFocusedApp=" in line && fallback == null) fallback = FOCUSED_APP_REGEX.packageName(line)
    }
    return fallback
}
