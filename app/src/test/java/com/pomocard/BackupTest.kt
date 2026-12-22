package com.pomocard

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pomocard.data.AiService
import com.pomocard.data.ApiKey
import com.pomocard.data.AppTheme
import com.pomocard.data.Backup
import com.pomocard.data.BackupError
import com.pomocard.data.CardDraft
import com.pomocard.data.CardType
import com.pomocard.data.DeckRepository
import com.pomocard.data.FocusSession
import com.pomocard.data.PomocardDb
import com.pomocard.data.SettingsStore
import com.pomocard.study.Rating
import com.pomocard.study.TimerLengths
import java.time.LocalDate
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class BackupTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private fun newDb() = Room.inMemoryDatabaseBuilder(context, PomocardDb::class.java).allowMainThreadQueries().build()
    private val old = newDb()
    private val new = newDb()
    private val settings = SettingsStore(context)
    private val repo = DeckRepository(old.dao())
    private val backup = Backup(old, settings)

    @After
    fun close() {
        old.close()
        new.close()
    }

    private suspend fun fill(): String {
        val deck = repo.createDeck("Biology")
        repo.setExamDay(deck, LocalDate.now().plusDays(30))
        repo.addCard(deck, CardDraft(CardType.MultipleChoice, "Q", "A", listOf("B", "C", "D")), "Source.")
        repo.addCard(deck, CardDraft(question = "Q2", answer = "A2"))
        repo.review(repo.dueCards(deck).first(), Rating.Easy, 1234)
        old.dao().insertFocus(FocusSession("f", 5, 60_000, 3))
        old.aiDao().saveKey(ApiKey("k", AiService.Gemini, "Mine", "https://x/", "m", "TOP-SECRET", 0))
        return deck
    }

    @Test
    fun `everything except API keys comes back on a new phone`() = runBlocking {
        fill()
        settings.setTheme(AppTheme.Blue)
        settings.setLengths(TimerLengths(45, 10, 30))
        val file = backup.export()
        assertFalse("TOP-SECRET" in file)
        settings.setTheme(AppTheme.Pink)
        settings.setLengths(TimerLengths())

        val restored = Backup(new, settings).restore(file)
        assertEquals(1 to 2, restored.decks to restored.cards)
        val (a, b) = old.dao() to new.dao()
        assertEquals(a.allDecks(), b.allDecks())
        assertEquals(a.allCards().toSet(), b.allCards().toSet())
        assertEquals(a.allSchedules().toSet(), b.allSchedules().toSet())
        assertEquals(a.allLogs(), b.allLogs())
        assertEquals(a.allFocus(), b.allFocus())
        assertTrue(new.aiDao().keys().isEmpty())
        assertEquals(AppTheme.Blue to 45, settings.theme.first() to settings.lengths.first().focus)
    }

    @Test
    fun `restoring twice adds nothing, keeps newer edits and brings back deleted decks`() = runBlocking {
        val deck = fill()
        val file = backup.export()
        val card = old.dao().allCards().first { it.question == "Q2" }
        Thread.sleep(5)
        repo.updateCard(card, CardDraft(question = "Newer", answer = "A2"))
        repo.deleteDeck(deck)
        assertTrue(repo.decks().first().isEmpty())
        repeat(2) { backup.restore(file) }
        assertEquals(2, repo.decks().first().single().total)
        assertEquals(setOf("Q", "Newer"), repo.cards(deck).first().map { it.question }.toSet())
        assertEquals(1, old.dao().allLogs().size)
    }

    @Test
    fun `wrong or broken files change nothing and say why`() = runBlocking {
        fill()
        val good = backup.export()
        fun problem(text: String) = assertThrows(BackupError::class.java) { runBlocking { Backup(new, settings).restore(text) } }.message!!
        assertTrue("isn't" in problem("hello"))
        assertTrue("isn't a Pomocard" in problem("{}"))
        assertTrue("newer" in problem(good.replace("\"version\":1", "\"version\":2")))
        assertTrue("damaged" in problem(good.replace("MultipleChoice", "Essay")))
        assertTrue("damaged" in problem(good.dropLast(40)))
        assertTrue(new.dao().allDecks().isEmpty())
    }

    @Test
    fun `numbers that would crash the app later are refused`() = runBlocking {
        fill()
        val good = backup.export()
        fun refused(list: String, name: String, value: Any) {
            val file = JSONObject(good)
            file.getJSONArray(list).let { it.getJSONObject(it.length() - 1) }.put(name, value)
            // JSONObject won't write 1e999 itself, so it goes in as text.
            val text = file.toString().replace("\"HUGE\"", "1e999")
            assertThrows("$list $name $value", BackupError::class.java) { runBlocking { Backup(new, settings).restore(text) } }
        }
        refused("reviews", "at", 9_000_000_000_000_000)
        refused("decks", "examDay", Long.MAX_VALUE)
        refused("cards", "question", "x".repeat(3_000_000))
        refused("schedules", "step", 99)
        refused("schedules", "stability", "NaN")
        refused("schedules", "stability", "HUGE")
        refused("schedules", "difficulty", -1)
        assertThrows(BackupError::class.java) { runBlocking { Backup(new, settings).restore("[".repeat(200_000)) } }
        assertTrue(new.dao().allDecks().isEmpty())

        val long = JSONObject(good)
        long.getJSONArray("focus").getJSONObject(0).put("ms", Long.MAX_VALUE)
        Backup(new, settings).restore(long.toString())
        assertEquals(86_400_000L, new.dao().allFocus().single().focusMs)
    }
}
