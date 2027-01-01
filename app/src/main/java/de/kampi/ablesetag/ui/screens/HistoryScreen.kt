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

package de.kampi.ablesetag.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.EditCalendar
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.domain.YearPeriod
import de.kampi.ablesetag.ui.AppState
import de.kampi.ablesetag.ui.SectionCard
import de.kampi.ablesetag.ui.dateOf
import de.kampi.ablesetag.ui.formatDate
import de.kampi.ablesetag.ui.formatDateTime
import de.kampi.ablesetag.ui.formatSigned
import de.kampi.ablesetag.ui.formatValue
import de.kampi.ablesetag.ui.monthShort
import java.time.YearMonth
import java.util.Locale

/** Consumption per month and year and all readings of a meter. */
@Composable
fun HistoryScreen(state: AppState, onOpen: (Reading) -> Unit, onPast: (Meter) -> Unit, onExport: () -> Unit) {
    var selected by rememberSaveable { mutableStateOf<String?>(null) }
    val meter = state.data.meters.firstOrNull { it.id == selected } ?: state.data.meters.firstOrNull()
    val readings = meter?.let { state.data.of(it.id) }.orEmpty()
    if (meter == null || readings.isEmpty() && state.data.meters.size == 1) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(stringResource(R.string.history_empty), textAlign = TextAlign.Center)
                if (meter != null) OutlinedButton(onClick = { onPast(meter) }) { Text(stringResource(R.string.reading_past)) }
            }
        }
        return
    }
    val consumption = state.consumption(meter)
    LazyColumn(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
        item {
            Row(Modifier.fillMaxWidth().padding(top = 16.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.tab_history), style = MaterialTheme.typography.titleLarge)
                TextButton(onClick = onExport) { Text(stringResource(R.string.history_export)) }
            }
            if (state.data.meters.size > 1) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    state.data.meters.forEach { m -> FilterChip(m.id == meter.id, { selected = m.id }, { Text(m.name) }) }
                }
            }
            val months = consumption.perMonth()
            if (months.isNotEmpty()) {
                SectionCard(stringResource(R.string.history_months, meter.type.unit), Modifier.padding(vertical = 8.dp)) { MonthChart(months) }
            }
            val years = consumption.perYear()
            if (years.isNotEmpty()) {
                SectionCard(stringResource(R.string.history_years), Modifier.padding(bottom = 8.dp)) { years.asReversed().forEach { YearRow(meter, it) } }
            }
            OutlinedButton(onClick = { onPast(meter) }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.EditCalendar, null, Modifier.padding(end = 8.dp).size(18.dp))
                Text(stringResource(R.string.reading_past))
            }
        }
        itemsIndexed(readings.asReversed(), key = { _, r -> r.id }) { i, r ->
            ReadingRow(meter, r, consumption.since(readings.lastIndex - i)) { onOpen(r) }
            HorizontalDivider()
        }
    }
}

/** Consumption from one year to the next and the difference to the year before. */
@Composable
private fun YearRow(m: Meter, p: YearPeriod) {
    val small = MaterialTheme.typography.bodySmall
    val grey = MaterialTheme.colorScheme.onSurfaceVariant
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text(formatDate(dateOf(p.from)) + " – " + formatDate(dateOf(p.to)), style = MaterialTheme.typography.bodyMedium)
            Text(formatValue(p.used, m.decimals) + " " + m.type.unit, style = MaterialTheme.typography.titleMedium)
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(stringResource(R.string.history_days, p.days), style = small, color = grey)
            val before = p.change?.let { p.used - it } ?: 0
            if (p.change != null && before > 0) {
                val percent = "%+.1f %%".format(Locale.getDefault(), p.change * 100.0 / before).replace('-', '−')
                Text(stringResource(R.string.history_change, formatSigned(p.change, m.decimals) + " " + m.type.unit, percent), style = small, color = grey)
            }
        }
    }
}

@Composable
private fun ReadingRow(m: Meter, r: Reading, since: Long?, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(formatValue(r.value, m.decimals) + " " + m.type.unit, style = MaterialTheme.typography.titleMedium)
            Text(
                formatDateTime(r.time) + if (r.note.isEmpty()) "" else " · " + r.note,
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (r.hasPhoto) Icon(Icons.Filled.PhotoCamera, stringResource(R.string.reading_photo), Modifier.padding(end = 12.dp).size(18.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        if (since != null) Text("+" + formatValue(since, m.decimals))
    }
}

/** Bars of the last twelve months with their values. */
@Composable
private fun MonthChart(months: Map<YearMonth, Double>) {
    val last = months.entries.toList().takeLast(12)
    val max = last.maxOf { it.value }.coerceAtLeast(1.0)
    val color = MaterialTheme.colorScheme.primary
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        last.forEach { (month, value) ->
            Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(formatValue(value, 0), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
                Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                    val h = (size.height * (value / max)).toFloat().coerceAtLeast(2f)
                    val w = minOf(size.width, 36.dp.toPx())
                    drawRoundRect(color, Offset((size.width - w) / 2, size.height - h), Size(w, h), CornerRadius(3.dp.toPx()))
                }
                Text(monthShort(month), style = MaterialTheme.typography.labelSmall, maxLines = 1, softWrap = false)
            }
        }
    }
}
