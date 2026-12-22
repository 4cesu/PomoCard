package com.pomocard.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pomocard.study.Focus
import com.pomocard.study.Phase
import com.pomocard.study.TimerLengths
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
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
private val NOTICED_VERSION = stringPreferencesKey("noticedVersion")
private val LATER_VERSION = stringPreferencesKey("laterVersion")
private val CHANGED_AT = longPreferencesKey("changedAt")

class SettingsStore(private val store: DataStore<Preferences>, private val now: () -> Long = System::currentTimeMillis) {
    constructor(context: Context) : this(context.dataStore)

    private val saved = store.data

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

    /** The newest app version the user was already told about. */
    val noticedVersion: Flow<String?> = saved.map { it[NOTICED_VERSION] }

    /** The app version the user answered "Later" to. */
    val laterVersion: Flow<String?> = saved.map { it[LATER_VERSION] }

    suspend fun setNoticedVersion(version: String) = change { it[NOTICED_VERSION] = version }

    suspend fun setLaterVersion(version: String) = change { it[LATER_VERSION] = version }

    suspend fun setTheme(theme: AppTheme) = change {
        it[THEME] = theme.name
        it[CHANGED_AT] = maxOf(now(), (it[CHANGED_AT] ?: 0L) + 1)
    }

    suspend fun setWelcomed() = change { it[WELCOMED] = true }

    suspend fun setLengths(lengths: TimerLengths) = change {
        it[FOCUS_MINUTES] = lengths.focus
        it[REST_MINUTES] = lengths.rest
        it[LONG_REST_MINUTES] = lengths.longRest
        it[CHANGED_AT] = maxOf(now(), (it[CHANGED_AT] ?: 0L) + 1)
    }

    suspend fun setFocus(focus: Focus?) = change { if (focus == null) it.remove(FOCUS) else it[FOCUS] = write(focus) }

    suspend fun setReminder(minute: Int?) = change { if (minute == null) it.remove(REMINDER) else it[REMINDER] = minute }

    /** The theme and timer with the time they were last changed, or null when they never were. */
    suspend fun toSync(): Pair<JSONObject, Long>? {
        val time = saved.first()[CHANGED_AT] ?: return null
        val timer = lengths.first()
        return JSONObject().put("theme", theme.first()?.name)
            .put("focus", timer.focus).put("rest", timer.rest).put("longRest", timer.longRest) to time
    }

    /** Takes over settings from the account, unless they were changed later on this phone. */
    suspend fun applySynced(data: JSONObject, time: Long) = change { mine ->
        if (time <= (mine[CHANGED_AT] ?: -1L)) return@change
        AppTheme.entries.find { it.name == data.optString("theme") }?.let { mine[THEME] = it.name }
        listOf("focus" to FOCUS_MINUTES, "rest" to REST_MINUTES, "longRest" to LONG_REST_MINUTES).forEach { (name, key) ->
            data.optInt(name).takeIf { it in 1..MAX_MINUTES }?.let { mine[key] = it }
        }
        mine[CHANGED_AT] = time
    }

    private suspend fun change(edit: (MutablePreferences) -> Unit) {
        store.edit(edit)
    }
}

private const val MAX_MINUTES = 180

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
