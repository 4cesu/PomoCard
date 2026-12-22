package com.pomocard.study

import com.pomocard.data.StudyCard

/**
 * The cards of one study session. Cards still being learned come back in the same session:
 * as soon as they are due, or early when nothing else is left.
 */
data class StudyQueue(
    val current: StudyCard?,
    private val waiting: List<StudyCard>,
    private val learning: List<StudyCard>,
    val total: Int,
    val missed: Set<String> = emptySet(),
) {
    private val remaining = waiting.size + learning.size + if (current == null) 0 else 1
    val finished = total - remaining

    /** Answered cards that come back before they are done. */
    val stillLearning = (waiting + learning + listOfNotNull(current)).count { it.schedule.state.let { s -> s == CardState.Learning || s == CardState.Relearning } }

    /** Share of the session still to do, from 1 (start) to 0 (done). */
    val left = if (total == 0) 0f else remaining.toFloat() / total

    /** @param updated the current card with its new schedule. */
    fun answered(updated: StudyCard, rating: Rating, now: Long): StudyQueue {
        val again = if (updated.schedule.state != CardState.Review) learning + updated else learning
        val next = again.filter { it.schedule.due <= now }.minByOrNull { it.schedule.due }
            ?: waiting.firstOrNull()
            ?: again.minByOrNull { it.schedule.due }
        return copy(
            current = next,
            waiting = waiting.filter { it.card.id != next?.card?.id },
            learning = again.filter { it.card.id != next?.card?.id },
            missed = if (rating == Rating.Again) missed + updated.card.id else missed,
        )
    }

    companion object {
        fun start(cards: List<StudyCard>) = StudyQueue(cards.firstOrNull(), cards.drop(1), emptyList(), cards.size)
    }
}
