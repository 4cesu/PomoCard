package com.pomocard.ui

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pomocard.PomocardApp
import com.pomocard.ReminderWorker
import com.pomocard.data.BackupError
import com.pomocard.study.TimerLengths
import java.io.ByteArrayOutputStream
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val MAX_BACKUP_BYTES = 20 * 1024 * 1024

data class BackupStatus(val text: String, val isError: Boolean = false, val busy: Boolean = false)

class SettingsViewModel(private val app: PomocardApp) : ViewModel() {
    val lengths: StateFlow<TimerLengths> = app.settings.lengths.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), TimerLengths())

    /** Minutes after midnight, or null when off. */
    val reminder: StateFlow<Int?> = app.settings.reminder.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
    val backup = MutableStateFlow<BackupStatus?>(null)

    fun setLengths(lengths: TimerLengths) {
        viewModelScope.launch { app.settings.setLengths(lengths) }
    }

    fun setReminder(minute: Int?) {
        viewModelScope.launch {
            app.settings.setReminder(minute)
            ReminderWorker.set(app, minute)
        }
    }

    fun export(target: Uri) = work("Saving your backup…") {
        val text = app.backup.export()
        withContext(Dispatchers.IO) {
            // "wt" empties the file first, so an older and longer backup leaves nothing behind.
            val out = app.contentResolver.openOutputStream(target, "wt") ?: throw IOException("No output")
            out.use { it.write(text.toByteArray()) }
        }
        "Backup saved. Keep the file somewhere safe, like your cloud storage."
    }

    fun restore(source: Uri) = work("Restoring your backup…") {
        val restored = app.backup.restore(withContext(Dispatchers.IO) { readText(app, source) })
        ReminderWorker.set(app, app.settings.reminder.first())
        "Restored ${plural(restored.decks, "deck")} and ${plural(restored.cards, "card")}. AI keys aren't in backup files. Sign in to get them back, or add them again."
    }

    private fun readText(context: Context, source: Uri): String {
        val input = context.contentResolver.openInputStream(source) ?: throw IOException("No input")
        val bytes = input.use { stream ->
            val buffer = ByteArrayOutputStream()
            val chunk = ByteArray(64 * 1024)
            while (true) {
                val count = stream.read(chunk)
                if (count < 0) break
                buffer.write(chunk, 0, count)
                if (buffer.size() > MAX_BACKUP_BYTES) throw BackupError("This file is too big to be a Pomocard backup.")
            }
            buffer.toByteArray()
        }
        return String(bytes)
    }

    private fun work(busy: String, action: suspend () -> String) {
        if (backup.value?.busy == true) return
        backup.value = BackupStatus(busy, busy = true)
        viewModelScope.launch {
            backup.value = try {
                BackupStatus(action())
            } catch (e: BackupError) {
                BackupStatus(e.message.orEmpty(), isError = true)
            } catch (_: IOException) {
                BackupStatus("Couldn't use that file. Pick another place and try again.", isError = true)
            } catch (_: SecurityException) {
                BackupStatus("Android didn't allow Pomocard to use that file. Pick it again.", isError = true)
            }
        }
    }
}
