package com.pomocard.data

import android.content.Context
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pomocard.study.Focus
import com.pomocard.study.Phase
import com.pomocard.study.TimerLengths
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.json.JSONObject

enum class AppTheme { White, Dark, Blue, Pink }

private val Context.dataStore by preferencesDataStore("settings")
private val THEME = stringPreferencesKey("theme")
private val WELCOMED = booleanPreferencesKey("welcomed")
private val FOCUS = stringPreferencesKey("focus")
private val FOCUS_MINUTES = intPreferencesKey("focusMinutes")
private val REST_MINUTES = intPreferencesKey("restMinutes")
private val LONG_REST_MINUTES = intPreferencesKey("longRestMinutes")
private val REMINDER = intPreferencesKey("reminderMinute")

class SettingsStore(private val context: Context) {
    private val saved = context.dataStore.data

    /** The chosen theme, or null until the user picks one. */
    val theme: Flow<AppTheme?> = saved.map { all -> AppTheme.entries.find { it.name == all[THEME] } }

    /** True once the user is past the welcome screen. */
    val welcomed: Flow<Boolean> = saved.map { it[WELCOMED] == true }

    val lengths: Flow<TimerLengths> = saved.map {
        val usual = TimerLengths()
        TimerLengths(it[FOCUS_MINUTES] ?: usual.focus, it[REST_MINUTES] ?: usual.rest, it[LONG_REST_MINUTES] ?: usual.longRest)
    }

    /** The round that is running, if any. */
    val focus: Flow<Focus?> = saved.map { it[FOCUS]?.let(::readFocus) }

    /** Minutes after midnight for the daily reminder, or null when it is off. */
    val reminder: Flow<Int?> = saved.map { it[REMINDER] }

    suspend fun setTheme(theme: AppTheme) = change { it[THEME] = theme.name }

    suspend fun setWelcomed() = change { it[WELCOMED] = true }

    suspend fun setLengths(lengths: TimerLengths) = change {
        it[FOCUS_MINUTES] = lengths.focus
        it[REST_MINUTES] = lengths.rest
        it[LONG_REST_MINUTES] = lengths.longRest
    }

    suspend fun setFocus(focus: Focus?) = change { if (focus == null) it.remove(FOCUS) else it[FOCUS] = write(focus) }

    suspend fun setReminder(minute: Int?) = change { if (minute == null) it.remove(REMINDER) else it[REMINDER] = minute }

    private suspend fun change(edit: (MutablePreferences) -> Unit) {
        context.dataStore.edit(edit)
    }
}

private fun write(focus: Focus) = JSONObject()
    .put("phase", focus.phase.name).put("round", focus.round).put("length", focus.lengthMs).put("startedAt", focus.startedAt)
    .put("endsAt", focus.endsAt).put("left", focus.pausedLeft).put("cards", focus.cards).put("remembered", focus.remembered)
    .toString()

private fun readFocus(text: String): Focus = JSONObject(text).run {
    Focus(
        Phase.valueOf(getString("phase")), getInt("round"), getLong("length"), getLong("startedAt"),
        if (has("endsAt")) getLong("endsAt") else null, getLong("left"), getInt("cards"), getInt("remembered"),
    )
}
