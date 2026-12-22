package com.pomocard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.pomocard.data.PomocardDao
import com.pomocard.study.DayCount
import com.pomocard.study.ReviewPoint
import com.pomocard.study.perDay
import com.pomocard.study.remembered
import com.pomocard.study.streak
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

private const val DAYS_REMEMBERED = 30L
private const val DAYS_FOCUS = 7L
private const val DAYS_IN_CHART = 7
private const val USUAL_CARD_MS = 20_000.0
private val ChartHeight = 150.dp

data class StatsState(val streak: Int, val reviews: List<ReviewPoint>, val focusMs: Long, val cardMs: Double, val today: LocalDate) {
    val chart = perDay(reviews, DAYS_IN_CHART, today, ZoneId.systemDefault())

    /** Rough minutes needed for [cards], from how long the user usually takes. */
    fun minutesFor(cards: Int) = (cards * cardMs / 60_000).roundToInt().coerceAtLeast(1)
}

class StatsViewModel(dao: PomocardDao) : ViewModel() {
    private val today = LocalDate.now()
    private fun daysAgo(days: Long) = today.minusDays(days - 1).atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()

    /** Null while loading. */
    val state: StateFlow<StatsState?> = combine(
        dao.observeStudyDays(), dao.observeReviews(daysAgo(DAYS_REMEMBERED)), dao.observeFocusMs(daysAgo(DAYS_FOCUS)), dao.observeCardMs(),
    ) { days, reviews, focusMs, cardMs ->
        val now = LocalDate.now()
        StatsState(streak(days.map(LocalDate::parse).toSet(), now), reviews, focusMs, cardMs ?: USUAL_CARD_MS, now)
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)
}

@Composable
fun StatsScreen(vm: StatsViewModel, layout: Layout) {
    val state = vm.state.collectAsStateWithLifecycle().value ?: return
    val title = when {
        state.streak > 0 -> "${plural(state.streak, "day")} in a row"
        state.reviews.isEmpty() -> "No reviews yet"
        else -> "Ready for a new streak"
    }
    val hint = when {
        state.reviews.isEmpty() -> "Study a few cards and your progress shows up here."
        state.streak > 0 -> "Study a little each day to keep it going."
        else -> "Study today to start one."
    }
    val chart: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            SectionTitle("Cards reviewed", Modifier.padding(bottom = 14.dp))
            WeekChart(state.chart)
        }
    }
    val numbers: @Composable (Modifier) -> Unit = { modifier ->
        Column(modifier) {
            Number("Remembered in the last 30 days", remembered(state.reviews)?.let { "$it%" } ?: "Nothing yet")
            Number("Focus time this week", focusTime(state.focusMs))
            Number("Reviews in the last 30 days", "${state.reviews.size}")
        }
    }
    Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), Alignment.TopCenter) {
        Column(Modifier.widthIn(max = if (layout.twoPane) 1000.dp else ReadableWidth).padding(horizontal = 22.dp, vertical = 16.dp)) {
            ScreenTitle(title)
            SoftText(hint, Modifier.padding(bottom = 26.dp))
            if (layout.twoPane) {
                Row(horizontalArrangement = Arrangement.spacedBy(48.dp)) {
                    chart(Modifier.weight(1f))
                    numbers(Modifier.weight(1f))
                }
            } else {
                chart(Modifier)
                numbers(Modifier.padding(top = 26.dp))
            }
        }
    }
}

private fun focusTime(ms: Long): String {
    val minutes = ms / 60_000
    return if (minutes < 60) "$minutes min" else "${minutes / 60} h ${minutes % 60} min"
}

@Composable
private fun Number(label: String, value: String) {
    Row(Modifier.fillMaxWidth().heightIn(min = 60.dp).semantics(mergeDescendants = true) {}, Arrangement.spacedBy(16.dp), Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        Text(value, style = MaterialTheme.typography.titleLarge)
    }
    HorizontalDivider()
}

/** One bar per day with its number on top, so nothing has to be read off an axis. */
@Composable
private fun WeekChart(days: List<DayCount>) {
    val most = days.maxOf { it.count }.coerceAtLeast(1)
    val colors = MaterialTheme.colorScheme
    // Large system text only leaves room for one letter per day.
    val names = if (LocalDensity.current.fontScale > 1.2f) TextStyle.NARROW else TextStyle.SHORT
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(2.dp)) {
        days.forEachIndexed { index, day ->
            val today = index == days.lastIndex
            val spoken = day.day.dayOfWeek.getDisplayName(TextStyle.FULL, Locale.getDefault())
            Column(
                Modifier.weight(1f).clearAndSetSemantics { contentDescription = "$spoken: ${plural(day.count, "card")}" },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Column(Modifier.height(ChartHeight), Arrangement.Bottom, Alignment.CenterHorizontally) {
                    Text(if (day.count > 0) "${day.count}" else "", style = MaterialTheme.typography.labelMedium, maxLines = 1)
                    Box(Modifier.weight(1f, fill = false).fillMaxHeight(day.count.toFloat() / most), Alignment.BottomCenter) {
                        Box(
                            Modifier.widthIn(max = 24.dp).fillMaxWidth().fillMaxHeight()
                                .background(colors.primary, RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp)),
                        )
                    }
                }
                Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant))
                Text(
                    if (today && names == TextStyle.SHORT) "Today" else day.day.dayOfWeek.getDisplayName(names, Locale.getDefault()),
                    Modifier.padding(top = 6.dp),
                    color = if (today) colors.onSurface else colors.onSurfaceVariant,
                    fontWeight = if (today) FontWeight.SemiBold else FontWeight.Normal,
                    style = MaterialTheme.typography.labelSmall,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
    }
}
