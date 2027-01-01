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

package de.kampi.ablesetag.ui

import de.kampi.ablesetag.domain.SCALE
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

/** German dates (18.12.2026) in German, ISO-like dates (2026-12-18) in every other language. */
private val isGerman: Boolean get() = Locale.getDefault().language == "de"
private val dateFmt get() = DateTimeFormatter.ofPattern(if (isGerman) "dd.MM.yyyy" else "yyyy-MM-dd")
private val timeFmt = DateTimeFormatter.ofPattern("HH:mm")

fun dateOf(millis: Long): LocalDate = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalDate()
fun timeOf(millis: Long): LocalTime = Instant.ofEpochMilli(millis).atZone(ZoneId.systemDefault()).toLocalTime()
fun millisAt(date: LocalDate, time: LocalTime): Long = date.atTime(time).atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()

fun formatDate(d: LocalDate): String = d.format(dateFmt)
fun formatTime(t: LocalTime): String = t.format(timeFmt)
fun formatDateTime(millis: Long): String = "${formatDate(dateOf(millis))}, ${formatTime(timeOf(millis))}"
fun monthShort(m: YearMonth): String = m.month.getDisplayName(TextStyle.SHORT_STANDALONE, Locale.getDefault()).removeSuffix(".").take(3)

/** 12345600 → "12.345,6" */
fun formatValue(scaled: Long, decimals: Int): String = "%,.${decimals}f".format(Locale.getDefault(), scaled / SCALE.toDouble())
fun formatValue(scaled: Double, decimals: Int): String = "%,.${decimals}f".format(Locale.getDefault(), scaled / SCALE)
fun formatSigned(scaled: Long, decimals: Int): String = (if (scaled > 0) "+" else "") + formatValue(scaled, decimals).replace('-', '−')

private val separator: Char get() = DecimalFormatSymbols.getInstance(Locale.getDefault()).decimalSeparator

/** Meter reading as it is typed: no thousands separators. 12345600 → "12345,6" */
fun editValue(scaled: Long, decimals: Int): String = "%.${decimals}f".format(Locale.getDefault(), scaled / SCALE.toDouble())

/** The digits of a counter with the comma: "0123456" → "012345,6" */
fun editDigits(digits: String, decimals: Int): String =
    if (decimals == 0) digits else digits.dropLast(decimals) + separator + digits.takeLast(decimals)

/**
 * Parses "12345,6", "12345.6" and "12.345,6", null when it is no number or has too many digits for
 * the meter. "41.791" is ambiguous: it means 41791 where the dot separates thousands, except for
 * meters that really show three [decimals].
 */
fun parseValue(text: String, digits: Int, decimals: Int): Long? {
    val group = DecimalFormatSymbols.getInstance(Locale.getDefault()).groupingSeparator
    val grouped = Regex("""\d{1,3}(\Q$group\E\d{3})+(\Q$separator\E\d{0,3})?""")
    val typed = text.trim()
    val onlyGroups = separator !in typed && typed.count { it == group } == 1
    val plain = if (grouped.matches(typed) && !(onlyGroups && decimals == 3)) typed.replace(group.toString(), "") else typed
    val t = plain.replace(',', '.')
    if (!Regex("""\d{1,12}(\.\d{0,3})?""").matches(t)) return null
    val whole = t.substringBefore('.').trimStart('0')
    if (whole.length > digits) return null
    return t.removeSuffix(".").toBigDecimal().movePointRight(3).toLong()
}
