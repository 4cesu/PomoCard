package com.pomocard.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pomocard.data.CardType
import com.pomocard.data.DeckRepository
import com.pomocard.data.StudyCard
import com.pomocard.study.CardState
import com.pomocard.study.Focus
import com.pomocard.study.FocusTimer
import com.pomocard.study.Rating
import com.pomocard.study.StudyQueue
import com.pomocard.study.sameAnswer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class StudyState(
    val queue: StudyQueue,
    val choices: List<String> = emptyList(),
    val revealed: Boolean = false,
    /** The choice that was tapped or the word that was typed. Empty means "I don't know". */
    val picked: String? = null,
) {
    val item: StudyCard? get() = queue.current
    val typing get() = item?.card?.type == CardType.FillBlank
    val pickedWrong: Boolean get() {
        val answer = item?.card?.answer ?: return false
        return picked != null && if (typing) !sameAnswer(picked, answer) else picked != answer
    }

    /** A typed miss waits for the user, who may have used another right word. */
    val undecided get() = typing && pickedWrong
}

/** @param cram goes through every card of the deck without changing when they come back. */
class StudyViewModel(
    private val repo: DeckRepository,
    private val timer: FocusTimer,
    private val deckId: String?,
    val cram: Boolean = false,
) : ViewModel() {
    private val _state = MutableStateFlow<StudyState?>(null)

    /** Null while the cards load. */
    val state: StateFlow<StudyState?> = _state.asStateFlow()

    /** The running round or break. */
    val focus: StateFlow<Focus?> = timer.state.stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private var shownAt = 0L
    private var saving = false

    /** Set after a pick: the review is saved at once, and the next card waits for the user. */
    private var upNext: StudyQueue? = null

    init {
        viewModelScope.launch {
            val cards = if (cram && deckId != null) repo.allCards(deckId) else repo.dueCards(deckId)
            if (cards.isNotEmpty()) timer.continueOrStart()
            show(StudyQueue.start(cards))
        }
    }

    fun reveal() {
        _state.value = _state.value?.copy(revealed = true)
    }

    fun pick(choice: String) {
        val state = _state.value ?: return
        if (state.picked != null) return
        val picked = state.copy(picked = choice, revealed = true)
        if (state.typing) {
            // Shown like choices: what was typed, if it was wrong, and the right answer.
            val answer = state.item?.card?.answer ?: return
            _state.value = picked.copy(choices = listOfNotNull(choice.trim().takeIf { picked.pickedWrong && it.isNotEmpty() }, answer))
            if (picked.undecided) return
        } else {
            _state.value = picked
        }
        save(picked, if (picked.pickedWrong) Rating.Again else Rating.Good) { upNext = it }
    }

    fun answer(knewIt: Boolean) {
        val state = _state.value ?: return
        if (state.revealed && state.picked == null) save(state, if (knewIt) Rating.Good else Rating.Again, ::moveOn)
    }

    fun countAsRight() {
        _state.value?.takeIf { it.undecided }?.let { save(it, Rating.Good, ::moveOn) }
    }

    fun next() {
        _state.value?.takeIf { it.undecided }?.let { return save(it, Rating.Again, ::moveOn) }
        val next = upNext ?: return
        upNext = null
        viewModelScope.launch { moveOn(next) }
    }

    fun togglePause() {
        viewModelScope.launch { timer.togglePause() }
    }

    fun startNextRound() {
        viewModelScope.launch {
            shownAt = repo.now()
            timer.startNextRound()
        }
    }

    /** Ends the session. The round is saved before the screen closes. */
    fun end(onEnded: () -> Unit) {
        val finish: suspend (StudyQueue?) -> Unit = {
            timer.finish()
            onEnded()
        }
        val miss = _state.value?.takeIf { it.undecided && !saving }
        if (miss != null) save(miss, Rating.Again, finish) else viewModelScope.launch { finish(null) }
    }

    private fun save(state: StudyState, rating: Rating, then: suspend (StudyQueue) -> Unit) {
        val item = state.item ?: return
        if (saving) return
        saving = true
        viewModelScope.launch {
            try {
                val updated = if (cram) item.crammed(rating) else repo.review(item, rating, repo.now() - shownAt)
                timer.cardAnswered(rating != Rating.Again)
                then(state.queue.answered(updated, rating, repo.now()))
            } finally {
                saving = false
            }
        }
    }

    /** Only for this session, never saved: missed cards come back in a minute, the others are done. */
    private fun StudyCard.crammed(rating: Rating): StudyCard {
        val again = rating == Rating.Again
        return copy(
            schedule = schedule.copy(
                state = if (again) CardState.Learning else CardState.Review,
                due = repo.now() + CRAM_AGAIN_MS,
                updatedAt = repo.now(),
            ),
        )
    }

    private suspend fun moveOn(queue: StudyQueue) {
        if (queue.current == null) timer.finish() else timer.restIfTimeIsUp()
        show(queue)
    }

    private fun show(queue: StudyQueue) {
        upNext = null
        shownAt = repo.now()
        val item = queue.current
        val card = item?.card
        _state.value = StudyState(
            queue = queue,
            choices = if (card?.type == CardType.MultipleChoice) (card.wrongChoices + card.answer).shuffled() else emptyList(),
        )
    }

    private companion object {
        const val CRAM_AGAIN_MS = 60_000L
    }
}
