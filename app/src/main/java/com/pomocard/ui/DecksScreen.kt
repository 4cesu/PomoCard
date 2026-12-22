package com.pomocard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pomocard.data.Card
import com.pomocard.data.DeckSummary

private const val MAX_DECK_NAME = 80

/** Phones show the list or one deck; wide screens show both side by side. */
@Composable
fun DecksScreen(
    vm: LibraryViewModel,
    decks: List<DeckSummary>,
    selectedId: String?,
    layout: Layout,
    onSelect: (String?) -> Unit,
    onNewDeck: () -> Unit,
    onStudy: (String) -> Unit,
    onCram: (String) -> Unit,
    onAddCard: (String) -> Unit,
    onEditCard: (Card) -> Unit,
) {
    val selected = decks.find { it.id == selectedId }
    val detail: @Composable (DeckSummary, Boolean) -> Unit = { deck, showBack ->
        DeckDetail(vm, deck, layout, if (showBack) ({ onSelect(null) }) else null, onStudy, onCram, onAddCard, onEditCard)
    }
    if (layout.twoPane) {
        val shown = selected ?: decks.firstOrNull()
        // Remember the first deck as chosen, so it stays open when the list order changes.
        LaunchedEffect(shown?.id) { if (selected == null && shown != null) onSelect(shown.id) }
        Row(Modifier.fillMaxSize().padding(horizontal = 24.dp), Arrangement.spacedBy(32.dp)) {
            Box(Modifier.weight(2f)) { DeckList(decks, shown?.id, onSelect, onNewDeck) }
            Box(Modifier.weight(3f)) { if (shown != null) key(shown.id) { detail(shown, false) } }
        }
    } else {
        BackHandler(enabled = selected != null) { onSelect(null) }
        Box(Modifier.fillMaxSize().padding(horizontal = 22.dp), Alignment.TopCenter) {
            Box(Modifier.widthIn(max = ReadableWidth)) {
                if (selected != null) detail(selected, true) else DeckList(decks, null, onSelect, onNewDeck)
            }
        }
    }
}

@Composable
private fun DeckList(decks: List<DeckSummary>, shownId: String?, onSelect: (String) -> Unit, onNewDeck: () -> Unit) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp)) {
        item { ScreenTitle("Decks") { ActionIcon(Icons.Add, "New deck", onNewDeck) } }
        if (decks.isEmpty()) {
            item {
                Text(
                    "A deck holds the cards for one subject.",
                    Modifier.padding(bottom = 20.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                MainButton("Make a deck", onNewDeck)
            }
        }
        items(decks, key = { it.id }) { deck ->
            val color = if (deck.id == shownId) MaterialTheme.colorScheme.primaryContainer else Color.Transparent
            DeckRow(
                deck,
                Modifier
                    .background(color, RoundedCornerShape(16.dp))
                    .then(
                        if (shownId == null) {
                            Modifier.clickable { onSelect(deck.id) }
                        } else {
                            Modifier.selectable(selected = deck.id == shownId) { onSelect(deck.id) }
                        },
                    )
                    .padding(horizontal = if (shownId != null) 14.dp else 0.dp),
            )
            if (shownId == null) HorizontalDivider()
        }
    }
}

@Composable
private fun DeckDetail(
    vm: LibraryViewModel,
    deck: DeckSummary,
    layout: Layout,
    onBack: (() -> Unit)?,
    onStudy: (String) -> Unit,
    onCram: (String) -> Unit,
    onAddCard: (String) -> Unit,
    onEditCard: (Card) -> Unit,
) {
    val cards by remember(deck.id) { vm.cards(deck.id) }.collectAsStateWithLifecycle(emptyList())
    var renaming by rememberSaveable(deck.id) { mutableStateOf(false) }
    var pickingExam by rememberSaveable(deck.id) { mutableStateOf(false) }
    var deleting by rememberSaveable(deck.id) { mutableStateOf(false) }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(vertical = 16.dp)) {
        item {
            ScreenTitle(deck.name, onBack = onBack) {
                ActionIcon(Icons.Edit, "Rename deck") { renaming = true }
                ActionIcon(Icons.Delete, "Delete deck") { deleting = true }
            }
            Text(
                when {
                    deck.total == 0 -> "Add your first card to start studying."
                    deck.due == 0 -> "Nothing to review right now."
                    else -> "${deck.due} of ${plural(deck.total, "card")} to review."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.padding(top = 18.dp, bottom = 14.dp), Arrangement.spacedBy(12.dp)) {
                if (deck.due > 0) {
                    MainButton("Study this deck", { onStudy(deck.id) })
                    SecondButton("Add a card", { onAddCard(deck.id) })
                } else {
                    MainButton("Add a card", { onAddCard(deck.id) })
                }
            }
            SettingRow("Exam date", examText(deck.examDay)) { pickingExam = true }
            if (deck.total > 0) {
                SettingRow("Go through every card", "Good before a test. Doesn't change when cards come back.") { onCram(deck.id) }
            }
        }
        items(cards, key = { it.id }) { card ->
            Column(Modifier.fillMaxWidth().clickable(onClickLabel = "Edit card") { onEditCard(card) }.padding(vertical = 14.dp)) {
                Text(card.question, style = MaterialTheme.typography.titleMedium, maxLines = 3, overflow = TextOverflow.Ellipsis)
                Text(
                    card.answer,
                    Modifier.padding(top = 2.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            HorizontalDivider()
        }
    }
    if (renaming) {
        DeckNameDialog("Rename deck", "Save", deck.name, { renaming = false }) {
            vm.renameDeck(deck.id, it)
            renaming = false
        }
    }
    if (pickingExam) {
        ExamDialog(deck.examDay, layout, { pickingExam = false }) { day ->
            pickingExam = false
            vm.setExamDay(deck.id, day)
        }
    }
    if (deleting) {
        ConfirmDialog(
            title = "Delete ${deck.name}?",
            text = if (deck.total == 0) "This deck is empty." else "This also deletes its ${plural(deck.total, "card")}.",
            confirm = "Delete deck",
            onConfirm = {
                deleting = false
                vm.deleteDeck(deck.id)
            },
            onDismiss = { deleting = false },
        )
    }
}

@Composable
fun DeckNameDialog(title: String, confirm: String, initial: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                name,
                { name = it.take(MAX_DECK_NAME) },
                label = { Text("Deck name") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
        },
        confirmButton = { TextButton({ onConfirm(name) }, enabled = name.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
