package com.pomocard

import com.pomocard.study.Fsrs
import com.pomocard.study.Memory
import com.pomocard.study.Rating
import com.pomocard.study.Wait
import org.junit.Assert.assertEquals
import org.junit.Test

class FsrsTest {
    /** fsrs-reference.csv was produced by the official Python package, fsrs 6.3.4, without fuzzing. */
    @Test
    fun `matches the official scheduler on 720 reviews`() {
        val rows = javaClass.getResource("/fsrs-reference.csv")!!.readText().trim().lines().drop(1).map { it.split(",") }
        assertEquals(720, rows.size)
        rows.groupBy { it[0] }.values.forEach { sequence ->
            sequence.fold(Memory()) { memory, row ->
                val result = Fsrs.review(memory, Rating.valueOf(row[1]), row[2].toInt())
                val seconds = when (val wait = result.wait) {
                    is Wait.Seconds -> wait.value
                    is Wait.Days -> wait.value * 86_400L
                }
                val at = row.joinToString()
                assertEquals(at, row[3], result.memory.state.name)
                assertEquals(at, row[4].toInt(), result.memory.step)
                assertEquals(at, row[5].toDouble(), result.memory.stability, 1e-6 * row[5].toDouble())
                assertEquals(at, row[6].toDouble(), result.memory.difficulty, 1e-9)
                assertEquals(at, row[7].toLong(), seconds)
                result.memory
            }
        }
    }
}
