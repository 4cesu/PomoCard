package com.pomocard.ui

import android.content.ActivityNotFoundException
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pomocard.update.UpdateStatus
import com.pomocard.update.Updater

/** Offers a new version. @param allowed false while studying, so it never gets in the way. */
@Composable
fun UpdateDialog(updater: Updater, allowed: Boolean) {
    val status by updater.status.collectAsStateWithLifecycle()
    val context = LocalContext.current
    LaunchedEffect(status.question) {
        val question = status.question ?: return@LaunchedEffect
        updater.asked()
        try {
            context.startActivity(question)
        } catch (_: ActivityNotFoundException) {
            updater.failed("Android couldn't install the update. Try again later.")
        }
    }
    val release = status.release
    if (release == null || !status.showing || !allowed) return
    AlertDialog(
        onDismissRequest = { if (status.progress == null) updater.later() },
        title = { Text("Version ${release.version} is here") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (release.notes.isNotEmpty()) {
                    Text(
                        release.notes,
                        Modifier.heightIn(max = 280.dp).weight(1f, fill = false).verticalScroll(rememberScrollState()),
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                UpdateProgress(status)
            }
        },
        confirmButton = {
            TextButton(updater::update, enabled = !status.busy) { Text(if (status.problem == null) "Update now" else "Try again") }
        },
        dismissButton = { TextButton(updater::later, enabled = status.progress == null) { Text("Later") } },
    )
}

@Composable
private fun UpdateProgress(status: UpdateStatus) {
    val progress = status.progress
    when {
        progress != null -> {
            LinearProgressIndicator({ progress }, Modifier.fillMaxWidth(), drawStopIndicator = {})
            SoftText("Downloading, ${(progress * 100).toInt()}%", small = true)
        }
        status.installing -> {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            SoftText("Installing. Pomocard closes by itself, then you can open it again.", small = true)
        }
        status.problem != null -> StatusLine(status.problem, isError = true)
        else -> SoftText("Your cards and settings stay. Android may ask you to confirm.", small = true)
    }
}

fun updateSummary(status: UpdateStatus, installed: String) = "Version $installed. " + when {
    status.checking -> "Checking for updates…"
    status.release != null -> "Version ${status.release.version} is ready to install"
    status.problem != null -> status.problem
    else -> "Tap to check for updates"
}
