package com.pomocard.data

import com.pomocard.study.CardState
import com.pomocard.study.Fsrs
import com.pomocard.study.Memory
import com.pomocard.study.Outcome
import com.pomocard.study.Rating
import com.pomocard.study.Wait
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow

private const val REFRESH_MS = 60_000L

/** New cards are ready at once, even while the deck list still uses a time from a few seconds ago. */
private const val ALWAYS_DUE = 0L

internal fun newSchedule(cardId: String, now: Long) =
    Schedule(cardId, CardState.New, 0, 0.0, 0.0, due = ALWAYS_DUE, lastReview = null, updatedAt = now)

class DeckRepository(private val dao: PomocardDao, private val clock: Clock = Clock.systemDefaultZone()) {

    fun now(): Long = clock.millis()

    /** Decks with their due counts, refreshed every minute as cards fall due. */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun decks(): Flow<List<DeckSummary>> = flow {
        while (true) {
            emit(now())
            delay(REFRESH_MS)
        }
    }.flatMapLatest(dao::observeDecks)

    fun cards(deckId: String): Flow<List<Card>> = dao.observeCards(deckId)

    suspend fun card(id: String): Card? = dao.card(id)

    suspend fun createDeck(name: String): String {
        val deck = Deck(newId(), name.trim(), createdAt = now(), updatedAt = now())
        dao.insertDeck(deck)
        return deck.id
    }

    suspend fun renameDeck(id: String, name: String) = dao.renameDeck(id, name.trim(), now())

    /** Sets or clears the exam day, and moves reviews planned after it to the day before. */
    suspend fun setExamDay(id: String, day: LocalDate?) {
        dao.setExamDay(id, day?.toEpochDay(), now())
        lastReviewDay(day?.toEpochDay())?.let { dao.bringForward(id, startOf(it), now()) }
    }

    /** The last useful day to review: the day before the exam, or the exam day itself when it is that close. */
    private fun lastReviewDay(examDay: Long?): LocalDate? {
        val today = localDate(now())
        val exam = examDay?.let(LocalDate::ofEpochDay)?.takeIf { it > today } ?: return null
        return maxOf(exam.minusDays(1), today.plusDays(1))
    }

    suspend fun deleteDeck(id: String) = dao.deleteDeck(id, now())

    suspend fun deleteCard(id: String) = dao.deleteCard(id, now())

    suspend fun addCard(deckId: String, draft: CardDraft, source: String? = null) {
        val clean = draft.checked()
        val now = now()
        val card = Card(newId(), deckId, clean.type, clean.question, clean.answer, clean.wrongChoices, source?.withoutNul(), now, now)
        dao.addCard(card, newSchedule(card.id, now))
    }

    /** Changes the text of a card and keeps its review schedule. */
    suspend fun updateCard(card: Card, draft: CardDraft) {
        val clean = draft.checked()
        dao.saveCard(
            card.copy(
                type = clean.type,
                question = clean.question,
                answer = clean.answer,
                wrongChoices = clean.wrongChoices,
                updatedAt = maxOf(now(), (dao.card(card.id)?.updatedAt ?: 0L) + 1),
            ),
        )
    }

    /** Every card in a deck, for going through all of them without touching the schedule. */
    suspend fun allCards(deckId: String): List<StudyCard> = dao.dueCards(Long.MAX_VALUE, deckId).shuffled()

    /** Due cards in mixed order, from one deck or from all of them. */
    suspend fun dueCards(deckId: String?): List<StudyCard> = dao.dueCards(now(), deckId).shuffled()

    suspend fun review(item: StudyCard, rating: Rating, durationMs: Long): StudyCard {
        val now = now()
        val outcome = outcome(item, rating)
        val updated = Schedule(
            cardId = item.card.id,
            state = outcome.memory.state,
            step = outcome.memory.step,
            stability = outcome.memory.stability,
            difficulty = outcome.memory.difficulty,
            due = dueTime(outcome.wait, now),
            lastReview = now,
            updatedAt = now,
        )
        val saved = dao.recordReview(updated, ReviewLog(newId(), item.card.id, rating, now, durationMs))
        return item.copy(schedule = saved)
    }

    internal fun outcome(item: StudyCard, rating: Rating): Outcome {
        val schedule = item.schedule
        val memory = Memory(schedule.state, schedule.step, schedule.stability, schedule.difficulty)
        val outcome = Fsrs.review(memory, rating, schedule.lastReview?.let { elapsedDays(schedule.state, it) } ?: 0)
        val wait = outcome.wait
        val latest = lastReviewDay(item.examDay)
        if (wait !is Wait.Days || latest == null) return outcome
        val daysLeft = ChronoUnit.DAYS.between(localDate(now()), latest).toInt()
        return outcome.copy(wait = Wait.Days(minOf(wait.value, daysLeft)))
    }

    /**
     * Learned cards count calendar days, so a card studied at 9 PM and again next morning is a day old.
     * Cards still being learned count full 24 hours, so two minutes across midnight are not a day.
     */
    private fun elapsedDays(state: CardState, lastReview: Long): Int {
        val days = if (state == CardState.Review) {
            ChronoUnit.DAYS.between(localDate(lastReview), localDate(now()))
        } else {
            Duration.ofMillis(now() - lastReview).toDays()
        }
        return days.toInt().coerceAtLeast(0)
    }

    /** Cards that wait whole days fall due at the start of that day, not at the hour they were studied. */
    private fun dueTime(wait: Wait, now: Long): Long = when (wait) {
        is Wait.Seconds -> now + wait.value * 1000
        is Wait.Days ->
            startOf(localDate(now).plusDays(wait.value.toLong()))
    }

    private fun startOf(day: LocalDate): Long = day.atStartOfDay(clock.zone).toInstant().toEpochMilli()

    private fun localDate(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(clock.zone).toLocalDate()

    private fun CardDraft.checked(): CardDraft {
        problem()?.let { throw IllegalArgumentException(it) }
        return cleaned().run {
            copy(question = question.withoutNul(), answer = answer.withoutNul(), wrongChoices = wrongChoices.map { it.withoutNul() })
        }
    }

    /** Some PDFs contain this invisible character, and the account's database refuses it. */
    private fun String.withoutNul() = replace("\u0000", "")

    private fun newId() = UUID.randomUUID().toString()
}
