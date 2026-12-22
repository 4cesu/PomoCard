package com.pomocard.data

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert

/** The version of an item that the account already has. Anything newer on this phone still has to be sent. */
@Entity(tableName = "synced", primaryKeys = ["kind", "id"])
data class Synced(val kind: String, val id: String, val updatedAt: Long)

@Dao
interface SyncDao {
    @Query("SELECT d.* FROM decks d LEFT JOIN synced s ON s.kind = 'deck' AND s.id = d.id WHERE s.id IS NULL OR s.updatedAt < d.updatedAt")
    suspend fun unsentDecks(): List<Deck>

    @Query("SELECT c.* FROM cards c LEFT JOIN synced s ON s.kind = 'card' AND s.id = c.id WHERE s.id IS NULL OR s.updatedAt < c.updatedAt")
    suspend fun unsentCards(): List<Card>

    @Query("SELECT x.* FROM schedules x LEFT JOIN synced s ON s.kind = 'schedule' AND s.id = x.cardId WHERE s.id IS NULL OR s.updatedAt < x.updatedAt")
    suspend fun unsentSchedules(): List<Schedule>

    @Query("SELECT r.* FROM review_logs r LEFT JOIN synced s ON s.kind = 'review' AND s.id = r.id WHERE s.id IS NULL")
    suspend fun unsentLogs(): List<ReviewLog>

    @Query("SELECT f.* FROM focus_sessions f LEFT JOIN synced s ON s.kind = 'focus' AND s.id = f.id WHERE s.id IS NULL")
    suspend fun unsentFocus(): List<FocusSession>

    @Query("SELECT k.* FROM api_keys k LEFT JOIN synced s ON s.kind = 'key' AND s.id = k.id WHERE s.id IS NULL OR s.updatedAt < k.updatedAt")
    suspend fun unsentKeys(): List<ApiKey>

    @Query("SELECT updatedAt FROM synced WHERE kind = :kind AND id = :id")
    suspend fun sentVersion(kind: String, id: String): Long?

    @Upsert
    suspend fun markSent(items: List<Synced>)

    @Query("DELETE FROM synced")
    suspend fun forgetSent()

    @Query("DELETE FROM decks")
    suspend fun clearDecks()

    @Query("DELETE FROM cards")
    suspend fun clearCards()

    @Query("DELETE FROM schedules")
    suspend fun clearSchedules()

    @Query("DELETE FROM review_logs")
    suspend fun clearLogs()

    @Query("DELETE FROM focus_sessions")
    suspend fun clearFocus()

    @Query("DELETE FROM jobs")
    suspend fun clearJobs()

    @Query("DELETE FROM job_parts")
    suspend fun clearJobParts()

    @Query("DELETE FROM made_cards")
    suspend fun clearMadeCards()

    @Query("DELETE FROM api_keys")
    suspend fun clearKeys()

    /** True when there is something here that belongs to whoever used the app before. */
    @Query("SELECT EXISTS (SELECT 1 FROM decks) OR EXISTS (SELECT 1 FROM review_logs) OR EXISTS (SELECT 1 FROM focus_sessions)" +
        " OR EXISTS (SELECT 1 FROM api_keys WHERE deleted = 0)")
    suspend fun hasStudyData(): Boolean

    /** Removes the user's decks, history, unfinished cards and AI keys from this phone only. */
    @Transaction
    suspend fun clearStudyData() {
        clearDecks()
        clearCards()
        clearSchedules()
        clearLogs()
        clearFocus()
        clearJobs()
        clearJobParts()
        clearMadeCards()
        clearKeys()
        forgetSent()
    }
}
