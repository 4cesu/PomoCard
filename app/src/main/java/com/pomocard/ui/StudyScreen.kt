package com.pomocard.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.pomocard.data.CardType
import com.pomocard.data.StudyCard
import com.pomocard.study.Focus
import com.pomocard.study.Phase
import com.pomocard.study.StudyQueue
import com.pomocard.study.clock
import kotlinx.coroutines.delay

@Composable
fun StudyScreen(state: StudyState, focus: Focus?, layout: Layout, vm: StudyViewModel, onLeave: () -> Unit) {
    val onClose = { vm.end(onLeave) }
    BackHandler(onBack = onClose)
    val item = state.item
    if (item == null) {
        Finished(state.queue, layout, onClose)
        return
    }
    val left = rememberTimeLeft(focus)
    if (focus?.phase == Phase.Break) {
        BreakScreen(focus, left, layout, vm::startNextRound, onClose)
        return
    }
    val peel = if (focus == null) 1f else left.toFloat() / focus.lengthMs
    // Tall phones and tablets show the big lychee clock; elsewhere the cards need the room.
    val bigClock = !layout.short && layout.height >= 640.dp
    val lychee: @Composable () -> Unit = {
        if (bigClock) {
            Box(Modifier.fillMaxWidth(), Alignment.Center) {
                LycheeTimer(peel, clock(left), Modifier.width(if (layout.roomy) 150.dp else 124.dp))
            }
        }
    }
    val selfMarked = item.card.type == CardType.QuestionAnswer
    // A fresh scroll position for every card, so a question is never off screen.
    val scroll = key(item.card.id, item.schedule.updatedAt) { rememberScrollState() }
    val question: @Composable (Modifier) -> Unit = { modifier ->
        key(item.card.id, item.schedule.updatedAt) {
            if (selfMarked) FlashCard(item, state.revealed, layout, vm::reveal, modifier) else PlainQuestion(item, layout, modifier)
        }
    }
    val answers: @Composable () -> Unit = {
        Choices(state, layout, vm::pick)
        Actions(state, vm)
    }
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 8.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        SessionBar(state.queue, focus, left, peel, bigClock, vm::togglePause, onClose)
        if (!layout.sideBySide) lychee()
        if (layout.sideBySide) {
            Row(Modifier.weight(1f).widthIn(max = 1100.dp).padding(vertical = 8.dp), Arrangement.spacedBy(32.dp)) {
                question(Modifier.weight(3f).fillMaxHeight())
                Column(
                    Modifier.weight(2f).fillMaxHeight().verticalScroll(scroll),
                    Arrangement.spacedBy(14.dp, Alignment.CenterVertically),
                ) {
                    lychee()
                    answers()
                }
            }
        } else if (!selfMarked || layout.short) {
            Column(
                Modifier.weight(1f).widthIn(max = ReadableWidth).verticalScroll(scroll).padding(vertical = 12.dp),
                Arrangement.spacedBy(18.dp),
            ) {
                question(if (selfMarked) Modifier.fillMaxWidth().height(220.dp) else Modifier.fillMaxWidth())
                answers()
            }
        } else {
            Column(Modifier.weight(1f).widthIn(max = ReadableWidth), Arrangement.Center) {
                question(Modifier.weight(1f, fill = false).heightIn(max = 640.dp).fillMaxWidth())
                Column(Modifier.padding(top = 20.dp, bottom = 12.dp)) { answers() }
            }
        }
    }
}

/** Milliseconds left in the round, refreshed while it runs. */
@Composable
fun rememberTimeLeft(focus: Focus?): Long = produceState(focus?.left(System.currentTimeMillis()) ?: 0L, focus) {
    while (focus != null) {
        value = focus.left(System.currentTimeMillis())
        if (focus.paused || value == 0L) break
        delay(TICK_MS)
    }
}.value

private const val TICK_MS = 250L

private fun progress(queue: StudyQueue) =
    (if (queue.stillLearning > 0) "${queue.stillLearning} learning\n" else "") + "${queue.finished} of ${queue.total} done"

@Composable
private fun SessionBar(
    queue: StudyQueue,
    focus: Focus?,
    left: Long,
    peel: Float,
    bigClock: Boolean,
    onPause: () -> Unit,
    onClose: () -> Unit,
) {
    Row(Modifier.fillMaxWidth().widthIn(max = 1100.dp), Arrangement.SpaceBetween, Alignment.CenterVertically) {
        ActionIcon(Icons.Close, "End session", onClose)
        Text(
            if (focus != null && left == 0L) "Time's up. Finish this card first." else progress(queue),
            Modifier.weight(1f).padding(horizontal = 4.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            style = if (queue.stillLearning > 0) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
        )
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (!bigClock && focus != null) {
                Text(clock(left), style = MaterialTheme.typography.titleLarge)
                Lychee(peel, Modifier.padding(start = 8.dp).size(40.dp))
            }
            if (focus != null) {
                ActionIcon(if (focus.paused) Icons.Play else Icons.Pause, if (focus.paused) "Continue timer" else "Pause timer", onPause)
            }
        }
    }
}

@Composable
private fun BreakScreen(focus: Focus, left: Long, layout: Layout, onNext: () -> Unit, onFinish: () -> Unit) {
    val over = left == 0L
    CenteredPair(
        layout,
        {
            LycheeTimer(0f, clock(left), Modifier.widthIn(max = if (layout.short) 200.dp else 270.dp).fillMaxWidth(), if (over) "done" else "break")
        },
        {
            Column(Modifier.widthIn(max = 480.dp), Arrangement.spacedBy(12.dp)) {
                Text(
                    if (over) "Break's over" else "Fully peeled. Take a break.",
                    Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    style = MaterialTheme.typography.headlineMedium,
                )
                SoftText("You reviewed ${plural(focus.cards, "card")} and remembered ${focus.remembered}. Stand up, drink some water, look far away.")
                MainButton("Start next round", onNext, Modifier.padding(top = 12.dp))
                SecondButton("Finish for today", onFinish)
            }
        },
    )
}

@Composable
private fun FlashCard(item: StudyCard, revealed: Boolean, layout: Layout, onReveal: () -> Unit, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(26.dp)
    val scroll = rememberScrollState()
    var answerTop by remember { mutableIntStateOf(0) }
    // When the card is too small for both, move to the answer. Does nothing when everything fits.
    LaunchedEffect(revealed, answerTop) { if (revealed) scroll.animateScrollTo(answerTop) }
    Box(modifier.padding(horizontal = 6.dp, vertical = 14.dp)) {
        Box(Modifier.matchParentSize().rotate(-2f).background(colors.primaryContainer, shape))
        Surface(
            onClick = onReveal,
            enabled = !revealed,
            modifier = Modifier.fillMaxSize(),
            shape = shape,
            color = colors.surfaceContainer,
            border = BorderStroke(1.dp, colors.outlineVariant),
        ) {
            BoxWithConstraints {
                Column(
                    Modifier.verticalScroll(scroll).heightIn(min = maxHeight).padding(26.dp),
                    Arrangement.SpaceBetween,
                ) {
                    Column {
                        Text(item.card.question, style = questionStyle(layout))
                        if (revealed) {
                            HorizontalDivider(
                                Modifier.onPlaced { answerTop = it.positionInParent().y.toInt() }.padding(vertical = 18.dp),
                            )
                            Text(
                                item.card.answer,
                                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                                style = answerStyle(layout),
                            )
                        }
                    }
                    if (!revealed) {
                        Text(
                            "Think of the answer, then tap to check",
                            Modifier.padding(top = 20.dp),
                            color = colors.onSurfaceVariant,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}

/** Card text uses the easy-reading typeface rather than the heading one. */
@Composable
private fun questionStyle(layout: Layout) = MaterialTheme.typography.bodyLarge.copy(
    fontWeight = FontWeight.SemiBold,
    fontSize = if (layout.roomy) 32.sp else 24.sp,
    lineHeight = if (layout.roomy) 42.sp else 32.sp,
)

@Composable
private fun answerStyle(layout: Layout) = MaterialTheme.typography.bodyLarge.copy(
    fontSize = if (layout.roomy) 26.sp else 20.sp,
    lineHeight = if (layout.roomy) 37.sp else 29.sp,
)

@Composable
private fun PlainQuestion(item: StudyCard, layout: Layout, modifier: Modifier) {
    Box(modifier, Alignment.CenterStart) {
        Text(
            item.card.question,
            // Stacked layouts already scroll as a whole; a second scroller inside would crash.
            if (layout.sideBySide) Modifier.verticalScroll(rememberScrollState()) else Modifier,
            style = questionStyle(layout),
        )
    }
}

@Composable
private fun Choices(state: StudyState, layout: Layout, onPick: (String) -> Unit) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        state.choices.forEach { choice ->
            val right = state.picked != null && choice == state.item?.card?.answer
            val wrong = choice == state.picked && !right
            val accent = when {
                right -> colors.tertiary
                wrong -> colors.error
                else -> colors.outlineVariant
            }
            Surface(
                onClick = { onPick(choice) },
                enabled = state.picked == null,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(16.dp),
                color = colors.surfaceContainer,
                contentColor = colors.onSurface,
                border = BorderStroke(2.dp, accent),
            ) {
                Column(Modifier.heightIn(min = 56.dp).padding(horizontal = 18.dp, vertical = 14.dp), Arrangement.Center) {
                    Text(
                        choice,
                        style = if (layout.roomy) answerStyle(layout).copy(fontSize = 22.sp, lineHeight = 30.sp) else MaterialTheme.typography.titleMedium,
                    )
                    if (right || wrong) {
                        Row(Modifier.padding(top = 4.dp), Arrangement.spacedBy(6.dp), Alignment.CenterVertically) {
                            Icon(if (right) Icons.Check else Icons.Close, null, Modifier.size(18.dp), accent)
                            Text(
                                if (right) "Correct answer" else "Your answer",
                                color = accent,
                                style = MaterialTheme.typography.labelMedium,
                            )
                        }
                    }
                }
            }
        }
    }
}

/** The app marks picked and typed answers. Only question and answer cards need the user to say if they knew it. */
@Composable
private fun Actions(state: StudyState, vm: StudyViewModel) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val note = when {
            state.picked?.isBlank() == true -> "No problem. You'll see this card again soon."
            state.pickedWrong -> "Not quite. You'll see this card again soon."
            state.picked != null -> "Correct."
            state.item?.card?.type == CardType.MultipleChoice -> "Try to answer in your head before you look at the choices."
            else -> null
        }
        if (note != null) {
            Text(
                note,
                Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodyMedium,
            )
        }
        when {
            state.picked != null -> {
                // With a real keyboard, Enter then goes on to the next card.
                val focus = remember { FocusRequester() }
                LaunchedEffect(Unit) { focus.requestFocus() }
                MainButton("Next card", vm::next, Modifier.focusRequester(focus))
                if (state.undecided && state.picked.isNotBlank()) SecondButton("My answer was right too", vm::countAsRight)
            }
            state.typing -> TypeAnswer(state, vm::pick)
            state.revealed -> {
                MainButton("I knew it", { vm.answer(knewIt = true) })
                SecondButton("I didn't know it", { vm.answer(knewIt = false) })
            }
            state.item?.card?.type == CardType.QuestionAnswer -> MainButton("Show answer", vm::reveal)
        }
    }
}

@Composable
private fun TypeAnswer(state: StudyState, onCheck: (String) -> Unit) {
    val item = state.item ?: return
    key(item.card.id, item.schedule.updatedAt) {
        var text by rememberSaveable { mutableStateOf("") }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }
        val check = { if (text.isNotBlank()) onCheck(text) }
        OutlinedTextField(
            text,
            { text = it },
            Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text("Missing word") },
            singleLine = true,
            // Suggestions would give the answer away.
            keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions { check() },
        )
        MainButton("Check", check, enabled = text.isNotBlank())
        SecondButton("I don't know", { onCheck("") })
    }
}

@Composable
private fun Finished(queue: StudyQueue, layout: Layout, onClose: () -> Unit) {
    val lychee: @Composable () -> Unit = {
        Lychee(0f, Modifier.widthIn(max = if (layout.short) 180.dp else 250.dp).fillMaxWidth())
    }
    val words: @Composable () -> Unit = {
        Column(Modifier.widthIn(max = 480.dp), Arrangement.spacedBy(12.dp)) {
            Text(if (queue.total == 0) "Nothing to review" else "Fully peeled. Nice work.", style = MaterialTheme.typography.headlineMedium)
            Text(
                if (queue.total == 0) {
                    "These cards will be ready when it's time to see them again."
                } else if (queue.missed.isEmpty()) {
                    "You reviewed ${plural(queue.total, "card")} without a single miss."
                } else {
                    "You reviewed ${plural(queue.total, "card")}. ${queue.missed.size} needed another try, and that's how they stick."
                },
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            MainButton("Done", onClose, Modifier.padding(top = 12.dp))
        }
    }
    CenteredPair(layout, lychee, words)
}
