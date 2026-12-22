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

/** Shown once. Phase 7 adds "Continue with Google" here. */
@Composable
fun WelcomeScreen(layout: Layout, onStart: () -> Unit) {
    Box(Modifier.safeDrawingPadding()) {
        CenteredPair(
            layout,
            { Lychee(1f, Modifier.widthIn(max = if (layout.short) 180.dp else if (layout.height < 640.dp) 130.dp else 260.dp).fillMaxWidth()) },
            {
                Column(Modifier.widthIn(max = 480.dp), Arrangement.spacedBy(14.dp)) {
                    Text(
                        "Turn your notes into cards you'll remember",
                        Modifier.semantics { heading() },
                        style = MaterialTheme.typography.headlineMedium,
                    )
                    SoftText("Add a PDF, Word file or text. Study in short sessions, and see each card again just before you forget it.")
                    MainButton("Get started", onStart)
                }
            },
        )
    }
}
