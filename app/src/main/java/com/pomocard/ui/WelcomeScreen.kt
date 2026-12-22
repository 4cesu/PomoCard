package com.pomocard.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.activity.compose.LocalActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/** Shown once. */
@Composable
fun WelcomeScreen(layout: Layout, account: AccountViewModel, onStart: () -> Unit) {
    val status = account.state.collectAsStateWithLifecycle().value.status
    val activity = LocalActivity.current
    Box(Modifier.safeDrawingPadding()) {
        CenteredPair(
            layout,
            { Lychee(1f, Modifier.widthIn(max = if (layout.short) 180.dp else if (layout.height < 640.dp) 76.dp else 260.dp).fillMaxWidth()) },
            {
                Column(Modifier.widthIn(max = 480.dp), Arrangement.spacedBy(14.dp)) {
                    Text(
                        "Turn your notes into cards you'll remember",
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    SoftText("Add a PDF, Word file or text. Study in short sessions, and see each card again just before you forget it.")
                    if (!status.busy) StatusLine(status.problem, isError = true)
                    if (activity != null) {
                        MainButton(if (status.busy) "Getting your decks…" else "Continue with Google", { account.signIn(activity, onStart) }, enabled = !status.busy)
                    }
                    SecondButton("Use without an account", onStart)
                    SoftText("Signing in saves your decks, progress and AI keys online, so they follow you to a new device.", small = true)
                }
            },
        )
    }
}
