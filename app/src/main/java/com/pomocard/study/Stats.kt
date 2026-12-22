package com.pomocard.study

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class ReviewPoint(val reviewedAt: Long, val rating: Rating)

data class DayCount(val day: LocalDate, val count: Int)

/** Days studied in a row. Today only adds to the streak; it doesn't break it before it's over. */
fun streak(studied: Set<LocalDate>, today: LocalDate): Int {
    val last = if (today in studied) today else today.minusDays(1)
    return generateSequence(last) { it.minusDays(1) }.takeWhile { it in studied }.count()
}

/** Reviews on each of the last [days] days, oldest first, with zero for days off. */
fun perDay(reviews: List<ReviewPoint>, days: Int, today: LocalDate, zone: ZoneId): List<DayCount> {
    val counts = reviews.groupingBy { Instant.ofEpochMilli(it.reviewedAt).atZone(zone).toLocalDate() }.eachCount()
    return List(days) { today.minusDays((days - 1 - it).toLong()) }.map { DayCount(it, counts[it] ?: 0) }
}

/** Percent of answers the user remembered, or null without any. */
fun remembered(reviews: List<ReviewPoint>): Int? =
    if (reviews.isEmpty()) null else reviews.count { it.rating != Rating.Again } * 100 / reviews.size
