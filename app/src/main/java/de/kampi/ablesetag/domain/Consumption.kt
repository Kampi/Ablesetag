/*
 * Ablesetag – Zähler ablesen & protokollieren
 * Copyright (C) 2027 Daniel Kampert
 *
 * This program is free software: you can redistribute it and/or modify it under the terms of
 * the GNU General Public License as published by the Free Software Foundation, either
 * version 3 of the License, or (at your option) any later version. See LICENSE for details.
 *
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package de.kampi.ablesetag.domain

import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/** A meter reading without anything that only matters for storing it. [value] is scaled by [SCALE]. */
data class Point(val time: Long, val value: Long)

/**
 * Consumption from the first reading of a year to the first one of the next year, or to the last
 * reading for the running year. [change] is the difference to the same period one year before, null
 * without readings from that time.
 */
data class YearPeriod(val from: Long, val to: Long, val used: Long, val days: Int, val change: Long?)

/** Calculates the consumption between the readings of one meter with [digits] digits before the comma. */
class Consumption(points: List<Point>, private val digits: Int, private val zone: ZoneId = ZoneId.systemDefault()) {

    private val sorted = points.sortedBy { it.time }

    /**
     * Readings on one rising line: when a wheel counter passes 99999 it starts again at zero, so the
     * full range is added from there on.
     */
    private val rising: List<Point> = buildList {
        val range = pow10(digits) * SCALE
        var offset = 0L
        sorted.forEachIndexed { i, p ->
            val before = sorted.getOrNull(i - 1)
            if (before != null && isRollover(before.value, p.value, digits)) offset += range
            add(Point(p.time, p.value + offset))
        }
    }

    /** Consumption from the reading before [index] (sorted by time) to this one, null for the first one. */
    fun since(index: Int): Long? = if (index < 1) null else rising[index].value - rising[index - 1].value

    /** Average per day over the last [days] days that are covered by readings, scaled by [SCALE]. */
    fun perDay(days: Int = 365): Double? {
        val last = rising.lastOrNull() ?: return null
        val from = last.time - days * DAY
        val first = rising.firstOrNull { it.time >= from } ?: return null
        // With rare readings the one before the limit is better than a very short period
        val start = if (last.time - first.time < 7 * DAY) rising.lastOrNull { last.time - it.time >= 7 * DAY } ?: first else first
        if (last.time - start.time < DAY / 2) return null
        return (last.value - start.value) * DAY.toDouble() / (last.time - start.time)
    }

    /** Reading at [time], interpolated between the readings, null outside of them. */
    fun valueAt(time: Long): Double? {
        val i = rising.indexOfFirst { it.time >= time }
        if (i < 0) return null
        val b = rising[i]
        if (b.time == time) return b.value.toDouble()
        val a = rising.getOrNull(i - 1) ?: return null
        return a.value + (b.value - a.value) * (time - a.time).toDouble() / (b.time - a.time)
    }

    /**
     * Consumption per calendar month, scaled by [SCALE]. Between two readings the consumption is
     * spread evenly. The first and the last month only contain the days covered by readings.
     */
    fun perMonth(): Map<YearMonth, Double> {
        if (rising.size < 2) return emptyMap()
        val start = rising.first().time
        val end = rising.last().time
        val result = LinkedHashMap<YearMonth, Double>()
        var month = YearMonth.from(Instant.ofEpochMilli(start).atZone(zone))
        val lastMonth = YearMonth.from(Instant.ofEpochMilli(end).atZone(zone))
        while (month <= lastMonth) {
            val from = maxOf(start, startOf(month))
            val to = minOf(end, startOf(month.plusMonths(1)))
            if (to > from) result[month] = valueAt(to)!! - valueAt(from)!!
            month = month.plusMonths(1)
        }
        return result
    }

    /** Periods from year to year, oldest first. They start and end with real readings. */
    fun perYear(): List<YearPeriod> {
        var marks = rising.groupBy { Instant.ofEpochMilli(it.time).atZone(zone).year }.values.map { it.first() }
        if (marks.size < 2) return emptyList()
        // The first readings at the end of a year are no year of their own
        if (marks.size > 2 && marks[1].time - marks[0].time < 60 * DAY) marks = marks.drop(1)
        if (rising.last().time > marks.last().time) marks = marks + rising.last()
        return marks.zipWithNext { a, b ->
            val used = b.value - a.value
            val before = usedBetween(yearBefore(a.time), yearBefore(b.time))
            YearPeriod(a.time, b.time, used, ((b.time - a.time).toDouble() / DAY).roundToInt(), before?.let { used - it })
        }
    }

    /** Consumption between two times, null without readings close to both of them. */
    private fun usedBetween(from: Long, to: Long): Long? {
        if (listOf(from, to).any { t -> rising.none { abs(it.time - t) <= NEAR } }) return null
        val start = valueAt(from) ?: return null
        val end = valueAt(to) ?: return null
        return (end - start).roundToLong()
    }

    private fun yearBefore(time: Long): Long = Instant.ofEpochMilli(time).atZone(zone).minusYears(1).toInstant().toEpochMilli()

    private fun startOf(month: YearMonth): Long = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()

    companion object {
        const val DAY = 24 * 3600 * 1000L

        /** Between readings further apart the consumption of a part of the year would only be a guess. */
        private const val NEAR = 20 * DAY

        fun pow10(n: Int): Long {
            var r = 1L
            repeat(n) { r *= 10 }
            return r
        }

        /** True when the counter started again at zero: from the last tenth of the range to the first one. */
        fun isRollover(before: Long, after: Long, digits: Int): Boolean {
            val range = pow10(digits) * SCALE
            return before >= range / 10 * 9 && after < range / 10
        }
    }
}

enum class Doubt { LOWER_THAN_BEFORE, HIGHER_THAN_AFTER, UNUSUALLY_HIGH }

/** Checks a new reading against the known ones, so a wrong digit is noticed before it is saved. */
object Plausibility {
    fun check(candidate: Point, others: List<Point>, digits: Int): Doubt? {
        val before = others.filter { it.time < candidate.time }.maxByOrNull { it.time }
        val after = others.filter { it.time > candidate.time }.minByOrNull { it.time }
        if (before != null && candidate.value < before.value && !Consumption.isRollover(before.value, candidate.value, digits)) {
            return Doubt.LOWER_THAN_BEFORE
        }
        if (after != null && candidate.value > after.value && !Consumption.isRollover(candidate.value, after.value, digits)) {
            return Doubt.HIGHER_THAN_AFTER
        }
        if (before != null && candidate.value > before.value) {
            val limit = upperLimit(candidate.time, others, digits)
            if (limit != null && candidate.value > limit) return Doubt.UNUSUALLY_HIGH
        }
        return null
    }

    /** Highest value to expect at [time]: four times the usual consumption plus some reserve. Needs two readings. */
    fun upperLimit(time: Long, others: List<Point>, digits: Int): Long? {
        val earlier = others.filter { it.time < time }
        val before = earlier.maxByOrNull { it.time } ?: return null
        val perDay = Consumption(earlier, digits).perDay()?.takeIf { it > 0 } ?: return null
        val days = (time - before.time).toDouble() / Consumption.DAY
        return before.value + (perDay * 4 * (days + 2)).toLong()
    }
}
