package com.pomocard.data

import androidx.room.withTransaction
import com.pomocard.study.CardState
import com.pomocard.study.Rating
import com.pomocard.study.TimerLengths
import kotlinx.coroutines.flow.first
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

private const val VERSION = 1
private const val APP = "Pomocard"

class BackupError(message: String) : Exception(message)

data class Restored(val decks: Int, val cards: Int)

/** Turns everything except API keys into one file, and back. */
class Backup(private val db: PomocardDb, private val settings: SettingsStore, private val now: () -> Long = System::currentTimeMillis) {
    private val dao = db.dao()

    suspend fun export(): String {
        val lengths = settings.lengths.first()
        return db.withTransaction {
            val decks = dao.allDecks().filter { !it.deleted }
            val deckIds = decks.map { it.id }.toSet()
            val cards = dao.allCards().filter { !it.deleted && it.deckId in deckIds }
            val cardIds = cards.map { it.id }.toSet()
            JSONObject()
                .put("app", APP).put("version", VERSION).put("savedAt", now())
                .put("decks", decks.toArray(::write))
                .put("cards", cards.toArray(::write))
                .put("schedules", dao.allSchedules().filter { it.cardId in cardIds }.toArray(::write))
                // Reviews of deleted cards stay, because they still count in the stats.
                .put("reviews", dao.allLogs().toArray(::write))
                .put("focus", dao.allFocus().toArray(::write))
        }
            .put("theme", settings.theme.first()?.name)
            .put("reminder", settings.reminder.first())
            .put("timer", JSONArray(listOf(lengths.focus, lengths.rest, lengths.longRest)))
            .toString()
    }

    /**
     * Adds a backup to what is already here. Things that were deleted come back. When both sides have
     * the same thing, the newest one stays. All or nothing.
     */
    suspend fun restore(text: String): Restored {
        val file = parse(text)
        db.withTransaction {
            val myDecks = dao.allDecks().associateBy { it.id }
            val myCards = dao.allCards().associateBy { it.id }
            val mySchedules = dao.allSchedules().associateBy { it.cardId }
            dao.saveDecks(file.decks.mapNotNull { theirs ->
                val mine = myDecks[theirs.id]
                if (mine?.deleted == true) theirs.copy(updatedAt = maxOf(now(), mine.updatedAt + 1)) else theirs.takeIf { mine == null || it.updatedAt > mine.updatedAt }
            })
            dao.saveCards(file.cards.mapNotNull { theirs ->
                val mine = myCards[theirs.id]
                if (mine?.deleted == true) theirs.copy(updatedAt = maxOf(now(), mine.updatedAt + 1)) else theirs.takeIf { mine == null || it.updatedAt > mine.updatedAt }
            })
            val inFile = file.schedules.associateBy { it.cardId }
            dao.saveSchedules(file.cards.mapNotNull { card ->
                val mine = mySchedules[card.id]
                val theirs = inFile[card.id] ?: newSchedule(card.id, now())
                theirs.takeIf { mine == null || it.updatedAt > mine.updatedAt }
            })
            dao.addLogs(file.reviews)
            dao.addFocus(file.focus)
        }
        file.theme?.let { settings.setTheme(it) }
        file.lengths?.let { settings.setLengths(it) }
        file.reminder?.let { settings.setReminder(it) }
        return Restored(file.decks.size, file.cards.size)
    }

    private class Contents(
        val decks: List<Deck>,
        val cards: List<Card>,
        val schedules: List<Schedule>,
        val reviews: List<ReviewLog>,
        val focus: List<FocusSession>,
        val theme: AppTheme?,
        val lengths: TimerLengths?,
        val reminder: Int?,
    )

    private fun parse(text: String): Contents = try {
        val json = JSONObject(text)
        if (json.optString("app") != APP) throw BackupError("This isn't a Pomocard backup file.")
        if (json.getInt("version") > VERSION) throw BackupError("This backup is from a newer Pomocard. Update the app first.")
        val decks = json.getJSONArray("decks").toList(::readDeck)
        val deckIds = decks.map { it.id }.toSet()
        Contents(
            decks,
            json.getJSONArray("cards").toList(::readCard).filter { it.deckId in deckIds },
            json.getJSONArray("schedules").toList(::readSchedule),
            json.getJSONArray("reviews").toList(::readReview),
            json.getJSONArray("focus").toList(::readFocus),
            AppTheme.entries.find { it.name == json.optString("theme") },
            json.optJSONArray("timer")?.let { array ->
                val minutes = List(3) { array.getInt(it).coerceIn(1, MAX_MINUTES) }
                TimerLengths(minutes[0], minutes[1], minutes[2])
            },
            if (json.has("reminder")) json.getInt("reminder").coerceIn(0, 24 * 60 - 1) else null,
        )
    } catch (e: JSONException) {
        throw BackupError("This backup file is damaged or isn't from Pomocard.").apply { initCause(e) }
    } catch (e: IllegalArgumentException) {
        throw BackupError("This backup file is damaged.").apply { initCause(e) }
    } catch (e: StackOverflowError) {
        throw BackupError("This backup file is damaged.").apply { initCause(e) }
    } catch (e: OutOfMemoryError) {
        throw BackupError("This backup file is too big for this device.").apply { initCause(e) }
    }

    private companion object {
        const val MAX_MINUTES = 180
    }
}

// Anything outside these limits would crash the app later, on every start, so the whole file is refused.
private const val MAX_TIME = 10_000_000_000_000
private const val MAX_DAY = 100_000L
private const val MAX_CHARS = 100_000
private const val DAY_MS = 86_400_000L
private const val MAX_ROUND_CARDS = 100_000

private fun JSONObject.time(name: String) = getLong(name).also { require(it in 0..MAX_TIME) { name } }

private fun JSONObject.text(name: String) = getString(name).also { require(it.length <= MAX_CHARS) { name } }

private fun <T> List<T>.toArray(write: (T) -> JSONObject) = JSONArray().also { array -> forEach { array.put(write(it)) } }

private fun <T> JSONArray.toList(read: (JSONObject) -> T) = List(length()) { read(getJSONObject(it)) }

internal fun write(deck: Deck) = JSONObject()
    .put("id", deck.id).put("name", deck.name).put("examDay", deck.examDay).put("createdAt", deck.createdAt).put("updatedAt", deck.updatedAt)

internal fun readDeck(json: JSONObject) = Deck(
    json.getString("id"), json.text("name"), if (json.has("examDay")) json.getLong("examDay").also { require(it in 0..MAX_DAY) } else null,
    json.time("createdAt"), json.time("updatedAt"),
)

internal fun write(card: Card) = JSONObject()
    .put("id", card.id).put("deck", card.deckId).put("type", card.type.name).put("question", card.question).put("answer", card.answer)
    .put("wrong", JSONArray(card.wrongChoices)).put("source", card.source).put("createdAt", card.createdAt).put("updatedAt", card.updatedAt)

internal fun readCard(json: JSONObject) = Card(
    json.getString("id"), json.getString("deck"), CardType.valueOf(json.getString("type")), json.text("question"), json.text("answer"),
    json.getJSONArray("wrong").let { array -> List(array.length(), array::getString) }.also { all -> require(all.sumOf { it.length } <= MAX_CHARS) },
    if (json.has("source")) json.text("source") else null, json.time("createdAt"), json.time("updatedAt"),
)

internal fun write(schedule: Schedule) = JSONObject()
    .put("card", schedule.cardId).put("state", schedule.state.name).put("step", schedule.step).put("stability", schedule.stability)
    .put("difficulty", schedule.difficulty).put("due", schedule.due).put("lastReview", schedule.lastReview).put("updatedAt", schedule.updatedAt)

internal fun readSchedule(json: JSONObject) = Schedule(
    json.getString("card"), CardState.valueOf(json.getString("state")), json.getInt("step"), json.getDouble("stability"),
    json.getDouble("difficulty"), json.time("due"), if (json.has("lastReview")) json.time("lastReview") else null, json.time("updatedAt"),
).also {
    require(it.step in 0..(if (it.state == CardState.Relearning) 0 else 1)) { "step" }
    // A NaN fails these too. New cards have no memory yet, so theirs are zero.
    require(if (it.state == CardState.New) it.stability == 0.0 else it.stability in 0.001..100_000.0) { "stability" }
    require(if (it.state == CardState.New) it.difficulty == 0.0 else it.difficulty in 1.0..10.0) { "difficulty" }
}

internal fun write(log: ReviewLog) = JSONObject()
    .put("id", log.id).put("card", log.cardId).put("rating", log.rating.name).put("at", log.reviewedAt).put("ms", log.durationMs)

internal fun readReview(json: JSONObject) = ReviewLog(
    json.getString("id"), json.getString("card"), Rating.valueOf(json.getString("rating")), json.time("at"), json.getLong("ms").coerceIn(0, DAY_MS),
)

internal fun write(session: FocusSession) = JSONObject()
    .put("id", session.id).put("at", session.startedAt).put("ms", session.focusMs).put("cards", session.cards)

internal fun readFocus(json: JSONObject) =
    FocusSession(json.getString("id"), json.time("at"), json.getLong("ms").coerceIn(0, DAY_MS), json.getInt("cards").coerceIn(0, MAX_ROUND_CARDS))
