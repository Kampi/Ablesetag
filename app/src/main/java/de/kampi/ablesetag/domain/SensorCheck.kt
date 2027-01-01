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

import kotlin.math.abs

/** A reading of the meter next to the value its sensor in Home Assistant had at the same time. */
data class Comparison(val time: Long, val reading: Long, val sensor: Long)

/**
 * Compares a sensor that counts pulses or revolutions with the meter itself.
 * Such a sensor only knows what it has seen, so missed or additional revolutions add up. The photo
 * is the reference.
 */
object SensorCheck {

    /**
     * Value of the sensor at [time]. The sensor only reports every few minutes, so the value is
     * interpolated between the reports around it; after the last report this one counts.
     */
    fun sensorAt(time: Long, history: List<Point>): Long? {
        val before = history.filter { it.time <= time }.maxByOrNull { it.time } ?: return null
        val after = history.filter { it.time > time }.minByOrNull { it.time } ?: return before.value
        // A reset in between is no consumption
        if (after.value < before.value) return before.value
        return before.value + (after.value - before.value) * (time - before.time) / (after.time - before.time)
    }

    /** Deviations below the last digit that can be read are no error of the sensor. */
    fun matters(deviation: Long, decimals: Int): Boolean {
        val lastDigit = SCALE / Consumption.pow10(decimals.coerceIn(0, 3))
        return abs(deviation) > lastDigit * 2
    }

    /**
     * How much the sensor counts too much (+) or too little (-) in percent, over the time between
     * the last two comparisons. Needs at least 10 units of consumption to say something.
     */
    fun drift(comparisons: List<Comparison>): Double? {
        val (a, b) = comparisons.sortedBy { it.time }.takeLast(2).takeIf { it.size == 2 } ?: return null
        val used = b.reading - a.reading
        if (used < 10 * SCALE) return null
        // Far off means that the sensor was set or replaced in between
        return ((b.sensor - a.sensor - used) * 100.0 / used).takeIf { abs(it) < 50 }
    }
}
