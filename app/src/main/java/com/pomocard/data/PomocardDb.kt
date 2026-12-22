package com.pomocard.data

import androidx.room.AutoMigration
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.RoomDatabase
import androidx.room.Transaction
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.Upsert
import com.pomocard.study.ReviewPoint
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray

// Every edit gets a later time than the version it replaces, even when this phone's clock is behind. Sync relies on it.
@Dao
interface PomocardDao {
    @Query(
        """
        SELECT d.id, d.name, d.examDay, COUNT(c.id) AS total,
            COALESCE(SUM(CASE WHEN s.due <= :now THEN 1 ELSE 0 END), 0) AS due
        FROM decks d
        LEFT JOIN cards c ON c.deckId = d.id AND c.deleted = 0
        LEFT JOIN schedules s ON s.cardId = c.id
        WHERE d.deleted = 0
        GROUP BY d.id
        ORDER BY due DESC, d.name COLLATE NOCASE
        """,
    )
    fun observeDecks(now: Long): Flow<List<DeckSummary>>

    @Query("SELECT * FROM cards WHERE deckId = :deckId AND deleted = 0 ORDER BY createdAt DESC")
    fun observeCards(deckId: String): Flow<List<Card>>

    @Transaction
    @Query(
        """
        SELECT c.*, d.examDay FROM cards c
        JOIN decks d ON d.id = c.deckId AND d.deleted = 0
        JOIN schedules s ON s.cardId = c.id
        WHERE c.deleted = 0 AND s.due <= :now AND (:deckId IS NULL OR c.deckId = :deckId)
        """,
    )
    suspend fun dueCards(now: Long, deckId: String?): List<StudyCard>

    @Query("UPDATE decks SET examDay = :examDay, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun setExamDay(id: String, examDay: Long?, now: Long)

    @Query(
        """
        UPDATE schedules SET due = :latest, updatedAt = MAX(:now, updatedAt + 1)
        WHERE due > :latest AND cardId IN (SELECT id FROM cards WHERE deckId = :deckId)
        """,
    )
    suspend fun bringForward(deckId: String, latest: Long, now: Long)

    @Insert
    suspend fun insertFocus(session: FocusSession)

    @Query(
        """
        SELECT COUNT(*) FROM cards c
        JOIN decks d ON d.id = c.deckId AND d.deleted = 0
        JOIN schedules s ON s.cardId = c.id
        WHERE c.deleted = 0 AND s.due <= :now
        """,
    )
    suspend fun dueCount(now: Long): Int

    @Query("SELECT reviewedAt, rating FROM review_logs WHERE reviewedAt >= :since")
    fun observeReviews(since: Long): Flow<List<ReviewPoint>>

    /** Every day with a review, like 2026-03-01, in the phone's time zone. */
    @Query("SELECT DISTINCT date(reviewedAt / 1000, 'unixepoch', 'localtime') FROM review_logs")
    fun observeStudyDays(): Flow<List<String>>

    @Query("SELECT COALESCE(SUM(focusMs), 0) FROM focus_sessions WHERE startedAt >= :since")
    fun observeFocusMs(since: Long): Flow<Long>

    /** Usual time per card. Long gaps count as a minute, because the user probably walked away. */
    @Query("SELECT AVG(MIN(durationMs, 60000)) FROM (SELECT durationMs FROM review_logs ORDER BY reviewedAt DESC LIMIT 200)")
    fun observeCardMs(): Flow<Double?>

    @Query("SELECT * FROM decks")
    suspend fun allDecks(): List<Deck>

    @Query("SELECT * FROM cards")
    suspend fun allCards(): List<Card>

    @Query("SELECT * FROM schedules")
    suspend fun allSchedules(): List<Schedule>

    @Query("SELECT * FROM review_logs")
    suspend fun allLogs(): List<ReviewLog>

    @Query("SELECT * FROM focus_sessions")
    suspend fun allFocus(): List<FocusSession>

    @Upsert
    suspend fun saveDecks(decks: List<Deck>)

    @Upsert
    suspend fun saveCards(cards: List<Card>)

    @Upsert
    suspend fun saveSchedules(schedules: List<Schedule>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addLogs(logs: List<ReviewLog>)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addFocus(sessions: List<FocusSession>)

    @Query("SELECT * FROM cards WHERE id = :id")
    suspend fun card(id: String): Card?

    @Insert
    suspend fun insertDeck(deck: Deck)

    @Query("UPDATE decks SET name = :name, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun renameDeck(id: String, name: String, now: Long)

    @Query("UPDATE decks SET deleted = 1, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun deleteDeck(id: String, now: Long)

    @Query("UPDATE cards SET deleted = 1, updatedAt = MAX(:now, updatedAt + 1) WHERE id = :id")
    suspend fun deleteCard(id: String, now: Long)

    @Upsert
    suspend fun saveCard(card: Card)

    @Upsert
    suspend fun saveSchedule(schedule: Schedule)

    @Query("SELECT updatedAt FROM schedules WHERE cardId = :cardId")
    suspend fun scheduleTime(cardId: String): Long?

    @Insert
    suspend fun insertLog(log: ReviewLog)

    @Query("SELECT * FROM review_logs WHERE cardId = :cardId ORDER BY reviewedAt")
    suspend fun logs(cardId: String): List<ReviewLog>

    @Transaction
    suspend fun addCard(card: Card, schedule: Schedule) {
        saveCard(card)
        saveSchedule(schedule)
    }

    @Transaction
    suspend fun recordReview(schedule: Schedule, log: ReviewLog): Schedule {
        val saved = schedule.copy(updatedAt = maxOf(schedule.updatedAt, (scheduleTime(schedule.cardId) ?: 0L) + 1))
        saveSchedule(saved)
        insertLog(log)
        return saved
    }
}

class Converters {
    @TypeConverter
    fun toJson(values: List<String>): String = JSONArray(values).toString()

    @TypeConverter
    fun fromJson(json: String): List<String> = JSONArray(json).let { array -> List(array.length(), array::getString) }
}

@Database(
    entities = [
        Deck::class, Card::class, Schedule::class, ReviewLog::class, FocusSession::class,
        ApiKey::class, Job::class, JobPart::class, MadeCard::class, Synced::class,
    ],
    version = 4,
    autoMigrations = [AutoMigration(from = 1, to = 2), AutoMigration(from = 2, to = 3), AutoMigration(from = 3, to = 4)],
)
@TypeConverters(Converters::class)
abstract class PomocardDb : RoomDatabase() {
    abstract fun dao(): PomocardDao
    abstract fun aiDao(): AiDao
    abstract fun syncDao(): SyncDao
}
