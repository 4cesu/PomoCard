package com.pomocard.ui

import android.app.Activity
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.pomocard.cloud.Account
import com.pomocard.cloud.GoogleSignInError
import com.pomocard.cloud.Sync
import com.pomocard.cloud.SyncResult
import com.pomocard.cloud.SyncStatus
import com.pomocard.cloud.askGoogle
import com.pomocard.cloud.forgetGoogle
import com.pomocard.study.FocusTimer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class AccountState(val account: Account? = null, val status: SyncStatus = SyncStatus())

class AccountViewModel(private val sync: Sync, private val timer: FocusTimer) : ViewModel() {
    /** Google's own problems, shown until the next try. */
    private val googleProblem = MutableStateFlow<String?>(null)

    val state: StateFlow<AccountState> = combine(sync.account, sync.status, googleProblem) { account, status, problem ->
        AccountState(account, if (problem != null && !status.busy) SyncStatus(problem = problem) else status)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AccountState())

    fun signIn(activity: Activity, onSignedIn: () -> Unit = {}) {
        viewModelScope.launch {
            googleProblem.value = null
            try {
                val google = askGoogle(activity) ?: return@launch
                sync.signIn(google.token, google.nonce)
                // Signed in counts, even when the first sync has to wait for better internet.
                if (sync.account.first() != null) onSignedIn()
            } catch (e: GoogleSignInError) {
                googleProblem.value = e.message
            }
        }
    }

    /** What to do with another account's decks on this device. Null cancels signing in. */
    fun choose(activity: Activity, removeDecks: Boolean?) {
        viewModelScope.launch {
            if (removeDecks == true) timer.finish()
            sync.choose(removeDecks)
            if (removeDecks == null) forgetGoogle(activity)
        }
    }

    fun syncNow() {
        viewModelScope.launch { sync.sync() }
    }

    fun countUnsent(onCounted: (Int) -> Unit) {
        viewModelScope.launch { onCounted(sync.unsent()) }
    }

    fun signOut(activity: Activity, removeDecks: Boolean) {
        viewModelScope.launch {
            if (removeDecks) timer.finish()
            sync.signOut(removeDecks)
            forgetGoogle(activity)
        }
    }

    fun deleteAccount(activity: Activity) {
        viewModelScope.launch { if (sync.deleteAccount() == SyncResult.Done) forgetGoogle(activity) }
    }
}
