package com.pomocard.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pomocard.data.CardType
import com.pomocard.data.DeckRepository
import com.pomocard.data.StudyCard
import com.pomocard.study.CardState
import com.pomocard.study.Focus
import com.pomocard.study.FocusTimer
import com.pomocard.study.Outcome
import com.pomocard.study.Rating
import com.pomocard.study.StudyQueue
import com.pomocard.study.Wait
import kotlin.math.ceil
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class StudyState(
    val queue: StudyQueue,
    val choices: List<String> = emptyList(),
    val waits: Map<Rating, String> = emptyMap(),
    val revealed: Boolean = false,
    val picked: String? = null,
) {
    val item: StudyCard? get() = queue.current
    val pickedWrong get() = picked != null && picked != item?.card?.answer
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

    /** Set after a wrong pick: the review is saved at once, and the next card waits for the user. */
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
        _state.value = picked
        if (picked.pickedWrong) save(picked, Rating.Again) { upNext = it }
    }

    fun rate(rating: Rating) {
        val state = _state.value ?: return
        if (state.revealed && !state.pickedWrong) save(state, rating, ::moveOn)
    }

    fun next() {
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
        viewModelScope.launch {
            timer.finish()
            onEnded()
        }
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
            waits = if (item == null || cram) emptyMap() else repo.preview(item).mapValues { (_, outcome) -> outcome.label() },
        )
    }

    private companion object {
        const val CRAM_AGAIN_MS = 60_000L
    }
}

private const val DAYS_IN_MONTH = 30.4
private const val DAYS_IN_YEAR = 365.25

internal fun Outcome.label(): String = when (val wait = wait) {
    is Wait.Seconds -> "${ceil(wait.value / 60.0).toInt()} min"
    is Wait.Days -> when {
        wait.value < 60 -> plural(wait.value, "day")
        wait.value < 2 * DAYS_IN_YEAR -> "${(wait.value / DAYS_IN_MONTH).roundToInt()} months"
        else -> "${(wait.value / DAYS_IN_YEAR).roundToInt()} years"
    }
}
