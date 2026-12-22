package com.pomocard.ui

import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.CreateDocument
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimeInput
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pomocard.Notices
import com.pomocard.data.ApiKey
import com.pomocard.data.AppTheme
import com.pomocard.study.TimerLengths
import com.pomocard.update.Updater
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private const val DEFAULT_REMINDER = 18 * 60

@Composable
fun SettingsScreen(
    vm: SettingsViewModel,
    account: AccountViewModel,
    updater: Updater,
    current: AppTheme,
    keys: List<ApiKey>,
    onTheme: (AppTheme) -> Unit,
    onKeys: () -> Unit,
    onTimer: () -> Unit,
    onBackup: () -> Unit,
    onBack: () -> Unit,
) {
    val context = LocalContext.current
    val lengths by vm.lengths.collectAsStateWithLifecycle()
    val reminder by vm.reminder.collectAsStateWithLifecycle()
    val update by updater.status.collectAsStateWithLifecycle()
    var pickingTime by rememberSaveable { mutableStateOf(false) }
    val askToNotify = rememberNoticePermission()
    FormPage {
        ScreenTitle("Settings", onBack = onBack)
        SectionTitle("Theme", Modifier.padding(top = 14.dp, bottom = 10.dp))
        Row(Modifier.fillMaxWidth().selectableGroup()) {
            AppTheme.entries.forEach { theme ->
                ThemeSwatch(theme, theme == current, { onTheme(theme) }, Modifier.weight(1f))
            }
        }
        AccountSection(account)
        SectionTitle("Studying", Modifier.padding(top = 26.dp, bottom = 2.dp))
        SettingRow("AI keys", keysSummary(keys), onKeys)
        SettingRow("Timer", "${lengths.focus} min focus, ${lengths.rest} min break", onTimer)
        SettingRow("Daily reminder", reminderSummary(reminder, Notices.allowed(context)), { pickingTime = true })
        SettingRow("Backup file", "Save or restore your decks", onBackup)
        SettingRow("App updates", updateSummary(update, updater.installed), updater::checkNow)
    }
    if (pickingTime) {
        ReminderDialog(reminder, { pickingTime = false }) { minute ->
            pickingTime = false
            vm.setReminder(minute)
            if (minute != null) askToNotify()
        }
    }
}

private fun keysSummary(keys: List<ApiKey>): String {
    val ready = keys.count { it.isReady(System.currentTimeMillis()) }
    return if (keys.isEmpty()) "None yet" else "$ready of ${keys.size} ready"
}

private fun reminderSummary(minute: Int?, allowed: Boolean): String {
    if (minute == null) return "Off"
    val time = LocalTime.ofSecondOfDay(minute * 60L).format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    return if (allowed) "Every day at $time, when cards are waiting" else "Set for $time, but notifications are off for Pomocard in Android's settings"
}

@Composable
fun SettingRow(title: String, detail: String, onClick: () -> Unit) {
    Column(Modifier.fillMaxWidth().clickable(onClick = onClick).heightIn(min = 64.dp).padding(vertical = 10.dp), Arrangement.Center) {
        Text(title, style = MaterialTheme.typography.titleMedium)
        SoftText(detail, small = true)
    }
    HorizontalDivider()
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReminderDialog(current: Int?, onDismiss: () -> Unit, onSet: (Int?) -> Unit) {
    val start = current ?: DEFAULT_REMINDER
    val time = rememberTimePickerState(start / 60, start % 60, DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Daily reminder") },
        text = { Box(Modifier.fillMaxWidth(), Alignment.Center) { TimeInput(time) } },
        confirmButton = { TextButton({ onSet(time.hour * 60 + time.minute) }) { Text("Remind me") } },
        dismissButton = {
            if (current != null) TextButton({ onSet(null) }) { Text("Turn off") } else TextButton(onDismiss) { Text("Cancel") }
        },
    )
}

@Composable
fun TimerScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val lengths by vm.lengths.collectAsStateWithLifecycle()
    FormPage {
        ScreenTitle("Timer", onBack = onBack)
        SoftText("Study in short rounds with breaks in between. Every fourth break is a long one. Changes start with your next round.")
        Minutes("Focus", listOf(15, 25, 35, 45, 60), lengths.focus) { vm.setLengths(lengths.copy(focus = it)) }
        Minutes("Break", listOf(3, 5, 10, 15), lengths.rest) { vm.setLengths(lengths.copy(rest = it)) }
        Minutes("Long break", listOf(10, 15, 20, 30), lengths.longRest) { vm.setLengths(lengths.copy(longRest = it)) }
    }
}

@Composable
private fun Minutes(title: String, options: List<Int>, chosen: Int, onPick: (Int) -> Unit) {
    SectionTitle(title, Modifier.padding(top = 22.dp, bottom = 10.dp))
    Chips((options + chosen).distinct().sorted(), { "$it min" }, { it == chosen }, onPick)
}

@Composable
fun BackupScreen(vm: SettingsViewModel, onBack: () -> Unit) {
    val status by vm.backup.collectAsStateWithLifecycle()
    val save = rememberLauncherForActivityResult(CreateDocument("application/json")) { uri -> if (uri != null) vm.export(uri) }
    val open = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) vm.restore(uri) }
    val ready = status?.busy != true
    FormPage(spacing = 14) {
        ScreenTitle("Backup file", onBack = onBack)
        SoftText("One file with all your decks, cards, review history and settings. Your AI keys are never in it, but they come back when you sign in to your account.")
        StatusLine(status?.text, status?.isError == true)
        MainButton("Save a backup", { save.launch("Pomocard ${LocalDate.now()}.json") }, enabled = ready)
        SecondButton("Restore from a file", { if (ready) open.launch(arrayOf("application/json", "application/octet-stream", "text/plain")) })
        SoftText("Restoring adds to what you have. Decks you deleted come back, and newer changes on this device stay.", small = true)
    }
}

@Composable
private fun ThemeSwatch(theme: AppTheme, selected: Boolean, onClick: () -> Unit, modifier: Modifier) {
    val palette = theme.palette
    val colors = MaterialTheme.colorScheme
    Column(
        modifier
            .clip(RoundedCornerShape(16.dp))
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .padding(vertical = 10.dp),
        Arrangement.spacedBy(6.dp),
        Alignment.CenterHorizontally,
    ) {
        Box(
            Modifier
                .size(64.dp)
                .border(3.dp, if (selected) colors.primary else Color.Transparent, CircleShape)
                .padding(6.dp)
                .background(palette.background, CircleShape)
                .border(2.dp, colors.outlineVariant, CircleShape),
            Alignment.Center,
        ) { Box(Modifier.size(24.dp).background(palette.main, CircleShape)) }
        Text(
            theme.name,
            style = MaterialTheme.typography.bodySmall,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Normal,
        )
    }
}
