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

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.temporal.TemporalAdjusters

/** Decides when a meter has to be read. */
class ReminderPlan(private val settings: ReminderSettings) {

    /** A reading shortly before the planned day counts, nobody has to read the meter twice. */
    private val earlyDays: Long get() = if (settings.interval == ReminderInterval.WEEKLY) 1 else 3

    /** The latest planned day on or before [date], null when the reminder is off. */
    fun lastDue(date: LocalDate): LocalDate? = when (settings.interval) {
        ReminderInterval.OFF -> null
        ReminderInterval.WEEKLY -> date.with(TemporalAdjusters.previousOrSame(settings.dayOfWeek))
        ReminderInterval.MONTHLY -> {
            val month = YearMonth.from(date)
            dayIn(month).takeIf { it <= date } ?: dayIn(month.minusMonths(1))
        }
    }

    /** The first planned day after [date]. */
    fun nextDue(date: LocalDate): LocalDate? = when (settings.interval) {
        ReminderInterval.OFF -> null
        ReminderInterval.WEEKLY -> date.with(TemporalAdjusters.next(settings.dayOfWeek))
        ReminderInterval.MONTHLY -> {
            val month = YearMonth.from(date)
            dayIn(month).takeIf { it > date } ?: dayIn(month.plusMonths(1))
        }
    }

    private fun dayIn(month: YearMonth): LocalDate = month.atDay(minOf(settings.dayOfMonth, month.lengthOfMonth()))

    /** True when the meter was not read since the last planned time. A new meter is not due until the next one. */
    fun isDue(now: LocalDateTime, lastReading: LocalDate?, createdOn: LocalDate): Boolean {
        // Before the time of day the plan of the previous day applies
        val day = if (now.toLocalTime() >= settings.time) now.toLocalDate() else now.toLocalDate().minusDays(1)
        val due = lastDue(day) ?: return false
        if (lastReading == null) return createdOn <= due
        return lastReading < due.minusDays(earlyDays)
    }

    /**
     * When to look at the meters again: today or tomorrow at the set time. The check runs every
     * day, so the reminder is repeated until the meter is read.
     */
    fun nextCheck(now: LocalDateTime): LocalDateTime? {
        if (settings.interval == ReminderInterval.OFF) return null
        val today = now.toLocalDate().atTime(settings.time)
        return if (today > now) today else today.plusDays(1)
    }
}
