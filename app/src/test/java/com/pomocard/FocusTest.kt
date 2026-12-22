package com.pomocard

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pomocard.data.PomocardDb
import com.pomocard.data.SettingsStore
import com.pomocard.study.Focus
import com.pomocard.study.FocusTimer
import com.pomocard.study.Phase
import com.pomocard.study.Rating
import com.pomocard.study.ReviewPoint
import com.pomocard.study.TimerLengths
import com.pomocard.study.clock
import com.pomocard.study.perDay
import com.pomocard.study.remembered
import com.pomocard.study.streak
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

private const val MINUTE = 60_000L

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class FocusTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val db = Room.inMemoryDatabaseBuilder(context, PomocardDb::class.java).allowMainThreadQueries().build()
    private val settings = SettingsStore(context)
    private var time = 1_000_000L
    private var alarm: Long? = null
    private val timer = FocusTimer(settings, db.dao(), { alarm = it?.endsAt }, { time })
    private fun now() = runBlocking { settings.focus.first() }

    @Before
    fun start() = runBlocking {
        settings.setFocus(null)
        settings.setLengths(TimerLengths())
    }

    @After
    fun stop() = db.close()

    @Test
    fun `a round ends in a break only between cards, then the next round starts`() = runBlocking {
        timer.continueOrStart()
        assertEquals(time + 25 * MINUTE, alarm)
        time += 24 * MINUTE
        timer.cardAnswered(true)
        timer.restIfTimeIsUp()
        assertEquals(Phase.Focus, now()?.phase)
        time += 10 * MINUTE // The user keeps thinking about one card past the end.
        timer.cardAnswered(false)
        timer.restIfTimeIsUp()
        val rest = now()!!
        assertEquals(listOf(Phase.Break, 2, 1, 5 * MINUTE), listOf(rest.phase, rest.cards, rest.remembered, rest.left(time)))
        assertEquals(25 * MINUTE, db.dao().allFocus().single().focusMs)

        time += 6 * MINUTE
        timer.continueOrStart()
        assertEquals(Phase.Focus to 2, now()?.let { it.phase to it.round })
    }

    @Test
    fun `pausing stops the clock and the alarm`() = runBlocking {
        timer.continueOrStart()
        time += 5 * MINUTE
        timer.togglePause()
        assertNull(alarm)
        time += 60 * MINUTE
        assertEquals(20 * MINUTE, now()?.left(time))
        timer.togglePause()
        assertEquals(time + 20 * MINUTE, alarm)
        timer.finish()
        assertNull(now())
        assertNull(alarm)
        assertEquals(5 * MINUTE, db.dao().allFocus().single().focusMs)
    }

    @Test
    fun `a round left behind is not counted, and a restart sets the alarm again`() = runBlocking {
        timer.continueOrStart()
        val end = alarm
        alarm = null
        timer.restoreAlarm()
        assertEquals(end, alarm)
        time += 24 * 60 * MINUTE
        alarm = null
        timer.restoreAlarm()
        assertNull(alarm)
        timer.continueOrStart()
        assertEquals(25 * MINUTE, now()?.left(time))
        assertEquals(1, now()?.round)
        assertTrue(db.dao().allFocus().isEmpty())
    }

    @Test
    fun `leaving right away saves nothing, and round four earns a long break`() = runBlocking {
        timer.continueOrStart()
        time += 5_000
        timer.finish()
        assertTrue(db.dao().allFocus().isEmpty())
        assertEquals(15 * MINUTE, Focus.round(4, TimerLengths(), 0).rest(TimerLengths(), 0).lengthMs)
        assertEquals("25:00", clock(25 * MINUTE))
        assertEquals("0:01", clock(300))
    }

    @Test
    fun `stats count days in the user's own time zone`() {
        val today = LocalDate.of(2026, 3, 10)
        fun days(vararg ago: Long) = ago.map(today::minusDays).toSet()
        assertEquals(3, streak(days(0, 1, 2, 4), today))
        assertEquals(2, streak(days(1, 2), today))
        assertEquals(0, streak(days(2, 3), today))
        // 5 PM in London is already tomorrow in Manila.
        val late = ReviewPoint(Instant.parse("2026-03-09T17:00:00Z").toEpochMilli(), Rating.Good)
        val counts = perDay(listOf(late, late.copy(rating = Rating.Again)), 3, today, ZoneId.of("Asia/Manila"))
        assertEquals(listOf(0, 0, 2), counts.map { it.count })
        assertEquals(50, remembered(listOf(late, late.copy(rating = Rating.Again))))
        assertNull(remembered(emptyList()))
    }

    @Test
    fun `the reminder waits for the next time that hour comes`() {
        val evening = 18 * 60
        fun wait(hour: Int, minute: Int) = ReminderWorker.untilNext(evening, LocalDateTime.of(2026, 3, 1, hour, minute), ZoneOffset.UTC).toMinutes()
        assertEquals(60, wait(17, 0))
        assertEquals(24 * 60, wait(18, 0))
        assertEquals(23 * 60 + 59, wait(18, 1))
    }
}
