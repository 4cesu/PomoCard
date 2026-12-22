package com.pomocard.study

import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.round

enum class Rating { Again, Hard, Good, Easy }

enum class CardState { New, Learning, Review, Relearning }

/** What the scheduler knows about one card. [step] only matters while (re)learning. */
data class Memory(
    val state: CardState = CardState.New,
    val step: Int = 0,
    val stability: Double = 0.0,
    val difficulty: Double = 0.0,
)

/** How long until the card comes back: seconds within today, or a number of whole days. */
sealed interface Wait {
    data class Seconds(val value: Long) : Wait
    data class Days(val value: Int) : Wait
}

data class Outcome(val memory: Memory, val wait: Wait)

/**
 * FSRS-6 scheduling, following the official Python version (py-fsrs, MIT) with its default
 * parameters. `FsrsTest` checks it against results produced by that version.
 */
object Fsrs {
    private const val TARGET_RETENTION = 0.9
    private const val MAX_INTERVAL_DAYS = 36_500.0
    private const val MIN_STABILITY = 0.001
    private val LEARNING_STEPS = listOf(60L, 600L)
    private val RELEARNING_STEPS = listOf(600L)
    private val W = doubleArrayOf(
        0.212, 1.2931, 2.3065, 8.2956, 6.4133, 0.8334, 3.0194, 0.001, 1.8722, 0.1666, 0.796,
        1.4835, 0.0614, 0.2629, 1.6483, 0.6014, 1.8729, 0.5425, 0.0912, 0.0658, 0.1542,
    )
    private val DECAY = -W[20]
    private val FACTOR = 0.9.pow(1 / DECAY) - 1

    /** @param elapsedDays whole days since the last review; ignored for new cards. */
    fun review(memory: Memory, rating: Rating, elapsedDays: Int): Outcome {
        val updated = if (memory.state == CardState.New) {
            memory.copy(stability = W[rating.ordinal], difficulty = initialDifficulty(rating).coerceIn(1.0, 10.0))
        } else {
            memory.copy(
                stability = nextStability(memory, rating, elapsedDays).coerceAtLeast(MIN_STABILITY),
                difficulty = nextDifficulty(memory.difficulty, rating),
            )
        }
        return when (memory.state) {
            CardState.New, CardState.Learning -> step(updated, rating, CardState.Learning, LEARNING_STEPS)
            CardState.Relearning -> step(updated, rating, CardState.Relearning, RELEARNING_STEPS)
            CardState.Review ->
                if (rating == Rating.Again) step(updated, rating, CardState.Relearning, RELEARNING_STEPS)
                else graduate(updated)
        }
    }

    private fun step(memory: Memory, rating: Rating, state: CardState, steps: List<Long>): Outcome {
        fun stay(step: Int, seconds: Long) = Outcome(memory.copy(state = state, step = step), Wait.Seconds(seconds))
        val current = memory.step
        return when (rating) {
            Rating.Again -> stay(0, steps[0])
            Rating.Hard -> stay(
                current,
                when {
                    current > 0 -> steps[current]
                    steps.size == 1 -> steps[0] * 3 / 2
                    else -> (steps[0] + steps[1]) / 2
                },
            )
            Rating.Good -> if (current + 1 >= steps.size) graduate(memory) else stay(current + 1, steps[current + 1])
            Rating.Easy -> graduate(memory)
        }
    }

    private fun graduate(memory: Memory): Outcome {
        val days = round(memory.stability / FACTOR * (TARGET_RETENTION.pow(1 / DECAY) - 1))
        return Outcome(
            memory.copy(state = CardState.Review, step = 0),
            Wait.Days(days.coerceIn(1.0, MAX_INTERVAL_DAYS).toInt()),
        )
    }

    private fun initialDifficulty(rating: Rating) = W[4] - exp(W[5] * rating.ordinal) + 1

    private fun nextDifficulty(difficulty: Double, rating: Rating): Double {
        val change = -W[6] * (rating.ordinal - 2)
        val damped = difficulty + (10 - difficulty) * change / 9
        return (W[7] * initialDifficulty(Rating.Easy) + (1 - W[7]) * damped).coerceIn(1.0, 10.0)
    }

    private fun nextStability(memory: Memory, rating: Rating, elapsedDays: Int): Double {
        val s = memory.stability
        val d = memory.difficulty
        if (elapsedDays < 1) {
            val growth = exp(W[17] * (rating.ordinal - 2 + W[18])) * s.pow(-W[19])
            return s * if (rating == Rating.Again) growth else max(growth, 1.0)
        }
        val recall = (1 + FACTOR * elapsedDays / s).pow(DECAY)
        if (rating == Rating.Again) {
            val forgotten = W[11] * d.pow(-W[12]) * ((s + 1).pow(W[13]) - 1) * exp((1 - recall) * W[14])
            return min(forgotten, s / exp(W[17] * W[18]))
        }
        val adjust = when (rating) {
            Rating.Hard -> W[15]
            Rating.Easy -> W[16]
            else -> 1.0
        }
        return s * (1 + exp(W[8]) * (11 - d) * s.pow(-W[9]) * (exp((1 - recall) * W[10]) - 1) * adjust)
    }
}
