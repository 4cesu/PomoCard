package com.pomocard.ui

import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.DisplayMode
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.Duration
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

private val DAY_MS = Duration.ofDays(1).toMillis()

fun examText(examDay: Long?): String {
    if (examDay == null) return "Not set. Add one and no review is planned after it."
    val date = LocalDate.ofEpochDay(examDay)
    return "${if (date < LocalDate.now()) "Was on" else "On"} ${date.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.LONG))}"
}

/** The picker works in UTC midnights, which match whole days since 1970 exactly. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExamDialog(examDay: Long?, layout: Layout, onDismiss: () -> Unit, onSet: (LocalDate?) -> Unit) {
    val today = LocalDate.now()
    val state = rememberDatePickerState(
        initialSelectedDateMillis = examDay?.times(DAY_MS),
        // The calendar is too tall for a phone on its side, so the date is typed there.
        initialDisplayMode = if (layout.short) DisplayMode.Input else DisplayMode.Picker,
        yearRange = today.year..today.year + 10,
        selectableDates = object : SelectableDates {
            override fun isSelectableDate(utcTimeMillis: Long) = utcTimeMillis / DAY_MS >= today.toEpochDay()
        },
    )
    val chosen = state.selectedDateMillis
    DatePickerDialog(
        onDismissRequest = onDismiss,
        confirmButton = {
            TextButton({ onSet(chosen?.let { LocalDate.ofEpochDay(it / DAY_MS) }) }, enabled = chosen != null) { Text("Save") }
        },
        dismissButton = {
            if (examDay != null) TextButton({ onSet(null) }) { Text("Remove date") } else TextButton(onDismiss) { Text("Cancel") }
        },
    ) {
        DatePicker(state, title = { Text("When is the exam?", Modifier.padding(start = 24.dp, top = 16.dp)) }, showModeToggle = !layout.short)
    }
}
