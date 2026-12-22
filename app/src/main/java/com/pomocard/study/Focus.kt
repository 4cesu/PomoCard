package com.pomocard.study

enum class Phase { Focus, Break }

const val ROUNDS_BEFORE_LONG_BREAK = 4
private const val MINUTE_MS = 60_000L
private const val ABANDONED_MS = 30 * MINUTE_MS

/** Round lengths in minutes. */
data class TimerLengths(val focus: Int = 25, val rest: Int = 5, val longRest: Int = 15)

/**
 * One focus round or break. It stores the moment it ends rather than counting down, so it stays
 * right while the screen is off or the app is closed.
 */
data class Focus(
    val phase: Phase,
    val round: Int,
    val lengthMs: Long,
    val startedAt: Long,
    /** Null while paused. */
    val endsAt: Long?,
    val pausedLeft: Long = 0,
    /** Cards answered in this round, kept during the break for its summary. */
    val cards: Int = 0,
    val remembered: Int = 0,
) {
    val paused get() = endsAt == null

    /** Ended so long ago that the user clearly left without finishing the session. */
    fun abandoned(now: Long) = endsAt != null && now - endsAt > ABANDONED_MS

    fun left(now: Long): Long = (endsAt?.minus(now) ?: pausedLeft).coerceIn(0, lengthMs)

    fun toggled(now: Long) =
        if (paused) copy(endsAt = now + pausedLeft) else copy(endsAt = null, pausedLeft = left(now))

    fun answered(knewIt: Boolean) = copy(cards = cards + 1, remembered = remembered + if (knewIt) 1 else 0)

    fun rest(lengths: TimerLengths, now: Long): Focus {
        val minutes = if (round % ROUNDS_BEFORE_LONG_BREAK == 0) lengths.longRest else lengths.rest
        return Focus(Phase.Break, round, minutes * MINUTE_MS, now, now + minutes * MINUTE_MS, 0, cards, remembered)
    }

    companion object {
        fun round(number: Int, lengths: TimerLengths, now: Long) =
            Focus(Phase.Focus, number, lengths.focus * MINUTE_MS, now, now + lengths.focus * MINUTE_MS)
    }
}

/** "15:30". Rounds up, so a round that just started shows its full length. */
fun clock(ms: Long): String {
    val seconds = (ms + 999) / 1000
    return "%d:%02d".format(seconds / 60, seconds % 60)
}
