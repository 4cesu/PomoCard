package com.pomocard.cloud

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.pomocard.ai.SecretBox
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.accountStore by preferencesDataStore("account")
private val SESSION = stringPreferencesKey("session")
private val EMAIL = stringPreferencesKey("email")
private val LAST_USER = stringPreferencesKey("lastUser")

// Raise the number when the app learns to read something new, so items an older version skipped are fetched again.
private val SEQ = longPreferencesKey("seq1")
private val SYNCED_AT = longPreferencesKey("syncedAt")

data class Account(val email: String, val syncedAt: Long?)

/** Remembers who is signed in. The sign-in itself is stored encrypted, like the AI keys. */
class AccountStore(private val store: DataStore<Preferences>, private val box: SecretBox) {
    constructor(context: Context, box: SecretBox) : this(context.accountStore, box)

    /** Null when signed out. */
    val account: Flow<Account?> = store.data.map { all -> all[EMAIL]?.let { Account(it, all[SYNCED_AT]) } }

    suspend fun session(): Session? = store.data.first()[SESSION]?.let(box::unlock)?.let(Session::fromJson)

    suspend fun save(session: Session) {
        val locked = box.lock(session.toJson())
        store.edit {
            it[SESSION] = locked
            it[EMAIL] = session.email
            it[LAST_USER] = session.userId
        }
    }

    /** The number of the last change this phone has seen. */
    suspend fun seq(): Long = store.data.first()[SEQ] ?: 0

    suspend fun setSeq(seq: Long) {
        store.edit { it[SEQ] = seq }
    }

    suspend fun setSyncedAt(time: Long) {
        store.edit { it[SYNCED_AT] = time }
    }

    /** Whose decks are on this phone. Stays after signing out. */
    suspend fun lastUser(): String? = store.data.first()[LAST_USER]

    suspend fun clear() {
        store.edit { all ->
            val user = all[LAST_USER]
            all.clear()
            if (user != null) all[LAST_USER] = user
        }
    }
}
