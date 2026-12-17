package io.github.fate_grand_automata.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.android.EntryPointAccessors
import timber.log.Timber
import java.util.concurrent.TimeUnit

object UpdateWork {
    private const val DAILY = "update_daily_check"
    private const val RETRY = "update_install_retry"

    fun scheduleDaily(context: Context, enabled: Boolean) {
        runCatching {
            val work = WorkManager.getInstance(context)
            if (enabled) {
                work.enqueueUniquePeriodicWork(
                    DAILY,
                    ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<UpdateCheckWorker>(1, TimeUnit.DAYS)
                        .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                        .build(),
                )
            } else {
                work.cancelUniqueWork(DAILY)
            }
        }.onFailure { Timber.w(it, "Could not schedule the daily update check") }
    }

    fun scheduleRetry(context: Context, enabled: Boolean) {
        runCatching {
            val work = WorkManager.getInstance(context)
            if (enabled) {
                work.enqueueUniquePeriodicWork(
                    RETRY,
                    ExistingPeriodicWorkPolicy.KEEP,
                    PeriodicWorkRequestBuilder<UpdateInstallRetryWorker>(15, TimeUnit.MINUTES).build(),
                )
            } else {
                work.cancelUniqueWork(RETRY)
            }
        }.onFailure { Timber.w(it, "Could not schedule the update install retry") }
    }

    internal fun coordinator(context: Context): UpdateCoordinator =
        EntryPointAccessors.fromApplication(context.applicationContext, UpdateEntryPoint::class.java).coordinator()
}

class UpdateCheckWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        UpdateWork.coordinator(applicationContext).backgroundRun()
        return Result.success()
    }
}

class UpdateInstallRetryWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        UpdateWork.coordinator(applicationContext).tryAutoInstall()
        return Result.success()
    }
}
