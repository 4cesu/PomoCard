package com.pomocard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import com.pomocard.data.DeckSummary
import com.pomocard.study.Focus
import com.pomocard.study.Phase
import com.pomocard.study.TimerLengths
import com.pomocard.study.clock
import java.time.LocalDate

@Composable
fun HomeScreen(
    decks: List<DeckSummary>,
    stats: StatsState?,
    focus: Focus?,
    lengths: TimerLengths,
    layout: Layout,
    onStudy: () -> Unit,
    onOpenDeck: (String) -> Unit,
    onNewDeck: () -> Unit,
    onSettings: () -> Unit,
) {
    val due = decks.sumOf { it.due }
    val title = when {
        due > 0 -> "${plural(due, "card")} to review"
        decks.sumOf { it.total } > 0 -> "All caught up"
        else -> "Let's make some cards"
    }
    val hint = when {
        due > 0 && stats != null -> "About ${plural(stats.minutesFor(due), "minute")}.${streakText(stats.streak)}"
        due > 0 -> ""
        decks.sumOf { it.total } > 0 -> "Your next cards will show up here when it's time to see them again."
        decks.isEmpty() -> "Start with a deck. It holds the cards for one subject."
        else -> "Open a deck below and add your first card."
    }
    val left = rememberTimeLeft(focus)
    val lychee: @Composable (Modifier) -> Unit = { modifier ->
        when {
            due == 0 -> Lychee(1f, modifier)
            focus == null -> LycheeTimer(1f, clock(lengths.focus * 60_000L), modifier, "focus")
            else -> LycheeTimer(left.toFloat() / focus.lengthMs, clock(left), modifier, if (focus.phase == Phase.Break) "break" else "focus")
        }
    }
    val settings: @Composable () -> Unit = { ActionIcon(Icons.Settings, "Settings", onSettings) }

    if (layout.twoPane) {
        Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.spacedBy(40.dp)) {
            Column(
                Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                Arrangement.Center,
                Alignment.CenterHorizontally,
            ) {
                Column(Modifier.widthIn(max = 420.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    lychee(Modifier.widthIn(max = if (layout.short) 130.dp else 280.dp).fillMaxWidth())
                    Spacer(Modifier.height(if (layout.short) 8.dp else 24.dp))
                    StartArea(due, focus != null, decks.isEmpty(), onStudy, onNewDeck)
                }
            }
            Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()).padding(vertical = 16.dp)) {
                ScreenTitle(title) { settings() }
                Hint(hint)
                DeckRows(decks, onOpenDeck)
            }
        }
    } else {
        // Shrinks on short phones so the Start button stays on screen.
        val lycheeSize = (layout.height * 0.27f).coerceIn(120.dp, 236.dp)
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 22.dp, vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Column(Modifier.widthIn(max = ReadableWidth), horizontalAlignment = Alignment.CenterHorizontally) {
                ScreenTitle(title) { settings() }
                Hint(hint)
                lychee(Modifier.padding(vertical = 18.dp).widthIn(max = lycheeSize).fillMaxWidth())
                StartArea(due, focus != null, decks.isEmpty(), onStudy, onNewDeck)
                DeckRows(decks, onOpenDeck)
            }
        }
    }
}

private fun streakText(days: Int) = if (days > 1) " You've studied $days days in a row." else ""

@Composable
private fun Hint(text: String) = Text(
    text,
    Modifier.fillMaxWidth(),
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    style = MaterialTheme.typography.bodyMedium,
)

@Composable
private fun StartArea(due: Int, running: Boolean, noDecks: Boolean, onStudy: () -> Unit, onNewDeck: () -> Unit) {
    if (due > 0) MainButton(if (running) "Continue session" else "Start focus session", onStudy)
    if (noDecks) MainButton("Make a deck", onNewDeck)
}

@Composable
private fun DeckRows(decks: List<DeckSummary>, onOpen: (String) -> Unit) {
    if (decks.isEmpty()) return
    Column(Modifier.fillMaxWidth().padding(top = 26.dp)) {
        Text("Your decks", Modifier.semantics { heading() }, style = MaterialTheme.typography.titleLarge)
        decks.forEachIndexed { index, deck ->
            if (index > 0) HorizontalDivider()
            DeckRow(deck, Modifier.clickable { onOpen(deck.id) })
        }
    }
}

@Composable
fun DeckRow(deck: DeckSummary, modifier: Modifier = Modifier) {
    val examDays = deck.examDay?.minus(LocalDate.now().toEpochDay())
    Row(
        modifier.fillMaxWidth().heightIn(min = 68.dp).padding(vertical = 10.dp),
        Arrangement.spacedBy(14.dp),
        Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Text(deck.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                when {
                    deck.total == 0 -> "No cards yet"
                    examDays == null || examDays < 0 -> plural(deck.total, "card")
                    examDays == 0L -> "Exam today"
                    else -> "Exam in ${plural(examDays.toInt(), "day")}"
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (deck.due > 0) {
            Text(
                "${deck.due}",
                Modifier.semantics { contentDescription = "${deck.due} to review" },
                color = MaterialTheme.colorScheme.primary,
                style = MaterialTheme.typography.titleLarge,
            )
        }
    }
}
