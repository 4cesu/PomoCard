package com.pomocard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import com.pomocard.data.BLANK
import com.pomocard.data.Card
import com.pomocard.data.CardDraft
import com.pomocard.data.CardType
import com.pomocard.data.MAX_WRONG_CHOICES
import kotlinx.coroutines.launch

private val DraftSaver = listSaver<CardDraft, String>(
    save = { listOf(it.type.name, it.question, it.answer) + it.wrongChoices },
    restore = { CardDraft(CardType.valueOf(it[0]), it[1], it[2], it.drop(3)) },
)

private fun Card.toDraft() =
    CardDraft(type, question, answer, List(MAX_WRONG_CHOICES) { wrongChoices.getOrElse(it) { "" } })

/** Adds cards one after another, or edits [card]. */
@Composable
fun CardEditorScreen(
    card: Card?,
    onSave: (CardDraft, onSaved: () -> Unit) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
    deleteWarning: String = "Its review history goes with it.",
) {
    val original = remember(card) { card?.toDraft() ?: CardDraft() }
    var draft by rememberSaveable(stateSaver = DraftSaver) { mutableStateOf(original) }
    var problem by rememberSaveable { mutableStateOf<String?>(null) }
    var added by rememberSaveable { mutableStateOf(0) }
    var saving by remember { mutableStateOf(false) }
    var asking by rememberSaveable { mutableStateOf<String?>(null) }
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val questionFocus = remember { FocusRequester() }
    val changed = draft != original.copy(type = if (card == null) draft.type else original.type)
    val close = { if (changed) asking = "discard" else onClose() }
    fun edit(new: CardDraft) {
        draft = new
        problem = null
    }

    BackHandler(onBack = close)
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally) {
        // Pinned, because the keyboard stays open for the next card and the form scrolls.
        if (added > 0 && !changed) {
            Message(
                "Saved. ${plural(added, "card")} added.",
                MaterialTheme.colorScheme.tertiary,
                Modifier.widthIn(max = ReadableWidth).fillMaxWidth().padding(horizontal = 22.dp, vertical = 8.dp),
            )
        }
        Box(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll), Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = ReadableWidth).padding(horizontal = 22.dp, vertical = 16.dp),
                Arrangement.spacedBy(14.dp),
            ) {
                ScreenTitle(if (card == null) "New card" else "Edit card", onBack = close) {
                    if (card != null) ActionIcon(Icons.Delete, "Delete card") { asking = "delete" }
                }
                Chips(CardType.entries, { it.label }, { it == draft.type }) { edit(draft.copy(type = it)) }
                Field(
                    draft.question,
                    { edit(draft.copy(question = it)) },
                    if (draft.type == CardType.FillBlank) "Sentence" else "Question",
                    Modifier.focusRequester(questionFocus),
                    minLines = 3,
                    help = if (draft.type == CardType.FillBlank) "Type $BLANK where the missing word goes" else null,
                )
                Field(
                    draft.answer,
                    { edit(draft.copy(answer = it)) },
                    if (draft.type == CardType.FillBlank) "Missing word" else "Answer",
                    minLines = if (draft.type == CardType.QuestionAnswer) 3 else 1,
                )
                if (draft.type == CardType.MultipleChoice) {
                    draft.wrongChoices.forEachIndexed { index, choice ->
                        Field(
                            choice,
                            { new -> edit(draft.copy(wrongChoices = draft.wrongChoices.mapIndexed { i, old -> if (i == index) new else old })) },
                            if (index == 0) "Wrong choice" else "Wrong choice (optional)",
                        )
                    }
                }
                card?.source?.let { SoftText("From your file: \u201C$it\u201D", small = true) }
                problem?.let { Message(it, MaterialTheme.colorScheme.error) }
                MainButton(
                    if (card == null) "Add card" else "Save changes",
                    enabled = !saving,
                    onClick = {
                        problem = draft.problem()
                        if (problem == null) {
                            saving = true
                            onSave(draft) {
                                saving = false
                                if (card != null) {
                                    onClose()
                                } else {
                                    added++
                                    draft = CardDraft(type = draft.type)
                                    questionFocus.requestFocus()
                                    scope.launch { scroll.animateScrollTo(0) }
                                }
                            }
                        }
                    },
                )
            }
        }
    }
    when (asking) {
        "discard" -> ConfirmDialog(
            "Leave without saving?", "What you typed on this card will be lost.", "Leave", { asking = null; onClose() }, { asking = null },
        )
        "delete" -> ConfirmDialog(
            "Delete this card?", deleteWarning, "Delete card", { asking = null; onDelete() }, { asking = null },
        )
    }
}

@Composable
private fun Message(text: String, color: Color, modifier: Modifier = Modifier) = Text(
    text,
    modifier.semantics { liveRegion = LiveRegionMode.Polite },
    color = color,
    style = MaterialTheme.typography.titleMedium,
)

@Composable
private fun Field(
    value: String,
    onChange: (String) -> Unit,
    label: String,
    modifier: Modifier = Modifier,
    minLines: Int = 1,
    help: String? = null,
) = OutlinedTextField(
    value,
    onChange,
    modifier.fillMaxWidth(),
    label = { Text(label) },
    supportingText = help?.let { { Text(it, style = MaterialTheme.typography.bodySmall) } },
    minLines = minLines,
    textStyle = MaterialTheme.typography.bodyLarge,
    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
)
