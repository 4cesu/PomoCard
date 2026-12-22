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
import com.pomocard.extract.splitText
import java.util.UUID

/** Creates jobs and works through them part by part. Safe to stop and start again at any time. */
class CardJobs(
    private val db: PomocardDb,
    private val ring: KeyRing,
    private val decks: DeckRepository,
    private val now: () -> Long = System::currentTimeMillis,
) {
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
            while (true) {
                val part = dao.nextPart(jobId) ?: break
                val parsed = write(job, part, memory)
                if (parsed == null) {
                    dao.setJobStatus(jobId, JobStatus.Failed, "The AI's answer for this part couldn't be read. Try again, or use another model.")
                    return
                }
                dao.finishPart(part, parsed.cards, parsed.dropped)
            }
            if (dao.made(jobId).isEmpty()) {
                dao.setJobStatus(jobId, JobStatus.Failed, "The AI didn't make any usable cards. Try another model or a different file.")
            } else {
                dao.setJobStatus(jobId, JobStatus.Ready)
            }
        } catch (e: NoKeysLeft) {
            dao.setJobStatus(jobId, JobStatus.Paused, e.message, e.nextAt)
        } catch (e: RequestRefused) {
            dao.setJobStatus(jobId, JobStatus.Failed, "The AI service refused this request. ${e.message}")
        }
    }

    /** Asks a second time when the first reply is unreadable; null when both were. */
    private suspend fun write(job: Job, part: JobPart, memory: JobMemory): ParsedCards? {
        val known = dao.made(job.id).map { it.question.plain() }.toSet()
        repeat(2) {
            val reply = ring.ask(CardPrompt.SYSTEM, CardPrompt.user(job, part), memory)
            CardParser.parse(reply, job, part, known)?.let { return it }
            Log.w("Pomocard", "The AI's reply for part ${part.position} couldn't be read")
        }
        return null
    }

    /** Puts the checked cards in a deck, all or none, and ends the job. Returns the deck's id. */
    suspend fun save(jobId: String, deckId: String?, newName: String): String = db.withTransaction {
        val target = deckId ?: decks.createDeck(newName)
        dao.made(jobId).forEach { decks.addCard(target, CardDraft(it.type, it.question, it.answer, it.wrongChoices), it.source) }
        dao.deleteJob(jobId)
        target
    }

    companion object {
        /** Splits the text and spreads the wanted cards over it. Parts that need no cards are left out. */
        fun planParts(text: String, count: Int?): List<Pair<String, Int?>> {
            val parts = splitText(text)
            if (count == null) return parts.map { it to null }
            return parts.mapIndexed { i, part -> part to ((i + 1) * count / parts.size - i * count / parts.size) }
                .filter { it.second > 0 }
        }
    }
}
