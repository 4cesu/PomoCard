package com.pomocard.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import com.pomocard.data.ApiKey
import com.pomocard.data.KeyStatus
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import kotlinx.coroutines.delay

private const val CLOCK_TICK_MS = 5_000L

@Composable
fun KeysScreen(keys: List<ApiKey>, onReorder: (List<ApiKey>) -> Unit, onOpen: (String) -> Unit, onAdd: () -> Unit, onBack: () -> Unit) {
    FormPage {
        ScreenTitle("AI keys", onBack = onBack)
        SoftText(
            if (keys.isEmpty()) {
                "An API key lets Pomocard ask an AI to write cards for you. You get one from the AI service's website. " +
                    "Add more than one and the next key takes over when the first runs out."
            } else {
                "Pomocard uses the first ready key. When it runs out, the next one takes over." +
                    if (keys.size > 1) " Drag to change the order." else ""
            },
        )
        KeyList(keys, onReorder, onOpen)
        SoftText("Keys are locked away on this device. If you sign in, they're saved in your account too, so you don't have to add them again on a new device.", Modifier.padding(top = 20.dp, bottom = 14.dp), small = true)
        MainButton("Add a key", onAdd)
    }
}

@Composable
private fun KeyList(keys: List<ApiKey>, onReorder: (List<ApiKey>) -> Unit, onOpen: (String) -> Unit) {
    val now by produceState(System.currentTimeMillis()) {
        while (true) {
            delay(CLOCK_TICK_MS)
            value = System.currentTimeMillis()
        }
    }
    // The order on screen follows the finger; it is saved when the finger lifts.
    var order by remember(keys) { mutableStateOf(keys) }
    var dragged by remember { mutableStateOf<String?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    var rowHeight by remember { mutableIntStateOf(1) }
    val save by rememberUpdatedState(onReorder)
    val inUse = order.firstOrNull { it.isReady(now) }?.id

    fun move(id: String, by: Int): Boolean {
        val from = order.indexOfFirst { it.id == id }
        val to = from + by
        if (from < 0 || to !in order.indices) return false
        order = order.toMutableList().apply { add(to, removeAt(from)) }
        return true
    }

    Column(Modifier.padding(top = 8.dp)) {
        order.forEach { item ->
            key(item.id) {
                val lifted = dragged == item.id
                KeyRow(
                    item,
                    status = statusText(item, now, item.id == inUse),
                    good = item.isReady(now),
                    modifier = Modifier
                        .onSizeChanged { rowHeight = it.height }
                        .zIndex(if (lifted) 1f else 0f)
                        .graphicsLayer { translationY = if (lifted) offset else 0f }
                        .clickable(onClickLabel = "Edit key") { onOpen(item.id) }
                        .semantics {
                            if (order.size > 1) {
                                customActions = listOf("Move up" to -1, "Move down" to 1).map { (label, by) ->
                                    CustomAccessibilityAction(label) { move(item.id, by).also { if (it) save(order) } }
                                }
                            }
                        },
                    handle = if (order.size < 2) null else Modifier.draggable(
                        rememberDraggableState { delta ->
                            offset += delta
                            val step = if (offset > rowHeight / 2f) 1 else if (offset < -rowHeight / 2f) -1 else 0
                            if (step != 0 && move(item.id, step)) offset -= step * rowHeight
                        },
                        Orientation.Vertical,
                        startDragImmediately = true,
                        onDragStarted = { dragged = item.id; offset = 0f },
                        onDragStopped = { dragged = null; offset = 0f; save(order) },
                    ),
                )
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun KeyRow(item: ApiKey, status: String, good: Boolean, modifier: Modifier, handle: Modifier?) {
    val colors = MaterialTheme.colorScheme
    Row(modifier.fillMaxWidth().heightIn(min = 68.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(vertical = 12.dp)) {
            Text(item.label, style = MaterialTheme.typography.titleMedium)
            SoftText(if (item.label == item.receiver) item.model else "${item.receiver}, ${item.model}", small = true)
            Text(
                status,
                color = when {
                    !item.enabled || item.status == KeyStatus.Resting && !good -> colors.onSurfaceVariant
                    good -> colors.tertiary
                    else -> colors.error
                },
                style = MaterialTheme.typography.bodySmall,
            )
        }
        if (handle != null) {
            Box(handle.size(48.dp).semantics { contentDescription = "Drag to reorder" }, Alignment.Center) {
                Icon(Icons.Drag, null, tint = colors.onSurfaceVariant)
            }
        }
    }
}

private fun statusText(key: ApiKey, now: Long, inUse: Boolean): String = when {
    !key.enabled -> "Switched off"
    inUse -> "Ready, used first"
    key.isReady(now) -> "Ready"
    key.status == KeyStatus.Resting -> "Resting until ${clockTime(key.restingUntil ?: now)}"
    key.status == KeyStatus.OutOfCredit -> "Out of credit. Tap to test again"
    key.status == KeyStatus.PickModel -> "This model is gone. Tap to pick another"
    else -> "Not valid. Tap to fix it"
}

/** "3:40 PM", with the day added when it isn't today. */
fun clockTime(millis: Long): String {
    val at = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault())
    val time = at.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT))
    return if (at.toLocalDate() == LocalDate.now()) time else "${at.format(DateTimeFormatter.ofPattern("EEEE"))}, $time"
}
