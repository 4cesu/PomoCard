package com.pomocard

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.pomocard.study.Focus
import com.pomocard.study.Phase
import java.time.Duration
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val PHASE = "phase"

/** Wakes the phone when a round ends, even with the screen off. */
object TimerAlarm {
    fun set(context: Context, focus: Focus?) {
        val alarms = context.getSystemService(AlarmManager::class.java)
        val endsAt = focus?.endsAt
        val intent = Intent(context, TimerReceiver::class.java).putExtra(PHASE, focus?.phase?.name)
        val pending = PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        Notices.clearTimer(context)
        when {
            endsAt == null -> alarms.cancel(pending)
            // Without permission for exact alarms Android may deliver it a little late.
            Build.VERSION.SDK_INT >= 31 && !alarms.canScheduleExactAlarms() ->
                alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAt, pending)
            else -> alarms.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, endsAt, pending)
        }
    }
}

class TimerReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val phase = Phase.entries.find { it.name == intent.getStringExtra(PHASE) } ?: return
        Notices.roundOver(context, phase)
    }
}

/** Sets the alarm again after the phone restarted or the app was updated. */
class RestartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as PomocardApp
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) Notices.updated(context, app.updater.installed)
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.timer.restoreAlarm()
            } finally {
                pending.finish()
            }
        }
    }
}

/** Reminds the user once a day, only when cards are waiting. Each run plans the next one. */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as PomocardApp
        val minute = app.settings.reminder.first() ?: return Result.success()
        val due = app.db.dao().dueCount(System.currentTimeMillis())
        if (due > 0) Notices.cardsWaiting(applicationContext, due)
        plan(applicationContext, minute, ExistingWorkPolicy.APPEND_OR_REPLACE)
        return Result.success()
    }

    companion object {
        private const val WORK = "reminder"

        /** @param minute minutes after midnight, or null to turn the reminder off. */
        fun set(context: Context, minute: Int?) {
            if (minute == null) WorkManager.getInstance(context).cancelUniqueWork(WORK) else plan(context, minute, ExistingWorkPolicy.REPLACE)
        }

        private fun plan(context: Context, minute: Int, policy: ExistingWorkPolicy) {
            val request = OneTimeWorkRequestBuilder<ReminderWorker>().setInitialDelay(untilNext(minute, LocalDateTime.now())).build()
            WorkManager.getInstance(context).enqueueUniqueWork(WORK, policy, request)
        }

        fun untilNext(minute: Int, now: LocalDateTime, zone: ZoneId = ZoneId.systemDefault()): Duration {
            val today = now.toLocalDate().atTime(LocalTime.ofSecondOfDay(minute * 60L))
            val next = if (today > now) today else today.plusDays(1)
            return Duration.between(now.atZone(zone), next.atZone(zone))
        }
    }
}
