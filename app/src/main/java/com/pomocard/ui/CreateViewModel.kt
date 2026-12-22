package com.pomocard.ui

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pomocard.ai.Asking
import com.pomocard.ai.CardJobs
import com.pomocard.ai.MAX_CARDS
import com.pomocard.data.AiDao
import com.pomocard.data.ApiKey
import com.pomocard.data.CardDraft
import com.pomocard.data.CardType
import com.pomocard.data.Difficulty
import com.pomocard.data.Job
import com.pomocard.data.JobStatus
import com.pomocard.data.JobProgress
import com.pomocard.data.MadeCard
import com.pomocard.extract.ExtractError
import com.pomocard.extract.FileReader
import com.pomocard.extract.Material
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class CreateOptions(
    val material: Material? = null,
    val reading: Boolean = false,
    val problem: String? = null,
    /** Null lets the AI decide. */
    val count: Int? = 25,
    /** What the user typed as their own amount, or null when they picked one of the others. */
    val typed: String? = null,
    val types: Set<CardType> = setOf(CardType.QuestionAnswer, CardType.FillBlank),
    val difficulty: Difficulty = Difficulty.Medium,
) {
    val countOk = count == null || count in 1..MAX_CARDS
    val requests = material?.let { CardJobs.planParts(it.text, count).size } ?: 0
}

/** The job being worked on with everything the screens show about it. */
data class JobView(val job: Job, val progress: JobProgress, val cards: List<MadeCard>, val asking: Asking?)

/** Tells a loaded "no job" apart from "still loading". */
data class CurrentJob(val view: JobView?)

class CreateViewModel(
    private val dao: AiDao,
    private val jobs: CardJobs,
    private val files: FileReader,
    /** Starts, or restarts, the background work for a job. */
    private val startWork: (String) -> Unit,
    private val stopWork: () -> Unit,
) : ViewModel() {
    private val _options = MutableStateFlow(CreateOptions())
    val options: StateFlow<CreateOptions> = _options.asStateFlow()

    /** Pasted text lives here because it can be too long for Android's saved screen state. */
    var pasted by mutableStateOf("")

    val keys: StateFlow<List<ApiKey>?> = dao.observeKeys().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    /** Null while loading. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val current: StateFlow<CurrentJob?> = dao.observeJob().flatMapLatest(::watch).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private var saving = false

    private fun watch(job: Job?): Flow<CurrentJob> = if (job == null) {
        flowOf(CurrentJob(null))
    } else {
        combine(dao.observeProgress(job.id), dao.observeMade(job.id), jobs.asking) { progress, cards, asking ->
            CurrentJob(JobView(job, progress, cards, asking))
        }
    }

    fun edit(change: (CreateOptions) -> CreateOptions) = _options.update(change)

    fun openFile(uri: Uri) {
        _options.update { it.copy(reading = true, problem = null) }
        viewModelScope.launch {
            try {
                val material = files.read(uri)
                _options.update { it.copy(material = material, reading = false) }
            } catch (e: ExtractError) {
                _options.update { it.copy(material = null, reading = false, problem = e.message) }
            }
        }
    }

    fun usePasted() = _options.update { it.copy(material = Material("Pasted text", pasted.trim()), problem = null) }

    fun start() {
        val options = _options.value
        val material = options.material ?: return
        if (!options.countOk) return
        _options.value = options.copy(material = null)
        viewModelScope.launch {
            startWork(jobs.create(material.name, material.text, options.count, options.types, options.difficulty))
            pasted = ""
        }
    }

    fun reorder(keys: List<ApiKey>) {
        viewModelScope.launch { dao.reorderKeys(keys.map { it.id }) }
    }

    fun retry(job: Job) = startWork(job.id)

    /** Stops here and goes on with the cards made so far. */
    fun keepMade(job: Job) {
        stopWork()
        viewModelScope.launch { dao.setJobStatus(job.id, JobStatus.Ready) }
    }

    fun discard(job: Job) {
        stopWork()
        viewModelScope.launch { dao.deleteJob(job.id) }
    }

    suspend fun madeCard(id: String): MadeCard? = dao.madeCard(id)

    fun deleteMade(id: String) {
        viewModelScope.launch { dao.deleteMade(id) }
    }

    fun keep(card: MadeCard) {
        viewModelScope.launch { dao.saveMade(card.copy(flagged = false)) }
    }

    fun saveMade(card: MadeCard, draft: CardDraft, onSaved: () -> Unit) {
        val clean = draft.cleaned()
        viewModelScope.launch {
            dao.saveMade(
                card.copy(type = clean.type, question = clean.question, answer = clean.answer, wrongChoices = clean.wrongChoices, flagged = false),
            )
            onSaved()
        }
    }

    /** Moves the checked cards into a deck. [deckId] is null for a new deck called [newName]. */
    fun saveToDeck(job: Job, deckId: String?, newName: String, onSaved: (String) -> Unit) {
        if (saving) return
        saving = true
        viewModelScope.launch {
            try {
                onSaved(jobs.save(job.id, deckId, newName))
            } finally {
                saving = false
            }
        }
    }
}
