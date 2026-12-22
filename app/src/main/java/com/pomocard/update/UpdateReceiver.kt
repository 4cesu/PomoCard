package com.pomocard.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import androidx.core.content.IntentCompat
import com.pomocard.PomocardApp

/** Android's answer to an update. After a success the app has already been replaced. */
class UpdateReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val updater = (context.applicationContext as PomocardApp).updater
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_SUCCESS -> Unit
            PackageInstaller.STATUS_PENDING_USER_ACTION ->
                IntentCompat.getParcelableExtra(intent, Intent.EXTRA_INTENT, Intent::class.java)?.let(updater::ask)
            PackageInstaller.STATUS_FAILURE_ABORTED -> updater.failed(null)
            else -> {
                Log.w("Pomocard", "Update failed: $status ${intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)}")
                updater.failed(
                    if (status == PackageInstaller.STATUS_FAILURE_STORAGE) "There isn't enough free space for the update." else "Android couldn't install the update. Try again later.",
                )
            }
        }
    }
}
