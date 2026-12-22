package com.pomocard.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.OpenDocument
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.pomocard.ai.ANSWER_LIMIT_MINUTES
import com.pomocard.ai.Asking
import com.pomocard.ai.MAX_CARDS
import com.pomocard.data.ApiKey
import com.pomocard.data.CardType
import com.pomocard.data.DeckSummary
import com.pomocard.data.Difficulty
import com.pomocard.data.Job
import com.pomocard.data.JobStatus
import com.pomocard.extract.Material
import com.pomocard.study.clock
import kotlinx.coroutines.delay

private val FileTypes = arrayOf(
    "application/pdf", "application/vnd.openxmlformats-officedocument.wordprocessingml.document", "text/*", "application/octet-stream",
)
private const val CLOCK_TICK_MS = 500L
private const val SLOW_ANSWER_MS = 45_000L
private val Counts = listOf(10, 25, 50, null)
private const val COUNT_DIGITS = 3

/** Shows whichever step the user is at: choosing options, waiting for the AI, or checking its cards. */
@Composable
fun CreateScreen(
    vm: CreateViewModel,
    decks: List<DeckSummary>,
    layout: Layout,
    onKeys: () -> Unit,
    onEditCard: (String) -> Unit,
    onSaved: (String) -> Unit,
) {
    val current = vm.current.collectAsStateWithLifecycle().value ?: return
    val view = current.view
    when {
        view == null -> OptionsStep(vm, onKeys)
        view.job.status == JobStatus.Ready -> CheckStep(view, decks, vm, onEditCard, onSaved)
        else -> ProgressStep(view, layout, onRetry = { vm.retry(view.job) }, onKeys = onKeys, onKeepMade = { vm.keepMade(view.job) }, onDiscard = { vm.discard(view.job) })
    }
}

@Composable
private fun OptionsStep(vm: CreateViewModel, onKeys: () -> Unit) {
    val options by vm.options.collectAsStateWithLifecycle()
    val keys = vm.keys.collectAsStateWithLifecycle().value ?: return
    var pasting by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(OpenDocument()) { uri -> if (uri != null) vm.openFile(uri) }
    val pick = { picker.launch(FileTypes) }

    if (pasting) {
        PasteStep(vm, onClose = { pasting = false })
        return
    }
    FormPage {
        ScreenTitle("Make new cards")
        val material = options.material
        if (material == null) {
            SoftText("Choose a PDF, Word file or text file, and an AI turns it into cards. You check them before they're saved.")
            Column(Modifier.padding(vertical = 18.dp), Arrangement.spacedBy(12.dp)) {
                StatusLine(if (options.reading) "Reading your file…" else options.problem, isError = !options.reading)
                MainButton("Choose a file", pick, enabled = !options.reading)
                SecondButton("Paste text", { pasting = true })
            }
        } else {
            MaterialBox(material)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                TextButton(pick) { Text("Choose another file") }
                TextButton({ pasting = true }) { Text("Paste text") }
            }
            StatusLine(if (options.reading) "Reading your file…" else options.problem, isError = !options.reading)
            OptionChips(options, vm)
            SendNote(options, keys)
            if (keys.any { it.enabled }) {
                val count = options.count
                MainButton(
                    if (count == null || !options.countOk) "Make cards" else "Make ${plural(count, "card")}",
                    vm::start,
                    enabled = !options.reading && options.countOk,
                )
            } else {
                MainButton("Add an AI key", onKeys)
            }
        }
    }
}

@Composable
private fun MaterialBox(material: Material) = Surface(
    Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 6.dp),
    shape = RoundedCornerShape(20.dp),
    color = MaterialTheme.colorScheme.surfaceContainer,
) {
    Row(Modifier.padding(18.dp), Arrangement.spacedBy(14.dp), Alignment.CenterVertically) {
        Icon(Icons.File, null, Modifier.size(34.dp), MaterialTheme.colorScheme.primary)
        Column {
            Text(material.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
            SoftText(
                material.pages?.let { "${plural(it, "page")} of text found" } ?: "About ${plural(wordCount(material.text), "word")}",
                small = true,
            )
        }
    }
}

private fun wordCount(text: String) = Regex("\\S+").findAll(text).count()

@Composable
private fun OptionChips(options: CreateOptions, vm: CreateViewModel) {
    val title = Modifier.padding(top = 18.dp, bottom = 10.dp)
    SectionTitle("How many cards?", title)
    val typed = options.typed
    Chips(Counts.map { it?.toString() ?: "AI decides" } + "Custom", { it }, { it == if (typed != null) "Custom" else options.count?.toString() ?: "AI decides" }) { name ->
        vm.edit {
            when {
                name != "Custom" -> it.copy(count = name.toIntOrNull(), typed = null)
                it.typed != null -> it
                else -> it.copy(count = 0, typed = "")
            }
        }
    }
    if (typed != null) AmountField(typed, options.countOk) { text -> vm.edit { it.copy(count = text.toIntOrNull() ?: 0, typed = text) } }
    SectionTitle("Card types", title)
    Chips(CardType.entries, { it.label }, { it in options.types }) { type ->
        // At least one type always stays chosen.
        vm.edit { it.copy(types = if (type !in it.types) it.types + type else (it.types - type).ifEmpty { it.types }) }
    }
    SectionTitle("Difficulty", title)
    Chips(Difficulty.entries, { it.name }, { it == options.difficulty }) { level -> vm.edit { it.copy(difficulty = level) } }
}

@Composable
private fun AmountField(typed: String, ok: Boolean, onChange: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    val keyboard = LocalFocusManager.current
    // Opens the keyboard when Custom is tapped, but not when coming back to this screen.
    LaunchedEffect(Unit) { if (typed.isEmpty()) focus.requestFocus() }
    OutlinedTextField(
        typed,
        { text -> onChange(text.filter { it in '0'..'9' }.take(COUNT_DIGITS)) },
        Modifier.padding(top = 12.dp).widthIn(max = 320.dp).fillMaxWidth().focusRequester(focus),
        label = { Text("Number of cards") },
        supportingText = { Text("From 1 to $MAX_CARDS. A short text may give you fewer.") },
        isError = typed.isNotEmpty() && !ok,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number, imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions { keyboard.clearFocus() },
    )
}

@Composable
private fun SendNote(options: CreateOptions, keys: List<ApiKey>) {
    val names = keys.filter { it.enabled }.map { it.receiver }.distinct()
    val text = if (names.isEmpty()) {
        "You need an AI key first. Pomocard uses it to send your text to the AI service you choose."
    } else {
        val others = names.drop(1)
        (if (options.countOk) "Uses about ${plural(options.requests, "AI request")}. " else "") + "The text of this file is sent to ${names.first()}." +
            if (others.isEmpty()) "" else " If that key runs out, it's sent to ${others.joinToString(" or ")}."
    }
    SoftText(text, Modifier.padding(top = 22.dp, bottom = 12.dp), small = true)
}

@Composable
private fun PasteStep(vm: CreateViewModel, onClose: () -> Unit) {
    val text = vm.pasted
    BackHandler(onBack = onClose)
    Column(Modifier.fillMaxSize().padding(horizontal = 22.dp, vertical = 16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Column(Modifier.widthIn(max = ReadableWidth).weight(1f)) {
            ScreenTitle("Paste text", onBack = onClose)
            OutlinedTextField(
                text,
                { vm.pasted = it },
                Modifier.weight(1f).fillMaxWidth().padding(bottom = 14.dp),
                label = { Text("Your notes") },
                textStyle = MaterialTheme.typography.bodyLarge,
                keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            )
            MainButton("Use this text", { vm.usePasted(); onClose() }, enabled = text.isNotBlank())
        }
    }
}

@Composable
private fun ProgressStep(view: JobView, layout: Layout, onRetry: () -> Unit, onKeys: () -> Unit, onKeepMade: () -> Unit, onDiscard: () -> Unit) {
    val job = view.job
    val done = view.progress.done
    val total = view.progress.total.coerceAtLeast(1)
    var stopping by rememberSaveable { mutableStateOf(false) }
    // With every part tried there is nothing left to retry.
    val canRetry = job.status != JobStatus.Running && done < total
    val lychee: @Composable () -> Unit = {
        Lychee(1f - done.toFloat() / total, Modifier.widthIn(max = if (layout.short) 160.dp else if (layout.height < 640.dp) 100.dp else 230.dp).fillMaxWidth())
    }
    val words: @Composable () -> Unit = {
        Column(Modifier.widthIn(max = 480.dp), Arrangement.spacedBy(12.dp)) {
            Text(titleFor(job), style = MaterialTheme.typography.headlineMedium)
            SoftText(job.name)
            if (job.status == JobStatus.Running) WorkingStatus(view.asking)
            StatusLine("$done of ${plural(total, "part")} done, ${plural(view.cards.size, "card")} so far.", isError = false)
            if (job.status == JobStatus.Running) SoftText("You can leave the app and it keeps going.")
            job.message?.let { SoftText(it) }
            job.resumeAt?.let { SoftText("It carries on by itself at ${clockTime(it)}.") }
            Column(Modifier.padding(top = 8.dp), Arrangement.spacedBy(12.dp)) {
                if (canRetry) {
                    MainButton("Try now", onRetry)
                    SecondButton("Look at my AI keys", onKeys)
                    if (view.cards.isNotEmpty()) SecondButton("Use the ${plural(view.cards.size, "card")} made so far", onKeepMade)
                }
                SecondButton(if (job.status == JobStatus.Failed) "Start over" else "Stop", { stopping = true })
            }
        }
    }
    CenteredPair(layout, lychee, words)
    if (stopping) {
        ConfirmDialog(
            "Stop making cards?",
            if (view.cards.isEmpty()) "Nothing has been made yet." else "The ${plural(view.cards.size, "card")} made so far will be thrown away.",
            "Stop", { stopping = false; onDiscard() }, { stopping = false },
        )
    }
}

/** Moves and counts only while an AI is really being waited for, so a stuck job can't look busy. */
@Composable
private fun WorkingStatus(asking: Asking?) {
    val waited by produceState(0L, asking) {
        while (asking != null) {
            value = (System.currentTimeMillis() - asking.since).coerceAtLeast(0)
            delay(CLOCK_TICK_MS)
        }
        value = 0
    }
    val bar = Modifier.fillMaxWidth().height(6.dp)
    if (asking == null) {
        LinearProgressIndicator({ 0f }, bar, drawStopIndicator = {})
        SoftText("Getting ready. If this doesn't change, check your internet connection.")
        return
    }
    LinearProgressIndicator(bar)
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(16.dp)) {
        SoftText(if (asking.secondTry) "${asking.label} didn't answer. Trying once more." else "${asking.label} is writing your cards.", Modifier.weight(1f))
        Text(clock(waited), style = MaterialTheme.typography.titleMedium)
    }
    if (waited > SLOW_ANSWER_MS) {
        SoftText("Still waiting for the answer. Some AI models take a few minutes. After $ANSWER_LIMIT_MINUTES minutes Pomocard stops waiting and tries again by itself.")
    }
}

private fun titleFor(job: Job) = when (job.status) {
    JobStatus.Paused -> "Waiting for an AI key"
    JobStatus.Failed -> "That didn't work"
    else -> "Making your cards"
}
