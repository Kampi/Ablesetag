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

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ElectricMeter
import androidx.compose.material.icons.filled.Keyboard
import androidx.compose.material.icons.filled.PhotoCamera
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.domain.SensorCheck
import de.kampi.ablesetag.ui.AppState
import de.kampi.ablesetag.ui.LabelValue
import de.kampi.ablesetag.ui.SectionCard
import de.kampi.ablesetag.ui.formatDate
import de.kampi.ablesetag.ui.formatDateTime
import de.kampi.ablesetag.ui.formatSigned
import de.kampi.ablesetag.ui.formatValue
import java.util.Locale

/** One card per meter with the last reading and the button to read it. */
@Composable
fun OverviewScreen(state: AppState, onCapture: (Meter) -> Unit, onType: (Meter) -> Unit, onAddMeter: () -> Unit) {
    if (state.data.meters.isEmpty()) {
        Box(Modifier.fillMaxSize().padding(32.dp), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Icon(Icons.Filled.ElectricMeter, null, Modifier.size(72.dp), tint = MaterialTheme.colorScheme.primary)
                Text(stringResource(R.string.overview_empty), textAlign = TextAlign.Center)
                Button(onClick = onAddMeter) { Text(stringResource(R.string.meter_add)) }
            }
        }
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
        state.nextDue()?.let { Text(stringResource(R.string.overview_next, formatDate(it)), color = MaterialTheme.colorScheme.onSurfaceVariant) }
        state.data.meters.forEach { MeterCard(state, it, { onCapture(it) }, { onType(it) }) }
    }
}

@Composable
private fun MeterCard(state: AppState, m: Meter, onCapture: () -> Unit, onType: () -> Unit) {
    val readings = state.data.of(m.id)
    val last = readings.lastOrNull()
    val consumption = state.consumption(m)
    val unit = m.type.unit
    SectionCard {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            Text(m.name, style = MaterialTheme.typography.titleMedium)
            if (state.isDue(m)) Text(stringResource(R.string.overview_due), color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.Bold)
        }
        if (last == null) {
            Text(stringResource(R.string.overview_no_reading), color = MaterialTheme.colorScheme.onSurfaceVariant)
        } else {
            Text(formatValue(last.value, m.decimals) + " " + unit, style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Light)
            Text(stringResource(R.string.overview_read_on, formatDateTime(last.time)), color = MaterialTheme.colorScheme.onSurfaceVariant)
            consumption.since(readings.lastIndex)?.let { LabelValue(stringResource(R.string.overview_since), formatValue(it, m.decimals) + " $unit") }
            consumption.perDay()?.let {
                LabelValue(stringResource(R.string.overview_per_day), formatValue(it, 1) + " $unit")
                LabelValue(stringResource(R.string.overview_per_year), formatValue(it * 365, 0) + " $unit")
            }
        }
        SensorLines(state, m)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = onCapture, Modifier.weight(1f)) {
                Icon(Icons.Filled.PhotoCamera, null)
                Text(stringResource(R.string.overview_photo), Modifier.padding(start = 8.dp))
            }
            OutlinedButton(onClick = onType) { Icon(Icons.Filled.Keyboard, stringResource(R.string.overview_type)) }
        }
    }
}

/** Compares the sensor of Home Assistant with the meter. */
@Composable
private fun SensorLines(state: AppState, m: Meter) {
    val comparisons = state.comparisons(m)
    val last = comparisons.lastOrNull()?.takeIf { m.sensorEntity.isNotBlank() } ?: return
    val deviation = last.sensor - last.reading
    LabelValue(stringResource(R.string.sensor_deviation), formatSigned(deviation, maxOf(1, m.decimals)) + " " + m.type.unit)
    val drift = SensorCheck.drift(comparisons)
    if (drift != null) LabelValue(stringResource(R.string.sensor_drift), "%+.1f %%".format(Locale.getDefault(), drift).replace('-', '−'))
    if (SensorCheck.matters(deviation, m.decimals)) {
        Text(
            stringResource(
                when {
                    drift != null && drift <= -1 -> R.string.sensor_counts_less
                    drift != null && drift >= 1 -> R.string.sensor_counts_more
                    else -> R.string.sensor_offset
                },
            ),
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
        )
    }
}
