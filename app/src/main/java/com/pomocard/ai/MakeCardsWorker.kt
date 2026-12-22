package com.pomocard.ai

import android.content.Context
import android.database.SQLException
import android.util.Log
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import com.pomocard.Notices
import com.pomocard.PomocardApp
import com.pomocard.data.JobStatus
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException

private const val WORK = "make-cards"
private const val JOB_ID = "job"

/** Makes cards in the background, so leaving the app doesn't stop it. Android may pause it; it then carries on by itself. */
class MakeCardsWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {

    override suspend fun doWork(): Result {
        val app = applicationContext as PomocardApp
        val dao = app.db.aiDao()
        val id = inputData.getString(JOB_ID) ?: return Result.failure()
        try {
            app.jobs.run(id)
        } catch (e: SQLException) {
            Log.e("Pomocard", "Saving made cards failed", e)
            dao.setJobStatus(id, JobStatus.Failed, "Pomocard couldn't save the cards. Check that your device has free space.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Otherwise the job would say "Making your cards" forever.
            Log.e("Pomocard", "Making cards stopped", e)
            dao.setJobStatus(id, JobStatus.Failed, "Something went wrong while making the cards. Try again.")
        }
        val job = dao.job(id) ?: return Result.success()
        val resumeAt = job.resumeAt
        if (job.status == JobStatus.Paused && resumeAt != null) {
            enqueue(applicationContext, id, resumeAt - System.currentTimeMillis(), ExistingWorkPolicy.APPEND_OR_REPLACE)
        }
        if (job.status == JobStatus.Ready) Notices.cardsReady(applicationContext, job.name)
        return Result.success()
    }

    companion object {
        fun start(context: Context, jobId: String) = enqueue(context, jobId, 0, ExistingWorkPolicy.REPLACE)

        fun stop(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(WORK)
        }

        private fun enqueue(context: Context, jobId: String, delayMs: Long, policy: ExistingWorkPolicy) {
            val request = OneTimeWorkRequestBuilder<MakeCardsWorker>()
                .setInputData(workDataOf(JOB_ID to jobId))
                .setInitialDelay(delayMs.coerceAtLeast(0), TimeUnit.MILLISECONDS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build())
                .build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
        }
    }
}
