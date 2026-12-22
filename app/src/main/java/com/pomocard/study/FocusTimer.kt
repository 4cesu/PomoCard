package com.pomocard.study

import com.pomocard.data.FocusSession
import com.pomocard.data.PomocardDao
import com.pomocard.data.SettingsStore
import java.util.UUID
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val WORTH_SAVING_MS = 60_000L

/** Runs the Pomodoro rounds. The current round is saved, so it survives the app being closed. */
class FocusTimer(
    private val settings: SettingsStore,
    private val dao: PomocardDao,
    /** Sets the alarm for the end of this round, or clears it. */
    private val setAlarm: (Focus?) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    val state: Flow<Focus?> = settings.focus
    private val lock = Mutex()

    /** Continues what is running. Starts a round when nothing is, or when a break is already over. */
    suspend fun continueOrStart() = change { focus ->
        if (focus == null || focus.abandoned(now())) nextRound(null) else if (focus.phase == Phase.Break && focus.left(now()) == 0L) nextRound(focus) else focus
    }

    /** Android forgets alarms when the phone restarts or the app updates. */
    suspend fun restoreAlarm() = lock.withLock {
        val focus = settings.focus.first()
        if ((focus?.endsAt ?: 0) > now()) setAlarm(focus)
    }

    suspend fun startNextRound() = change(::nextRound)

    suspend fun togglePause() = change { it?.toggled(now()) }

    suspend fun cardAnswered(knewIt: Boolean) = change { if (it?.phase == Phase.Focus) it.answered(knewIt) else it }

    /** Called between cards, so a card is never cut off. */
    suspend fun restIfTimeIsUp() = change { focus ->
        if (focus?.phase != Phase.Focus || focus.left(now()) > 0) return@change focus
        record(focus)
        focus.rest(settings.lengths.first(), now())
    }

    suspend fun finish() = change { focus ->
        if (focus?.phase == Phase.Focus) record(focus)
        null
    }

    private suspend fun nextRound(last: Focus?) = Focus.round((last?.round ?: 0) + 1, settings.lengths.first(), now())

    private suspend fun record(focus: Focus) {
        val spent = focus.lengthMs - focus.left(now())
        if (focus.cards == 0 && spent < WORTH_SAVING_MS) return
        dao.insertFocus(FocusSession(UUID.randomUUID().toString(), focus.startedAt, spent, focus.cards))
    }

    private suspend fun change(step: suspend (Focus?) -> Focus?) = lock.withLock {
        val before = settings.focus.first()
        val after = step(before)
        if (after == before) return@withLock
        settings.setFocus(after)
        if (after?.endsAt != before?.endsAt) setAlarm(after)
    }
}
