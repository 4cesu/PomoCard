package com.pomocard

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.pomocard.study.Phase
import com.pomocard.ui.plural
import com.pomocard.update.AppRelease

/** Every notification the app can show. Without permission they are simply skipped. */
object Notices {
    private const val CARDS = "cards"
    private const val CARDS_ID = 1
    private const val TIMER = "timer"
    private const val TIMER_ID = 2
    private const val REMINDER = "reminder"
    private const val REMINDER_ID = 3
    private const val UPDATE = "update"
    private const val UPDATE_ID = 4

    fun allowed(context: Context) = Build.VERSION.SDK_INT < 33 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED

    fun roundOver(context: Context, phase: Phase) = if (phase == Phase.Focus) {
        show(context, TIMER, "Focus timer", TIMER_ID, "Time for a break", "Finish the card you're on, then rest.")
    } else {
        show(context, TIMER, "Focus timer", TIMER_ID, "Break's over", "Ready for the next round?")
    }

    fun clearTimer(context: Context) = NotificationManagerCompat.from(context).cancel(TIMER_ID)

    fun cardsWaiting(context: Context, due: Int) = show(
        context, REMINDER, "Daily reminder", REMINDER_ID, "${plural(due, "card")} to review", "A short session now keeps them in your memory.",
    )

    fun cardsReady(context: Context, name: String) =
        show(context, CARDS, "New cards", CARDS_ID, "Your cards are ready to check", name)

    fun updateReady(context: Context, release: AppRelease) =
        show(context, UPDATE, "App updates", UPDATE_ID, "Pomocard ${release.version} is here", release.notes.ifEmpty { "Tap to update." }, popUp = false)

    fun updated(context: Context, version: String) =
        show(context, UPDATE, "App updates", UPDATE_ID, "Pomocard is updated", "You now have version $version. Tap to open it.", popUp = false)

    /** Once the app is open, it shows updates itself. */
    fun clearUpdate(context: Context) = NotificationManagerCompat.from(context).cancel(UPDATE_ID)

    private fun show(context: Context, channel: String, channelName: String, id: Int, title: String, text: String, popUp: Boolean = true) {
        if (!allowed(context)) return
        val manager = NotificationManagerCompat.from(context)
        manager.createNotificationChannel(NotificationChannel(channel, channelName, if (popUp) NotificationManager.IMPORTANCE_HIGH else NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(
            context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val notice = NotificationCompat.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_notice)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        try {
            manager.notify(id, notice)
        } catch (_: SecurityException) {
            // Permission was taken away a moment ago.
        }
    }
}
