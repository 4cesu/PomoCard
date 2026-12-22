package com.pomocard.data

import androidx.room.ColumnInfo
import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Insert
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

// Jobs stay on this device. API keys sync with the user's account, but are never in backup files.

/** [light] describes the names of quick, cheap models that are good enough for cards, best choice first. */
enum class AiService(val label: String, val baseUrl: String, private vararg val light: String) {
    Gemini("Google Gemini", "https://generativelanguage.googleapis.com/v1beta/openai/", "flash-lite", "helium", "flash"),
    OpenRouter("OpenRouter", "https://openrouter.ai/api/v1/", "nemotron.*super.*:free", "gemma.*:free", ":free"),
    Nvidia("NVIDIA NIM", "https://integrate.api.nvidia.com/v1/", "nemotron.*lightning", "nemotron.*super", "-flash", "nemotron"),
    OpenAi("OpenAI", "https://api.openai.com/v1/", "-luna", "-mini", "-nano"),
    Claude("Anthropic Claude", "https://api.anthropic.com/v1/", "haiku", "sonnet"),
    Custom("Other service", "", "flash-lite", "-luna", "haiku", "-flash", "-mini", "-lite");

    /** The newest model of the lightest kind this service offers, or null when none is known to be light. */
    fun recommended(models: List<String>): String? {
        val steady = models.filterNot { UNSTEADY.containsMatchIn(it.lowercase()) }
        return light.firstNotNullOfOrNull { name ->
            steady.filter { Regex(name).containsMatchIn(it.lowercase()) }
                .maxWithOrNull(compareBy<String> { version(it) }.thenByDescending { it.length }.thenBy { it })
        }
    }

    fun isLight(model: String) = light.any { Regex(it).containsMatchIn(model.lowercase()) }

    private companion object {
        /** Test versions, names that can change what they point to, and special editions. */
        val UNSTEADY = Regex("preview|-exp|latest|:batch|-pro|omni")
        val DATE = Regex("-\\d{4}-?\\d{2}-?\\d{2}")
        val NUMBER = Regex("\\d+")

        /** "gpt-5.4-mini-2026-03-17" is 5.4, so 5.10 counts as newer than 5.9. */
        fun version(model: String): Int {
            val numbers = NUMBER.findAll(model.replace(DATE, "")).mapNotNull { it.value.toIntOrNull() }.map { it.coerceAtMost(999) }.toList()
            return (numbers.getOrNull(0) ?: 0) * 1000 + (numbers.getOrNull(1) ?: 0)
        }
    }
}

enum class KeyStatus { Ready, Resting, OutOfCredit, Invalid, PickModel }

@Entity(tableName = "api_keys")
data class ApiKey(
    @PrimaryKey val id: String,
    val service: AiService,
    val label: String,
    val baseUrl: String,
    val model: String,
    /** Encrypted; only SecretBox can read it. */
    val secret: String,
    val position: Int,
    val enabled: Boolean = true,
    val status: KeyStatus = KeyStatus.Ready,
    val restingUntil: Long? = null,
    /** Limits hit in a row, used to rest longer each time. */
    val strikes: Int = 0,
    val note: String? = null,
    /** Last change by the user. Resting and other statuses don't count, because they stay on this device. */
    @ColumnInfo(defaultValue = "1") val updatedAt: Long = 1,
    /** Kept without its secret, so other devices learn it was deleted. */
    @ColumnInfo(defaultValue = "0") val deleted: Boolean = false,
) {
    /** Who receives the user's text when this key is used. */
    val receiver get() = if (service == AiService.Custom) baseUrl.substringAfter("://").substringBefore('/') else service.label

    fun isReady(now: Long) =
        enabled && (status == KeyStatus.Ready || (status == KeyStatus.Resting && (restingUntil ?: 0) <= now))
}

enum class Difficulty { Easy, Medium, Hard }

enum class JobStatus { Running, Paused, Ready, Failed }

/** One file or pasted text being turned into cards. */
@Entity(tableName = "jobs")
data class Job(
    @PrimaryKey val id: String,
    val name: String,
    /** Cards wanted, or null to let the AI decide. */
    val count: Int?,
    val types: List<String>,
    val difficulty: Difficulty,
    val status: JobStatus,
    val dropped: Int = 0,
    val message: String? = null,
    val resumeAt: Long? = null,
    val createdAt: Long,
) {
    val cardTypes get() = CardType.entries.filter { it.name in types }
}

@Entity(tableName = "job_parts", primaryKeys = ["jobId", "position"])
data class JobPart(val jobId: String, val position: Int, val text: String, val wanted: Int?, val done: Boolean = false)

/** A card the AI made that the user has not saved yet. */
@Entity(tableName = "made_cards")
data class MadeCard(
    @PrimaryKey val id: String,
    val jobId: String,
    val position: Int,
    val type: CardType,
    val question: String,
    val answer: String,
    val wrongChoices: List<String>,
    val source: String?,
    /** True when the source sentence is not in the user's text, so the card may be made up. */
    val flagged: Boolean,
)

data class JobProgress(val done: Int, val total: Int)

@Dao
interface AiDao {
    @Query("SELECT * FROM api_keys WHERE deleted = 0 ORDER BY position, id")
    fun observeKeys(): Flow<List<ApiKey>>

    @Query("SELECT * FROM api_keys WHERE deleted = 0 ORDER BY position, id")
    suspend fun keys(): List<ApiKey>

    /** Saves the user's own change. */
    @Transaction
    suspend fun saveKey(key: ApiKey) =
        putKey(key.copy(updatedAt = maxOf(System.currentTimeMillis(), (keyTime(key.id) ?: 0L) + 1)))

    /** Saves a key exactly as it is, for syncing. */
    @Upsert
    suspend fun putKey(key: ApiKey)

    @Query("SELECT updatedAt FROM api_keys WHERE id = :id")
    suspend fun keyTime(id: String): Long?

    /** Deleted ones too. */
    @Query("SELECT * FROM api_keys")
    suspend fun allKeys(): List<ApiKey>

    @Query("DELETE FROM api_keys WHERE id = :id")
    suspend fun forgetKey(id: String)

    @Query("UPDATE api_keys SET position = :position, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id AND position != :position")
    suspend fun setKeyPosition(id: String, position: Int, now: Long)

    @Transaction
    suspend fun reorderKeys(ids: List<String>) = ids.forEachIndexed { position, id -> setKeyPosition(id, position, System.currentTimeMillis()) }

    @Query("UPDATE api_keys SET deleted = 1, secret = '', updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun deleteKey(id: String, now: Long)

    @Query("UPDATE api_keys SET status = :status, restingUntil = :until, strikes = :strikes, note = :note WHERE id = :id")
    suspend fun setKeyStatus(id: String, status: KeyStatus, until: Long?, strikes: Int, note: String?)

    @Query("UPDATE api_keys SET enabled = :enabled, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun setKeyEnabled(id: String, enabled: Boolean, now: Long)

    @Query("SELECT * FROM jobs ORDER BY createdAt DESC LIMIT 1")
    fun observeJob(): Flow<Job?>

    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun job(id: String): Job?

    @Query("SELECT COALESCE(SUM(done), 0) AS done, COUNT(*) AS total FROM job_parts WHERE jobId = :jobId")
    fun observeProgress(jobId: String): Flow<JobProgress>

    @Query("SELECT * FROM made_cards WHERE jobId = :jobId ORDER BY flagged DESC, position")
    fun observeMade(jobId: String): Flow<List<MadeCard>>

    @Query("SELECT * FROM made_cards WHERE jobId = :jobId ORDER BY position")
    suspend fun made(jobId: String): List<MadeCard>

    @Query("SELECT * FROM made_cards WHERE id = :id")
    suspend fun madeCard(id: String): MadeCard?

    @Query("SELECT * FROM job_parts WHERE jobId = :jobId AND done = 0 ORDER BY position")
    suspend fun openParts(jobId: String): List<JobPart>

    @Insert
    suspend fun insertJob(job: Job)

    @Insert
    suspend fun insertParts(parts: List<JobPart>)

    @Insert
    suspend fun insertMade(cards: List<MadeCard>)

    @Upsert
    suspend fun saveMade(card: MadeCard)

    @Query("DELETE FROM made_cards WHERE id = :id")
    suspend fun deleteMade(id: String)

    @Query("UPDATE jobs SET status = :status, message = :message, resumeAt = :resumeAt WHERE id = :id")
    suspend fun setJobStatus(id: String, status: JobStatus, message: String? = null, resumeAt: Long? = null)

    @Query("UPDATE jobs SET dropped = dropped + :count WHERE id = :id")
    suspend fun addDropped(id: String, count: Int)

    @Query("UPDATE job_parts SET done = 1 WHERE jobId = :jobId AND position = :position")
    suspend fun markDone(jobId: String, position: Int)

    @Query("DELETE FROM jobs WHERE id = :id")
    suspend fun deleteJobRow(id: String)

    @Query("DELETE FROM job_parts WHERE jobId = :id")
    suspend fun deleteParts(id: String)

    @Query("DELETE FROM made_cards WHERE jobId = :id")
    suspend fun deleteAllMade(id: String)

    @Transaction
    suspend fun createJob(job: Job, parts: List<JobPart>) {
        insertJob(job)
        insertParts(parts)
    }

    /** Cards and progress are saved together, so stopping halfway never loses or repeats a part. */
    @Transaction
    suspend fun finishPart(part: JobPart, cards: List<MadeCard>, dropped: Int) {
        if (job(part.jobId) == null) return // Cancelled while the AI was answering.
        insertMade(cards)
        addDropped(part.jobId, dropped)
        markDone(part.jobId, part.position)
    }

    @Transaction
    suspend fun deleteJob(id: String) {
        deleteJobRow(id)
        deleteParts(id)
        deleteAllMade(id)
    }
}
