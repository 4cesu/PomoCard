package com.pomocard.cloud

import androidx.room.withTransaction
import com.pomocard.ai.SecretBox
import com.pomocard.data.ApiKey
import com.pomocard.data.PomocardDb
import com.pomocard.data.Schedule
import com.pomocard.data.SettingsStore
import com.pomocard.data.Synced
import com.pomocard.data.readCard
import com.pomocard.data.readDeck
import com.pomocard.data.readFocus
import com.pomocard.data.readReview
import com.pomocard.data.readSchedule
import com.pomocard.data.write
import java.io.IOException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONException

private const val DECK = "deck"
private const val CARD = "card"
private const val SCHEDULE = "schedule"
private const val REVIEW = "review"
private const val FOCUS = "focus"
private const val SETTINGS = "settings"
private const val KEY = "key"
private const val CHUNK = 200
private const val EARLY_MS = 60_000L

enum class SyncResult { Done, NeedsChoice, SignedOut, Offline, Failed }

/** @param choosing the decks here belong to another account, so the user has to say what happens to them. */
data class SyncStatus(val busy: Boolean = false, val problem: String? = null, val choosing: Boolean = false)

/**
 * Keeps this phone and the account the same. Everything is saved on the phone first; this fetches what is
 * new online, then sends what is new here. The newest edit wins and reviews are only ever added.
 */
class Sync(
    private val db: PomocardDb,
    private val settings: SettingsStore,
    private val store: AccountStore,
    private val api: CloudApi,
    private val box: SecretBox,
    /** Stops cards being made, before they are removed. */
    private val stopJobs: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val dao = db.dao()
    private val sent = db.syncDao()
    private val ai = db.aiDao()
    private val lock = Mutex()
    private var waiting: Session? = null
    private val _status = MutableStateFlow(SyncStatus())

    val status: StateFlow<SyncStatus> = _status.asStateFlow()
    val account: Flow<Account?> = store.account

    /** Signs in and merges what is on this phone with the account. */
    suspend fun signIn(googleToken: String, nonce: String): SyncResult {
        val result = guarded {
            val session = api.signIn(googleToken, nonce)
            val before = store.lastUser()
            if (before != null && before != session.userId && sent.hasStudyData()) waiting = session else enter(session)
        }
        if (result != SyncResult.Done) return result
        if (waiting == null) return sync()
        _status.value = SyncStatus(choosing = true)
        return SyncResult.NeedsChoice
    }

    /** Finishes a sign-in on a phone with someone else's decks. Null cancels it. */
    suspend fun choose(removeDecks: Boolean?): SyncResult {
        val session = waiting ?: return SyncResult.SignedOut
        waiting = null
        _status.value = SyncStatus()
        if (removeDecks == null) return SyncResult.SignedOut
        val result = guarded {
            if (removeDecks) removeStudyData()
            enter(session)
        }
        return if (result == SyncResult.Done) sync() else result
    }

    private suspend fun enter(session: Session) = withContext(NonCancellable) {
        store.clear()
        sent.forgetSent()
        store.save(session)
    }

    private suspend fun removeStudyData() {
        stopJobs()
        sent.clearStudyData()
    }

    /** Does nothing when the user has no account. */
    suspend fun sync(): SyncResult {
        if (store.account.first() == null) return SyncResult.SignedOut
        return guarded {
            // The user may have signed out while this waited for its turn.
            if (store.account.first() == null) return@guarded
            fetch()
            send()
        }
    }

    suspend fun unsent(): Int = unsentItems().size

    /** @param removeDecks also takes the decks and history off this phone. */
    suspend fun signOut(removeDecks: Boolean) = lock.withLock {
        try {
            withSession(api::signOut)
        } catch (_: SignedOut) {
            // It had already ended.
        } catch (_: IOException) {
            // Offline: the sign-in is still wiped from this phone below.
        } catch (_: CloudError) {
            // The sign-in is still wiped from this phone below.
        }
        leave(removeDecks)
    }

    /** Deletes the account and everything online. The decks on this phone stay. */
    suspend fun deleteAccount(): SyncResult = guarded {
        withSession(api::deleteAccount)
        leave(removeDecks = false)
    }

    private suspend fun leave(removeDecks: Boolean) = withContext(NonCancellable) {
        store.clear()
        if (removeDecks) removeStudyData() else sent.forgetSent()
        _status.value = SyncStatus()
    }

    private suspend fun guarded(work: suspend () -> Unit): SyncResult = lock.withLock {
        _status.value = SyncStatus(busy = true)
        var problem: String? = null
        try {
            work()
            SyncResult.Done
        } catch (_: SignedOut) {
            problem = "You've been signed out. Sign in again to keep syncing. Your decks are still on this phone."
            SyncResult.SignedOut
        } catch (_: IOException) {
            problem = "Couldn't reach your account. Changes are saved on this phone and will sync later."
            SyncResult.Offline
        } catch (_: CloudError) {
            problem = "Your account isn't answering properly. Changes are saved on this phone and will sync later."
            SyncResult.Failed
        } catch (_: LeftBehind) {
            problem = "Something on this phone couldn't be saved online. The rest is synced. A backup file will include it."
            SyncResult.Failed
        } finally {
            _status.value = SyncStatus(problem = problem)
        }
    }

    private class SignedOut : Exception()

    private class LeftBehind : Exception()

    private suspend fun lostSession(): Nothing {
        store.clear()
        throw SignedOut()
    }

    /** Runs [call] with a sign-in that still works, renewing it when needed. */
    private suspend fun <T> withSession(call: suspend (Session) -> T): T {
        val session = store.session() ?: lostSession()
        if (session.expiresAt - EARLY_MS <= now()) return call(renew(session))
        return try {
            call(session)
        } catch (e: CloudError) {
            // 409 is what a deleted account gets while its last pass is still valid.
            if (e.code != 401 && e.code != 409) throw e
            call(renew(session))
        }
    }

    // Each renewal can be used once, so it must be saved even if the app is being closed.
    private suspend fun renew(session: Session): Session = withContext(NonCancellable) {
        try {
            api.refresh(session).also { store.save(it) }
        } catch (e: CloudError) {
            if (e.code in listOf(400, 401, 403)) lostSession() else throw e
        }
    }

    private suspend fun fetch() {
        while (true) {
            val seq = store.seq()
            val items = withSession { api.changes(it, seq) }
            if (items.isEmpty()) return
            apply(items)
            store.setSeq(items.last().seq)
        }
    }

    private suspend fun apply(items: List<CloudItem>) {
        items.filter { it.kind == SETTINGS }.forEach { item -> settings.applySynced(item.data, item.updatedAt) }
        db.withTransaction {
            val decks = items.read(DECK) { readDeck(it.data).copy(deleted = it.deleted) }
            val cards = items.read(CARD) { readCard(it.data).copy(deleted = it.deleted) }
            val myDecks = dao.allDecks().associateBy { it.id }
            val myCards = dao.allCards().associateBy { it.id }
            val mySchedules = dao.allSchedules().associateBy { it.cardId }
            dao.saveDecks(decks.filter { it.updatedAt > (myDecks[it.id]?.updatedAt ?: -1) })
            dao.saveCards(cards.filter { it.updatedAt > (myCards[it.id]?.updatedAt ?: -1) })
            dao.saveSchedules(items.read(SCHEDULE) { readSchedule(it.data) }.map { merge(mySchedules[it.cardId], it) })
            dao.addLogs(items.read(REVIEW) { readReview(it.data) })
            dao.addFocus(items.read(FOCUS) { readFocus(it.data) })
            items.read(KEY) { readKey(it, box::lock) }.forEach { takeKey(it) }
            sent.markSent(items.map { Synced(it.kind, it.id, it.updatedAt) })
        }
    }

    private suspend fun takeKey(theirs: ApiKey) {
        val all = ai.allKeys()
        val mine = all.find { it.id == theirs.id }
        if (theirs.updatedAt <= (mine?.updatedAt ?: -1)) return
        if (theirs.deleted) return ai.putKey(theirs)
        val secret = box.unlock(theirs.secret)
        // The user may have typed the same key on both devices before they synced. One is enough.
        all.filter {
            it.id != theirs.id && !it.deleted && it.baseUrl == theirs.baseUrl && it.model == theirs.model &&
                box.unlock(it.secret) == secret && sent.sentVersion(KEY, it.id) == null
        }.forEach { ai.forgetKey(it.id) }
        // A key that is resting here keeps resting, unless it was really changed.
        val same = mine != null && !mine.deleted && mine.model == theirs.model && box.unlock(mine.secret) == secret
        ai.putKey(
            if (same) theirs.copy(status = mine.status, restingUntil = mine.restingUntil, strikes = mine.strikes, note = mine.note) else theirs,
        )
    }

    /**
     * The schedule from the latest review counts, even when the other was touched later by an exam date.
     * A winner with an older time gets a newer one, so the account accepts it too.
     */
    private fun merge(mine: Schedule?, theirs: Schedule): Schedule {
        if (mine == null) return theirs
        val order = compareBy<Schedule>({ it.lastReview ?: 0L }, { it.updatedAt })
        val (winner, loser) = if (order.compare(theirs, mine) > 0) theirs to mine else mine to theirs
        return if (winner.updatedAt < loser.updatedAt) winner.copy(updatedAt = loser.updatedAt + 1) else winner
    }

    /** Skips items this version can't read, instead of never syncing again. */
    private fun <T> List<CloudItem>.read(kind: String, read: (CloudItem) -> T): List<T> = filter { it.kind == kind }.mapNotNull {
        try {
            read(it)
        } catch (_: JSONException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    private suspend fun send() {
        var refused = 0
        unsentItems().chunked(CHUNK).forEach { chunk ->
            if (trySave(chunk)) return@forEach
            // One item the database won't take must not hold back the others.
            refused += chunk.count { !trySave(listOf(it)) }
        }
        store.setSyncedAt(now())
        if (refused > 0) throw LeftBehind()
    }

    private suspend fun trySave(items: List<CloudItem>): Boolean {
        try {
            withSession { api.save(it, items) }
        } catch (e: CloudError) {
            if (e.code == 400 || e.code == 413) return false
            throw e
        }
        sent.markSent(items.map { Synced(it.kind, it.id, it.updatedAt) })
        return true
    }

    private suspend fun unsentItems(): List<CloudItem> = buildList {
        settings.toSync()?.let { (data, time) ->
            if (time > (sent.sentVersion(SETTINGS, SETTINGS) ?: -1)) add(CloudItem(SETTINGS, SETTINGS, data, time, false))
        }
        sent.unsentKeys().forEach { key ->
            // One this device can no longer unlock is left alone, so a good copy online stays.
            val secret = if (key.deleted) "" else box.unlock(key.secret) ?: return@forEach
            add(CloudItem(KEY, key.id, write(key, secret), key.updatedAt, key.deleted))
        }
        sent.unsentDecks().mapTo(this) { CloudItem(DECK, it.id, write(it), it.updatedAt, it.deleted) }
        sent.unsentCards().mapTo(this) { CloudItem(CARD, it.id, write(it), it.updatedAt, it.deleted) }
        sent.unsentSchedules().mapTo(this) { CloudItem(SCHEDULE, it.cardId, write(it), it.updatedAt, false) }
        sent.unsentLogs().mapTo(this) { CloudItem(REVIEW, it.id, write(it), it.reviewedAt, false) }
        sent.unsentFocus().mapTo(this) { CloudItem(FOCUS, it.id, write(it), it.startedAt, false) }
    }
}
