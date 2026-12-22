package com.pomocard.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pomocard.Notices
import com.pomocard.PomocardApp
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.first

private const val HOURS_BETWEEN_CHECKS = 12L

/** Looks for a new version while the app is closed, and tells the user once per version. */
class UpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PomocardApp
        val release = app.updater.check() ?: return Result.success()
        if (app.settings.noticedVersion.first() == release.version) return Result.success()
        Notices.updateReady(applicationContext, release)
        app.settings.setNoticedVersion(release.version)
        return Result.success()
    }

    companion object {
        fun plan(context: Context) {
            val request = PeriodicWorkRequestBuilder<UpdateWorker>(HOURS_BETWEEN_CHECKS, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork("update", ExistingPeriodicWorkPolicy.KEEP, request)
        }
    }
}
