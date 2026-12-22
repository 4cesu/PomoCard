package com.pomocard.ui

import android.text.format.DateUtils
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** The account part of Settings. */
@Composable
fun AccountSection(vm: AccountViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val activity = LocalActivity.current ?: return
    /** Changes not online yet, counted when the user asks to sign out. */
    var leaving by rememberSaveable { mutableStateOf<Int?>(null) }
    var deleting by rememberSaveable { mutableStateOf(false) }
    val busy = state.status.busy
    val account = state.account
    SectionTitle("Account", Modifier.padding(top = 26.dp, bottom = 8.dp))
    Column(Modifier.fillMaxWidth(), Arrangement.spacedBy(10.dp)) {
        if (account == null) {
            SoftText("Sign in to keep your decks, progress and AI keys online, so they follow you to a new device.")
            Problem(state)
            SecondButton(if (busy) "Signing in…" else "Continue with Google", { if (!busy) vm.signIn(activity) })
            return@Column
        }
        Text(account.email, style = MaterialTheme.typography.titleMedium)
        SoftText(if (busy) "Syncing…" else syncedText(account.syncedAt), small = true)
        Problem(state)
        SecondButton("Sync now", { if (!busy) vm.syncNow() })
        SecondButton("Sign out", { if (!busy) vm.countUnsent { leaving = it } })
        TextButton(
            { if (!busy) deleting = true },
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
        ) { Text("Delete account and cloud data") }
    }
    leaving?.let { unsent ->
        SignOutDialog(unsent, { leaving = null }) { removeDecks ->
            leaving = null
            vm.signOut(activity, removeDecks)
        }
    }
    if (state.status.choosing) OtherDecksDialog { vm.choose(activity, it) }
    if (deleting) {
        ConfirmDialog(
            "Delete your account?",
            "This deletes your account and everything saved online, and can't be undone. The decks and AI keys on this device stay.",
            "Delete account",
            {
                deleting = false
                vm.deleteAccount(activity)
            },
            { deleting = false },
        )
    }
}

@Composable
private fun Problem(state: AccountState) {
    if (!state.status.busy) StatusLine(state.status.problem, isError = true)
}

private fun syncedText(time: Long?): String {
    if (time == null) return "Not synced yet"
    val now = System.currentTimeMillis()
    if (now - time < DateUtils.MINUTE_IN_MILLIS) return "Last synced just now"
    return "Last synced ${DateUtils.getRelativeTimeSpanString(time, now, DateUtils.MINUTE_IN_MILLIS).toString().replaceFirstChar(Char::lowercase)}"
}

@Composable
private fun OtherDecksDialog(onChoose: (removeDecks: Boolean?) -> Unit) {
    AlertDialog(
        onDismissRequest = { onChoose(null) },
        title = { Text("Whose decks and keys are these?") },
        text = {
            Text(
                "The decks and AI keys on this device were used with a different account. You can add them to this account, or remove them from this device first.",
                style = MaterialTheme.typography.bodyMedium,
            )
        },
        confirmButton = {
            Column {
                TextButton({ onChoose(false) }) { Text("Add them to this account") }
                TextButton({ onChoose(true) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text("Remove them from this device")
                }
                TextButton({ onChoose(null) }) { Text("Cancel") }
            }
        },
    )
}

@Composable
private fun SignOutDialog(unsent: Int, onDismiss: () -> Unit, onSignOut: (removeDecks: Boolean) -> Unit) {
    val warning = if (unsent == 0) "" else "${plural(unsent, "change")} on this device ${if (unsent == 1) "isn't" else "aren't"} online yet. " +
        "If you remove the copy here, ${if (unsent == 1) "it is" else "they are"} lost.\n\n"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sign out?") },
        text = {
            Text(warning + "Your decks and AI keys stay in your account. Do you want to keep a copy on this device too? Choose remove if someone else will use it.", style = MaterialTheme.typography.bodyMedium)
        },
        confirmButton = {
            Column {
                TextButton({ onSignOut(false) }) { Text("Sign out, keep a copy here") }
                TextButton({ onSignOut(true) }, colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text("Sign out, remove them here")
                }
                TextButton(onDismiss) { Text("Cancel") }
            }
        },
    )
}
