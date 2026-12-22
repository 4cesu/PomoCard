package com.pomocard.ai

import android.util.Log
import androidx.room.withTransaction
import com.pomocard.ai.CardParser.plain
import com.pomocard.data.CardDraft
import com.pomocard.data.CardType
import com.pomocard.data.DeckRepository
import com.pomocard.data.Difficulty
import com.pomocard.data.Job
import com.pomocard.data.JobPart
import com.pomocard.data.JobStatus
import com.pomocard.data.PomocardDb
import com.pomocard.extract.PART_LENGTH
import com.pomocard.extract.splitText
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/** More than this in one answer often gets cut off by the AI. */
private const val MAX_PER_REQUEST = 50

/** Small requests about different pages are answered sooner, because several can run at once. */
private const val GOOD_PER_REQUEST = 15
private const val SHORTEST_PART = 1_500
const val MAX_CARDS = 500

/** Creates jobs and works through them part by part. Safe to stop and start again at any time. */
class CardJobs(
    private val db: PomocardDb,
    private val ring: KeyRing,
    private val decks: DeckRepository,
    /** How many requests may wait for an answer together. More would run into the limits of free keys. */
    private val atOnce: Int = 4,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val saving = Mutex()
    private val dao = db.aiDao()

    /** Which AI is answering right now, if any. */
    val asking = ring.asking

    suspend fun create(name: String, text: String, count: Int?, types: Set<CardType>, difficulty: Difficulty): String {
        val id = UUID.randomUUID().toString()
        val job = Job(id, name, count, types.map { it.name }, difficulty, JobStatus.Running, createdAt = now())
        dao.createJob(job, planParts(text, count).mapIndexed { i, (part, wanted) -> JobPart(id, i, part, wanted) })
        return id
    }

    suspend fun run(jobId: String) {
        val job = dao.job(jobId) ?: return
        if (job.status == JobStatus.Ready) return
        dao.setJobStatus(jobId, JobStatus.Running)
        val memory = JobMemory()
        try {
            writeAll(job, memory)
            if (dao.made(jobId).isEmpty()) {
                dao.setJobStatus(jobId, JobStatus.Failed, "The AI didn't make any usable cards. Try another model or a different file.")
            } else {
                dao.setJobStatus(jobId, JobStatus.Ready)
            }
        } catch (_: Unreadable) {
            dao.setJobStatus(jobId, JobStatus.Failed, "The AI's answer for this part couldn't be read. Try again, or use another model.")
        } catch (e: NoKeysLeft) {
            dao.setJobStatus(jobId, JobStatus.Paused, e.message, e.nextAt)
        } catch (e: RequestRefused) {
            dao.setJobStatus(jobId, JobStatus.Failed, "The AI service refused this request. ${e.message}")
        }
    }

    private class Unreadable : Exception()

    /**
     * Works on several parts at once. Parts about the same text take turns, so each knows what the ones before it wrote.
     * After a problem nothing new is started, but answers that are already on their way are still kept.
     */
    private suspend fun writeAll(job: Job, memory: JobMemory) {
        val slots = Semaphore(if (ring.nextIsLimited()) 1 else atOnce)
        val problem = AtomicReference<Exception?>()
        coroutineScope {
            dao.openParts(job.id).groupBy { it.text }.values.forEach { parts ->
                launch {
                    slots.withPermit {
                        for (part in parts) {
                            if (problem.get() != null) break
                            try {
                                write(job, part, memory)
                            } catch (e: Unreadable) {
                                problem.compareAndSet(null, e)
                            } catch (e: NoKeysLeft) {
                                problem.compareAndSet(null, e)
                            } catch (e: RequestRefused) {
                                problem.compareAndSet(null, e)
                            }
                        }
                    }
                }
            }
        }
        problem.get()?.let { throw it }
    }

    /** Asks a second time when the first reply is unreadable. */
    private suspend fun write(job: Job, part: JobPart, memory: JobMemory) {
        // Large amounts ask about the same text more than once, so the AI has to know what it already wrote.
        val material = part.text.plain()
        val written = dao.made(job.id).filter { card -> card.source?.let { it.plain() in material } == true }.map { it.question }
        repeat(2) {
            val reply = ring.ask(CardPrompt.SYSTEM, CardPrompt.user(job, part, written), memory)
            // One at a time, so two answers can't both bring the same question.
            saving.withLock {
                val known = dao.made(job.id).map { it.question.plain() }.toSet()
                val parsed = CardParser.parse(reply, job, part, known) ?: return@withLock
                dao.finishPart(part, parsed.cards, parsed.dropped)
                return
            }
            Log.w("Pomocard", "The AI's reply for part ${part.position} couldn't be read")
        }
        throw Unreadable()
    }

    /** Puts the checked cards in a deck, all or none, and ends the job. Returns the deck's id. */
    suspend fun save(jobId: String, deckId: String?, newName: String): String = db.withTransaction {
        val target = deckId ?: decks.createDeck(newName)
        dao.made(jobId).forEach { decks.addCard(target, CardDraft(it.type, it.question, it.answer, it.wrongChoices), it.source) }
        dao.deleteJob(jobId)
        target
    }

    companion object {
        /** Splits the text and spreads the wanted cards over it. Parts that need no cards are left out, and ones that need many are repeated. */
        fun planParts(text: String, count: Int?): List<Pair<String, Int?>> {
            if (count == null) return splitText(text).map { it to null }
            // A quarter longer than needed: parts end at a paragraph, and a small leftover would cost an extra request.
            val length = text.length / roundUp(count, GOOD_PER_REQUEST) * 5 / 4
            val parts = splitText(text, length.coerceIn(SHORTEST_PART, PART_LENGTH))
            // Longer parts get more cards, so a short leftover at the end isn't asked for as many as a full page.
            val ends = parts.runningFold(0L) { sum, part -> sum + part.length }
            return parts.flatMapIndexed { i, part ->
                val wanted = (ends[i + 1] * count / ends.last() - ends[i] * count / ends.last()).toInt()
                share(wanted, roundUp(wanted, MAX_PER_REQUEST)).map { part to it }
            }
        }

        private fun roundUp(total: Int, size: Int) = (total + size - 1) / size

        /** Divides [total] into [pieces] as evenly as possible. */
        private fun share(total: Int, pieces: Int) = List(pieces) { (it + 1) * total / pieces - it * total / pieces }
    }
}
