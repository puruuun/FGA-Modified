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
                ProcessBuilder("/system/bin/dumpsys", "window", "displays").start()
            }.getOrNull() ?: return null

            return try {
                val output = process.inputStream.bufferedReader().use { it.readText() }
                parseFocusedPackage(output)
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
private const val SYSTEM_UI_PACKAGE = "com.android.systemui"

internal fun parseFocusedPackage(output: String): String? {
    val current = CURRENT_FOCUS_REGEX.find(output)?.groupValues?.get(1)
        ?.takeUnless { it == "null" || it == SYSTEM_UI_PACKAGE }
    if (current != null) return current

    return FOCUSED_APP_REGEX.find(output)?.groupValues?.get(1)
        ?.takeUnless { it == "null" || it == SYSTEM_UI_PACKAGE }
}
