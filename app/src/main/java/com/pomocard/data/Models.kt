package com.pomocard.data

import androidx.room.Embedded
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import androidx.room.Relation
import com.pomocard.study.CardState
import com.pomocard.study.Rating

// Global ids, updatedAt and deleted marks are here from the start so account sync (Phase 7) can use them.

enum class CardType(val label: String) {
    QuestionAnswer("Question and answer"),
    FillBlank("Fill in the blank"),
    MultipleChoice("Multiple choice"),
}

@Entity(tableName = "decks")
data class Deck(
    @PrimaryKey val id: String,
    val name: String,
    /** Exam day as a count of days since 1970, or null. */
    val examDay: Long? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Entity(tableName = "cards", indices = [Index("deckId")])
data class Card(
    @PrimaryKey val id: String,
    val deckId: String,
    val type: CardType,
    val question: String,
    val answer: String,
    val wrongChoices: List<String>,
    /** The sentence in the user's file this card came from, for cards made by AI. */
    val source: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
    val deleted: Boolean = false,
)

@Entity(tableName = "schedules", indices = [Index("due")])
data class Schedule(
    @PrimaryKey val cardId: String,
    val state: CardState,
    val step: Int,
    val stability: Double,
    val difficulty: Double,
    val due: Long,
    val lastReview: Long?,
    val updatedAt: Long,
)

@Entity(tableName = "review_logs", indices = [Index("cardId")])
data class ReviewLog(
    @PrimaryKey val id: String,
    val cardId: String,
    val rating: Rating,
    val reviewedAt: Long,
    val durationMs: Long,
)

data class DeckSummary(val id: String, val name: String, val examDay: Long?, val total: Int, val due: Int)

data class StudyCard(
    @Embedded val card: Card,
    val examDay: Long?,
    @Relation(parentColumn = "id", entityColumn = "cardId") val schedule: Schedule,
)

@Entity(tableName = "focus_sessions")
data class FocusSession(@PrimaryKey val id: String, val startedAt: Long, val focusMs: Long, val cards: Int)
