package com.pomocard.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.staggeredgrid.LazyVerticalStaggeredGrid
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridCells
import androidx.compose.foundation.lazy.staggeredgrid.StaggeredGridItemSpan
import androidx.compose.foundation.lazy.staggeredgrid.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.pomocard.data.DeckSummary
import com.pomocard.data.MadeCard

private val CardWidth = 340.dp
private const val MAX_NAME = 80

/** The user checks the AI's cards here before any of them reach a deck. */
@Composable
fun CheckStep(view: JobView, decks: List<DeckSummary>, vm: CreateViewModel, onEditCard: (String) -> Unit, onSaved: (String) -> Unit) {
    var discarding by rememberSaveable { mutableStateOf(false) }
    var saving by rememberSaveable { mutableStateOf(false) }
    val cards = view.cards
    Column(Modifier.fillMaxSize()) {
        LazyVerticalStaggeredGrid(
            StaggeredGridCells.Adaptive(CardWidth),
            Modifier.weight(1f),
            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 16.dp),
            verticalItemSpacing = 14.dp,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(span = StaggeredGridItemSpan.FullLine) {
                Column {
                    ScreenTitle("Check your cards") { ActionIcon(Icons.Delete, "Throw these cards away") { discarding = true } }
                    SoftText(summary(view))
                }
            }
            items(cards, key = { it.id }) { card -> MadeCardBox(card, { onEditCard(card.id) }, { vm.deleteMade(card.id) }, { vm.keep(card) }) }
        }
        HorizontalDivider()
        Box(Modifier.fillMaxWidth().padding(horizontal = 22.dp, vertical = 12.dp), Alignment.Center) {
            Box(Modifier.widthIn(max = ReadableWidth)) {
                if (cards.isEmpty()) {
                    MainButton("Start over", { vm.discard(view.job) })
                } else {
                    MainButton("Save ${plural(cards.size, "card")}", { saving = true })
                }
            }
        }
    }
    if (discarding) {
        ConfirmDialog("Throw these cards away?", "None of them will be saved.", "Throw away", { discarding = false; vm.discard(view.job) }, { discarding = false })
    }
    if (saving) {
        SaveDialog(decks, view.job.name.substringBeforeLast('.'), { saving = false }) { deckId, name ->
            saving = false
            vm.saveToDeck(view.job, deckId, name, onSaved)
        }
    }
}

private fun summary(view: JobView): String {
    val flagged = view.cards.count { it.flagged }
    return listOfNotNull(
        "${view.cards.size} ready.",
        when (flagged) {
            0 -> null
            1 -> "1 needs a closer look."
            else -> "$flagged need a closer look."
        },
        view.job.dropped.takeIf { it > 0 }?.let { "${plural(it, "card")} didn't pass our checks and ${if (it == 1) "was" else "were"} left out." },
    ).joinToString(" ")
}

@Composable
private fun MadeCardBox(card: MadeCard, onEdit: () -> Unit, onDelete: () -> Unit, onKeep: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = colors.surfaceContainer,
        border = if (card.flagged) BorderStroke(2.dp, colors.error) else null,
    ) {
        Column(Modifier.padding(start = 18.dp, end = 18.dp, top = 16.dp, bottom = 6.dp)) {
            if (card.flagged) {
                Text("Check this one", color = colors.error, style = MaterialTheme.typography.titleMedium)
                SoftText("We couldn't find its source in your file, so the AI may have made it up.", Modifier.padding(bottom = 12.dp), small = true)
            }
            Text(card.question, style = MaterialTheme.typography.titleMedium)
            Text(card.answer, Modifier.padding(top = 6.dp), style = MaterialTheme.typography.bodyLarge)
            if (card.wrongChoices.isNotEmpty()) {
                SoftText("Wrong choices: ${card.wrongChoices.joinToString(", ")}", Modifier.padding(top = 6.dp), small = true)
            }
            if (!card.flagged && card.source != null) {
                SoftText("From your file: \u201C${card.source}\u201D", Modifier.padding(top = 8.dp), small = true)
            }
            Row(Modifier.padding(top = 4.dp)) {
                TextButton(onEdit) { Text("Edit") }
                TextButton(onDelete) { Text("Delete") }
                if (card.flagged) TextButton(onKeep) { Text("Keep") }
            }
        }
    }
}

/** Asks which deck gets the cards. Hands back an existing deck's id, or null and a name for a new one. */
@Composable
private fun SaveDialog(decks: List<DeckSummary>, suggested: String, onDismiss: () -> Unit, onSave: (String?, String) -> Unit) {
    var name by rememberSaveable { mutableStateOf(suggested.take(MAX_NAME)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Save to a deck") },
        text = {
            LazyColumn {
                item {
                    OutlinedTextField(
                        name,
                        { name = it.take(MAX_NAME) },
                        Modifier.fillMaxWidth().padding(bottom = 12.dp),
                        label = { Text("New deck") },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
                    )
                    if (decks.isNotEmpty()) SoftText("Or add them to a deck you have:", small = true)
                }
                items(decks, key = DeckSummary::id) { deck ->
                    Box(Modifier.fillMaxWidth().clickable { onSave(deck.id, "") }.heightIn(min = 52.dp), Alignment.CenterStart) {
                        Text(deck.name, style = MaterialTheme.typography.titleMedium)
                    }
                    HorizontalDivider()
                }
            }
        },
        confirmButton = { TextButton({ onSave(null, name) }, enabled = name.isNotBlank()) { Text("Make new deck") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
