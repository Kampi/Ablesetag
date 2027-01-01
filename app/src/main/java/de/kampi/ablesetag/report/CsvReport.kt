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

package de.kampi.ablesetag.report

import de.kampi.ablesetag.R
import de.kampi.ablesetag.Texts
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.domain.Consumption
import de.kampi.ablesetag.domain.SCALE
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** All readings as a table for spreadsheets: semicolons and decimal commas, as Excel expects them in German. */
class CsvReport(
    private val meters: List<Meter>,
    private val readings: List<Reading>,
    private val texts: Texts,
    private val zone: ZoneId = ZoneId.systemDefault(),
) {
    fun csv(): String = buildString {
        append('\uFEFF') // Excel needs the byte order mark to detect UTF-8
        val columns = listOf(
            R.string.csv_meter, R.string.csv_number, R.string.csv_date, R.string.csv_time, R.string.csv_value,
            R.string.csv_unit, R.string.csv_consumption, R.string.csv_sensor, R.string.csv_note,
        )
        row(columns.map { texts.get(it) })
        for (m in meters.filter { !it.deleted }) {
            val own = readings.filter { it.meterId == m.id && !it.deleted }.sortedBy { it.time }
            val consumption = Consumption(own.map { it.point }, m.digits, zone)
            own.forEachIndexed { i, r ->
                val time = Instant.ofEpochMilli(r.time).atZone(zone)
                row(
                    listOf(
                        m.name, m.number, time.format(DATE), time.format(TIME), number(r.value, m.decimals), m.type.unit,
                        consumption.since(i)?.let { number(it, m.decimals) }.orEmpty(),
                        r.sensorValue?.let { number(it, 3) }.orEmpty(), r.note,
                    ),
                )
            }
        }
    }

    private fun number(v: Long, decimals: Int) = "%.${decimals}f".format(java.util.Locale.GERMANY, v / SCALE.toDouble())

    private fun StringBuilder.row(cells: List<String>) {
        append(cells.joinToString(";") { quote(it) }).append("\r\n")
    }

    private fun quote(s: String): String {
        // A text that starts like a formula would be executed by the spreadsheet
        val safe = if (s.firstOrNull() in setOf('=', '+', '@')) "'$s" else s
        return if (safe.any { it in ";\"\r\n" }) "\"" + safe.replace("\"", "\"\"") + "\"" else safe
    }

    companion object {
        private val DATE = DateTimeFormatter.ofPattern("yyyy-MM-dd")
        private val TIME = DateTimeFormatter.ofPattern("HH:mm")
    }
}
