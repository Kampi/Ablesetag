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

import androidx.annotation.StringRes
import de.kampi.ablesetag.R
import java.time.DayOfWeek
import java.time.LocalTime

/** What a meter counts. [deviceClass] is the device class of Home Assistant. */
enum class MeterType(@StringRes val label: Int, val unit: String, val deviceClass: String) {
    ELECTRICITY(R.string.meter_electricity, "kWh", "energy"),
    FEED_IN(R.string.meter_feed_in, "kWh", "energy"),
    GAS(R.string.meter_gas, "m³", "gas"),
    WATER(R.string.meter_water, "m³", "water"),
}

enum class ReadingSource { PHOTO, MANUAL }

/** Meter readings are stored in thousandths of the unit, so no rounding errors add up. */
const val SCALE = 1000L

enum class ReminderInterval(@StringRes val label: Int) {
    OFF(R.string.reminder_off), WEEKLY(R.string.reminder_weekly), MONTHLY(R.string.reminder_monthly)
}

/** When the app asks for a new reading. [dayOfMonth] 31 means the last day of the month. */
data class ReminderSettings(
    val interval: ReminderInterval = ReminderInterval.MONTHLY,
    val dayOfWeek: DayOfWeek = DayOfWeek.SUNDAY,
    val dayOfMonth: Int = 1,
    val time: LocalTime = LocalTime.of(18, 0),
)
