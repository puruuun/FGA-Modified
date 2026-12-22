package io.github.fate_grand_automata.update

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.core.content.IntentCompat
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import timber.log.Timber
import java.io.File

sealed interface InstallStatus {
    val sessionId: Int

    data class Success(override val sessionId: Int) : InstallStatus
    data class PendingUserAction(val confirm: Intent, override val sessionId: Int) : InstallStatus
    data class Failure(val status: Int, val message: String?, override val sessionId: Int) : InstallStatus
}

class UpdateInstaller(private val context: Context) {
    @RequiresApi(Build.VERSION_CODES.P)
    fun commit(file: File, onSession: (Int) -> Unit) {
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(context.packageName)
            setSize(file.length())
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val sessionId = installer.createSession(params)
        try {
            onSession(sessionId)
            installer.openSession(sessionId).use { session ->
                file.inputStream().use { input ->
                    session.openWrite("base.apk", 0, file.length()).use { out ->
                        input.copyTo(out, 64 * 1024)
                        session.fsync(out)
                    }
                }
                session.commit(statusIntent().intentSender)
            }
        } catch (e: Exception) {
            runCatching { installer.abandonSession(sessionId) }
            throw e
        }
    }

    fun abandon(sessionId: Int) {
        runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
            .onFailure { Timber.w(it, "Could not abandon update session $sessionId") }
    }

    fun abandonOwnSessions() {
        val installer = context.packageManager.packageInstaller
        installer.mySessions.forEach { info ->
            runCatching { installer.abandonSession(info.sessionId) }
        }
    }

    private fun statusIntent(): PendingIntent {
        val intent = Intent(context, UpdateInstallReceiver::class.java).setPackage(context.packageName)
        val mutable = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
        return PendingIntent.getBroadcast(context, REQUEST_CODE, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutable)
    }

    companion object {
        private const val REQUEST_CODE = 1096
        const val NO_SESSION = -1

        fun parse(intent: Intent): InstallStatus {
            val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
            val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
            val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, NO_SESSION)
            return when (status) {
                PackageInstaller.STATUS_SUCCESS -> InstallStatus.Success(sessionId)

                PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                    IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)
                        ?.let { InstallStatus.PendingUserAction(it, sessionId) }
                        ?: InstallStatus.Failure(status, message, sessionId)
                }

                else -> InstallStatus.Failure(status, message, sessionId)
            }
        }
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface UpdateEntryPoint {
    fun coordinator(): UpdateCoordinator
}

class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val status = UpdateInstaller.parse(intent)
        Timber.i("Update install status: $status")
        EntryPointAccessors.fromApplication(context.applicationContext, UpdateEntryPoint::class.java)
            .coordinator()
            .onInstallStatus(status)
    }
}
