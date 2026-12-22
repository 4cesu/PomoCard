package com.pomocard.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

private const val BUMPS = 24
private const val GRID = 240f
private val FRUIT = Offset(120f, 128f)

/** The lychee as a clock: [time] sits on the fruit, with an optional [label] under it. */
@Composable
fun LycheeTimer(left: Float, time: String, modifier: Modifier = Modifier, label: String? = null) {
    BoxWithConstraints(modifier.aspectRatio(1f).semantics(mergeDescendants = true) {}, Alignment.Center) {
        // Sized from the fruit, not the system text size, so it always fits inside.
        val size = with(LocalDensity.current) { (maxWidth * 0.19f).toSp() }
        Lychee(left, Modifier.fillMaxSize(), showCard = false)
        Column(Modifier.padding(top = maxWidth * 0.06f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(time, style = MaterialTheme.typography.displaySmall.copy(fontSize = size, lineHeight = size * 1.1f))
            if (label != null) Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = size * 0.4f, lineHeight = size * 0.5f)
        }
    }
}

/**
 * The app's signature: a lychee whose shell peels away as [left] goes from 1 to 0.
 * Decorative, so screens must also say the same thing in words.
 */
@Composable
fun Lychee(left: Float, modifier: Modifier = Modifier, showCard: Boolean = true) {
    val colors = MaterialTheme.colorScheme
    val shown by animateFloatAsState(left, tween(500), label = "peel")
    val leaf = remember { PathParser().parsePathString("M122 27C130 5 152 1 174 8C167 28 146 37 122 27Z").toPath() }
    val hands = remember { Path().apply { moveTo(120f, 104f); lineTo(120f, 130f); lineTo(136f, 141f) } }
    Canvas(modifier.aspectRatio(1f).clearAndSetSemantics {}) {
        scale(size.minDimension / GRID, pivot = Offset.Zero) {
            drawLine(colors.tertiary, Offset(120f, 36f), Offset(120f, 16f), 6f, StrokeCap.Round)
            drawPath(leaf, colors.tertiary)
            val shellLeft = (BUMPS * shown).roundToInt()
            repeat(BUMPS) { i ->
                val angle = (i + 0.5) * 2 * PI / BUMPS - PI / 2
                fun at(radius: Float) =
                    FRUIT + Offset((radius * cos(angle)).toFloat(), (radius * sin(angle)).toFloat())
                if (i >= BUMPS - shellLeft) {
                    drawCircle(colors.primary, 14f, at(88f))
                    drawCircle(colors.onPrimary, 3.2f, at(92f), alpha = 0.45f)
                } else {
                    drawCircle(colors.outlineVariant, 5f, at(88f))
                }
            }
            drawCircle(colors.surfaceContainer, 79f, FRUIT)
            if (!showCard) return@scale
            val corner = Offset(90f, 84f)
            val cardSize = Size(60f, 84f)
            rotate(-10f, FRUIT) { drawRoundRect(colors.primaryContainer, corner, cardSize, CornerRadius(12f)) }
            drawRoundRect(colors.primary, corner, cardSize, CornerRadius(12f))
            drawPath(hands, colors.onPrimary, style = Stroke(8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}
