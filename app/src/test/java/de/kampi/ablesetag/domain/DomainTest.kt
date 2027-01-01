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

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId

class DomainTest {
    private val zone = ZoneId.of("Europe/Berlin")
    private fun at(y: Int, m: Int, d: Int, h: Int = 0) = LocalDateTime.of(y, m, d, h, 0).atZone(zone).toInstant().toEpochMilli()
    private fun p(time: Long, units: Double) = Point(time, (units * SCALE).toLong())

    private val created = LocalDate.of(2026, 1, 1)
    private val monthly = ReminderPlan(ReminderSettings(ReminderInterval.MONTHLY, dayOfMonth = 1, time = LocalTime.of(18, 0)))

    @Test
    fun monthlyReminder() {
        val last = LocalDate.of(2027, 1, 1)
        assertFalse(monthly.isDue(LocalDateTime.of(2027, 2, 1, 17, 59), last, created))
        assertTrue(monthly.isDue(LocalDateTime.of(2027, 2, 1, 18, 0), last, created))
        assertTrue("repeated until read", monthly.isDue(LocalDateTime.of(2027, 2, 9, 18, 0), last, created))
        assertFalse(monthly.isDue(LocalDateTime.of(2027, 2, 9, 18, 0), LocalDate.of(2027, 2, 9), created))
        assertFalse("read shortly before", monthly.isDue(LocalDateTime.of(2027, 2, 1, 18, 0), LocalDate.of(2027, 1, 29), created))
        assertFalse("new meter", monthly.isDue(LocalDateTime.of(2027, 2, 9, 18, 0), null, LocalDate.of(2027, 2, 5)))
        assertEquals(LocalDate.of(2027, 2, 1), monthly.nextDue(last))
    }

    @Test
    fun lastDayOfMonthFollowsTheMonth() {
        val plan = ReminderPlan(ReminderSettings(dayOfMonth = 31))
        assertEquals(LocalDate.of(2027, 2, 28), plan.nextDue(LocalDate.of(2027, 2, 1)))
        assertEquals(LocalDate.of(2027, 4, 30), plan.nextDue(LocalDate.of(2027, 3, 31)))
        assertEquals(LocalDate.of(2027, 2, 28), plan.lastDue(LocalDate.of(2027, 3, 30)))
    }

    @Test
    fun weeklyReminderAndNextCheck() {
        val plan = ReminderPlan(ReminderSettings(ReminderInterval.WEEKLY, dayOfWeek = DayOfWeek.SUNDAY))
        assertEquals(LocalDate.of(2027, 1, 3), plan.nextDue(LocalDate.of(2027, 1, 1)))
        assertEquals(LocalDate.of(2026, 12, 27), plan.lastDue(LocalDate.of(2027, 1, 1)))
        assertEquals(LocalDateTime.of(2027, 1, 1, 18, 0), plan.nextCheck(LocalDateTime.of(2027, 1, 1, 9, 0)))
        assertEquals(LocalDateTime.of(2027, 1, 2, 18, 0), plan.nextCheck(LocalDateTime.of(2027, 1, 1, 18, 0)))
        val off = ReminderPlan(ReminderSettings(ReminderInterval.OFF))
        assertNull(off.nextCheck(LocalDateTime.of(2027, 1, 1, 9, 0)))
        assertFalse(off.isDue(LocalDateTime.of(2027, 1, 1, 9, 0), null, created))
    }

    @Test
    fun consumptionIsSpreadOverTheMonths() {
        // 10 per day over three months; the first and last month are only partly covered
        val c = Consumption(listOf(p(at(2026, 1, 11), 100.0), p(at(2026, 3, 11), 690.0)), 5, zone)
        val months = c.perMonth()
        assertEquals(listOf(YearMonth.of(2026, 1), YearMonth.of(2026, 2), YearMonth.of(2026, 3)), months.keys.toList())
        assertEquals(210_000.0, months.getValue(YearMonth.of(2026, 1)), 1.0)
        assertEquals(280_000.0, months.getValue(YearMonth.of(2026, 2)), 1.0)
        assertEquals(10_000.0, c.perDay()!!, 1.0)
        assertEquals(590_000L, c.since(1))
        assertNull(c.since(0))
    }

    @Test
    fun consumptionFromYearToYear() {
        val first = listOf(p(at(2025, 1, 6), 41_791.0), p(at(2026, 1, 6), 45_056.0))
        val one = Consumption(first, 6, zone).perYear().single()
        assertEquals(3_265_000L, one.used)
        assertEquals(365, one.days)
        assertNull("nothing before", one.change)
        // The running year ends at the last reading
        val two = Consumption(first + p(at(2026, 7, 1), 46_600.0) + p(at(2027, 1, 1), 48_221.0), 6, zone).perYear()
        assertEquals(listOf(3_265_000L, 3_165_000L), two.map { it.used })
        // The same 360 days of the year before: 3265 / 365 * 360 = 3220.3
        assertEquals(-55_274L, two.last().change)
        // Half a year is not compared with a whole one
        assertNull(Consumption(first + p(at(2026, 7, 1), 46_600.0), 6, zone).perYear().last().change)
        // Monthly readings: 300 per month, then 290
        val monthly = (0..24).map { i -> p(at(2024 + (11 + i) / 12, (11 + i) % 12 + 1, 28), 300.0 * i - maxOf(0, i - 13) * 10) }
        val years = Consumption(monthly, 6, zone).perYear()
        assertEquals(listOf(365, 334), years.map { it.days })
        assertEquals(listOf(null, -110_000L), years.map { it.change })
        assertTrue(Consumption(listOf(p(at(2026, 1, 1), 1.0), p(at(2026, 5, 1), 2.0)), 6, zone).perYear().isEmpty())
    }

    @Test
    fun counterStartsAgainAtZero() {
        val c = Consumption(listOf(p(at(2026, 1, 1), 99_990.0), p(at(2026, 1, 11), 15.0)), 5, zone)
        assertEquals(25_000L, c.since(1))
        assertEquals(2_500.0, c.perDay()!!, 0.1)
    }

    @Test
    fun plausibility() {
        val known = listOf(p(at(2026, 1, 1), 1000.0), p(at(2026, 2, 1), 1310.0))
        val day = at(2026, 2, 11)
        assertNull(Plausibility.check(p(day, 1400.0), known, 5))
        assertEquals(Doubt.LOWER_THAN_BEFORE, Plausibility.check(p(day, 1300.0), known, 5))
        assertEquals(Doubt.UNUSUALLY_HIGH, Plausibility.check(p(day, 2400.0), known, 5))
        assertEquals(Doubt.HIGHER_THAN_AFTER, Plausibility.check(p(at(2026, 1, 15), 1400.0), known, 5))
        assertNull(Plausibility.check(p(day, 5.0), listOf(p(at(2026, 1, 1), 99_900.0)), 5))
        assertNull("nothing to compare with", Plausibility.check(p(day, 5.0), emptyList(), 5))
    }

    @Test
    fun sensorValueAtTheTimeOfThePhoto() {
        val history = listOf(Point(0, 1000), Point(300, 1300))
        assertEquals(1100L, SensorCheck.sensorAt(100, history))
        assertEquals(1300L, SensorCheck.sensorAt(900, history))
        assertNull(SensorCheck.sensorAt(-1, history))
        assertEquals("sensor was set in between", 1000L, SensorCheck.sensorAt(100, listOf(Point(0, 1000), Point(300, 10))))
    }

    @Test
    fun sensorDrift() {
        // 200 used, the sensor counted 194
        val list = listOf(Comparison(1, 1000 * SCALE, 1005 * SCALE), Comparison(2, 1200 * SCALE, 1199 * SCALE))
        assertEquals(-3.0, SensorCheck.drift(list)!!, 0.001)
        assertNull("too little consumption", SensorCheck.drift(listOf(Comparison(1, 0, 0), Comparison(2, 9 * SCALE, 8 * SCALE))))
        assertNull("sensor was replaced", SensorCheck.drift(listOf(Comparison(1, 1000 * SCALE, 0), Comparison(2, 1100 * SCALE, 1100 * SCALE))))
        assertTrue(SensorCheck.matters(-300, 1))
        assertFalse(SensorCheck.matters(200, 1))
    }
}
