package com.pomocard

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.pomocard.data.CardDraft
import com.pomocard.data.CardType
import com.pomocard.data.DeckRepository
import com.pomocard.data.PomocardDb
import com.pomocard.study.CardState
import com.pomocard.study.Fsrs
import com.pomocard.study.Memory
import com.pomocard.study.Rating
import com.pomocard.study.StudyQueue
import com.pomocard.study.Wait
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class DeckRepositoryTest {
    private class TestClock(var time: Instant) : Clock() {
        override fun getZone(): ZoneId = ZoneId.of("Asia/Manila")
        override fun withZone(zone: ZoneId): Clock = this
        override fun instant(): Instant = time
    }

    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val clock = TestClock(Instant.parse("2026-03-01T13:00:00Z")) // 9 PM in Manila
    private var db = open()
    private var repo = DeckRepository(db.dao(), clock)

    private fun open() =
        Room.databaseBuilder(context, PomocardDb::class.java, "test.db").allowMainThreadQueries().build()

    @After
    fun close() {
        db.close()
        context.deleteDatabase("test.db")
    }

    private fun card(question: String = "Q") = CardDraft(question = question, answer = "A")

    @Test
    fun `new card is due now and good twice brings it back days later`() = runBlocking {
        val deck = repo.createDeck(" Biology ")
        repo.addCard(deck, card())
        assertEquals("Biology", repo.decks().first().single().name)

        val once = repo.review(repo.dueCards(deck).single(), Rating.Good, 1000)
        assertEquals(CardState.Learning, once.schedule.state)
        val twice = repo.review(once, Rating.Good, 1000)

        assertEquals(CardState.Review, twice.schedule.state)
        assertEquals(0, repo.decks().first().single().due)
        assertEquals(2, db.dao().logs(twice.card.id).size)
        // Two days later, from midnight in Manila rather than 9 PM.
        assertEquals(Instant.parse("2026-03-02T16:00:00Z").toEpochMilli(), twice.schedule.due)
        clock.time += Duration.ofHours(30)
        assertEquals(1, repo.decks().first().single().due)
    }

    @Test
    fun `a card added while the deck list is open counts at once`() = runBlocking {
        val deck = repo.createDeck("Biology")
        val seen = Channel<Int>(Channel.UNLIMITED)
        val list = launch { repo.decks().collect { seen.send(it.single().due) } }
        assertEquals(0, seen.receive())
        clock.time += Duration.ofSeconds(20)
        repo.addCard(deck, card())
        assertEquals(1, withTimeout(5_000) { seen.receive() })
        list.cancel()
    }

    @Test
    fun `two minutes across midnight are not a day but the next morning is`() = runBlocking {
        val deck = repo.createDeck("Biology")
        repo.addCard(deck, card())
        clock.time = Instant.parse("2026-03-01T15:59:00Z") // 11:59 PM in Manila
        val item = repo.review(repo.dueCards(deck).single(), Rating.Again, 1000)
        val missed = item.schedule
        clock.time += Duration.ofMinutes(2)
        val sameNight = Fsrs.review(Memory(missed.state, missed.step, missed.stability, missed.difficulty), Rating.Good, 0)
        assertEquals(sameNight, repo.outcome(item, Rating.Good))

        val learned = missed.copy(state = CardState.Review)
        clock.time += Duration.ofHours(8)
        val nextDay = Fsrs.review(Memory(learned.state, learned.step, learned.stability, learned.difficulty), Rating.Good, 1)
        assertEquals(nextDay, repo.outcome(item.copy(schedule = learned), Rating.Good))
    }

    @Test
    fun `a card you keep missing comes back sooner, from right or wrong answers alone`() = runBlocking {
        suspend fun daysAfter(answers: List<Boolean>): Long {
            val deck = repo.createDeck("Deck")
            repo.addCard(deck, card())
            for (knewIt in answers) {
                val item = repo.review(repo.dueCards(deck).single(), if (knewIt) Rating.Good else Rating.Again, 1000)
                clock.time = Instant.ofEpochMilli(item.schedule.due)
            }
            return (repo.outcome(repo.dueCards(deck).single(), Rating.Good).wait as Wait.Days).value.toLong()
        }
        val easy = daysAfter(listOf(true, true, true, true))
        val missedOnce = daysAfter(listOf(true, true, false, true))
        val missedOften = daysAfter(listOf(true, true, false, true, false, true, false, true))
        assertTrue("$easy > $missedOnce > $missedOften", easy > missedOnce && missedOnce > missedOften)
    }

    @Test
    fun `nothing is planned after the exam`() = runBlocking {
        val deck = repo.createDeck("Biology")
        repeat(2) { repo.addCard(deck, card("Q$it")) }
        val (first, second) = repo.dueCards(deck)
        repo.review(first, Rating.Easy, 1000) // 8 days away
        repo.setExamDay(deck, LocalDate.of(2026, 3, 5))
        val dayBefore = Instant.parse("2026-03-03T16:00:00Z").toEpochMilli() // midnight, 4 March in Manila
        val later = repo.allCards(deck)
        assertEquals(dayBefore, later.single { it.card.id == first.card.id }.schedule.due)
        val fresh = later.single { it.card.id == second.card.id }
        assertEquals(Wait.Days(3), repo.outcome(fresh, Rating.Easy).wait)
        assertEquals(dayBefore, repo.review(fresh, Rating.Easy, 1000).schedule.due)

        clock.time += Duration.ofDays(10) // The exam is over, so normal planning returns.
        assertTrue((repo.outcome(repo.dueCards(deck).first(), Rating.Easy).wait as Wait.Days).value > 8)
    }

    @Test
    fun `due dates survive closing and reopening the app`() = runBlocking {
        val deck = repo.createDeck("Biology")
        repo.addCard(deck, card())
        val reviewed = repo.review(repo.dueCards(null).single(), Rating.Easy, 1000)
        db.close()
        db = open()
        repo = DeckRepository(db.dao(), clock)
        assertEquals(0, repo.dueCards(null).size)
        clock.time = Instant.ofEpochMilli(reviewed.schedule.due)
        assertEquals(reviewed, repo.dueCards(null).single())
    }

    @Test
    fun `editing keeps the schedule and choices round trip`() = runBlocking {
        val deck = repo.createDeck("Biology")
        repo.addCard(deck, card())
        val reviewed = repo.review(repo.dueCards(deck).single(), Rating.Good, 1000)
        val draft = CardDraft(CardType.MultipleChoice, "Q2", "A", listOf("B, \"b\"", "C", ""))
        repo.updateCard(reviewed.card, draft)
        assertEquals(listOf("B, \"b\"", "C"), repo.card(reviewed.card.id)!!.wrongChoices)
        clock.time = Instant.ofEpochMilli(reviewed.schedule.due)
        assertEquals(reviewed.schedule, repo.dueCards(deck).single().schedule)
    }

    @Test
    fun `deleted decks and cards are never studied`() = runBlocking {
        val first = repo.createDeck("One")
        val second = repo.createDeck("Two")
        repo.addCard(first, card())
        repo.addCard(second, card())
        repo.deleteDeck(first)
        repo.deleteCard(repo.cards(second).first().single().id)
        assertTrue(repo.dueCards(null).isEmpty())
        assertEquals(listOf("Two"), repo.decks().first().map { it.name })
    }

    @Test
    fun `refuses a broken card`() {
        assertThrows(IllegalArgumentException::class.java) { runBlocking { repo.addCard("x", card("")) } }
    }

    @Test
    fun `session repeats missed cards and then ends`() = runBlocking {
        val deck = repo.createDeck("Biology")
        repeat(3) { repo.addCard(deck, card("Q$it")) }
        var queue = StudyQueue.start(repo.dueCards(deck))
        val missedId = queue.current!!.card.id
        suspend fun answer(rating: Rating) {
            queue = queue.answered(repo.review(queue.current!!, rating, 1000), rating, repo.now())
        }

        assertEquals(0, queue.stillLearning)
        answer(Rating.Again)
        assertEquals(0, queue.finished)
        assertEquals(1, queue.stillLearning)
        answer(Rating.Easy)
        clock.time += Duration.ofMinutes(2) // The missed card is due again, but one card is already showing.
        answer(Rating.Easy)
        assertEquals(missedId, queue.current!!.card.id)
        assertEquals(2, queue.finished)
        answer(Rating.Easy)

        assertNull(queue.current)
        assertEquals(3, queue.finished)
        assertEquals(0, queue.stillLearning)
        assertEquals(0f, queue.left)
        assertEquals(setOf(missedId), queue.missed)
    }
}
