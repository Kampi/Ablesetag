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

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.ElectricMeter
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.domain.MeterType
import de.kampi.ablesetag.homeassistant.HaSensor
import de.kampi.ablesetag.ui.AppState
import de.kampi.ablesetag.ui.ConfirmDialog
import de.kampi.ablesetag.ui.NavRow
import de.kampi.ablesetag.ui.SectionCard
import de.kampi.ablesetag.ui.SubScreen

@Composable
fun MetersScreen(state: AppState, onOpen: (Meter) -> Unit, onAdd: () -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.tab_meters), style = MaterialTheme.typography.titleLarge)
        if (state.data.meters.isNotEmpty()) SectionCard {
            state.data.meters.forEach { m ->
                NavRow(Icons.Filled.ElectricMeter, m.name, listOf(stringResource(m.type.label), m.number).filter { it.isNotBlank() }.joinToString(" · ")) { onOpen(m) }
            }
        }
        Button(onClick = onAdd, Modifier.fillMaxWidth()) { Text(stringResource(R.string.meter_add)) }
    }
}

/** Settings of one meter. [findSensors] is null while Home Assistant is not set up. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MeterEditScreen(
    meter: Meter,
    isNew: Boolean,
    busy: Boolean,
    findSensors: (((List<HaSensor>) -> Unit) -> Unit)?,
    onSave: (Meter) -> Unit,
    onDelete: () -> Unit,
    onBack: () -> Unit,
) {
    var m by remember(meter.id) { mutableStateOf(meter) }
    var askDelete by remember { mutableStateOf(false) }
    var sensors by remember { mutableStateOf<List<HaSensor>?>(null) }

    SubScreen(
        stringResource(if (isNew) R.string.meter_add else R.string.meter_edit), onBack, busy,
        actions = { if (!isNew) IconButton(onClick = { askDelete = true }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) } },
    ) {
        SectionCard {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MeterType.entries.forEach { t -> FilterChip(m.type == t, { m = m.copy(type = t) }, { Text(stringResource(t.label)) }) }
            }
            OutlinedTextField(m.name, { m = m.copy(name = it) }, label = { Text(stringResource(R.string.meter_name)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            OutlinedTextField(m.number, { m = m.copy(number = it) }, label = { Text(stringResource(R.string.meter_number)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
        }
        SectionCard(stringResource(R.string.meter_counter)) {
            Text(stringResource(R.string.meter_counter_hint), style = MaterialTheme.typography.bodySmall)
            Stepper(stringResource(R.string.meter_digits), m.digits, 3..9) { m = m.copy(digits = it) }
            Stepper(stringResource(R.string.meter_decimals), m.decimals, 0..3) { m = m.copy(decimals = it) }
        }
        SectionCard(stringResource(R.string.meter_sensor)) {
            Text(stringResource(R.string.meter_sensor_hint), style = MaterialTheme.typography.bodySmall)
            if (m.sensorEntity.isNotBlank()) Text(m.sensorEntity)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { findSensors?.invoke { sensors = it } }, enabled = findSensors != null && !busy) {
                    Text(stringResource(R.string.meter_sensor_choose))
                }
                if (m.sensorEntity.isNotBlank()) TextButton(onClick = { m = m.copy(sensorEntity = "") }) { Text(stringResource(R.string.meter_sensor_remove)) }
            }
            if (findSensors == null) Text(stringResource(R.string.meter_sensor_no_ha), style = MaterialTheme.typography.bodySmall)
        }
        Button(onClick = { onSave(m.copy(name = m.name.trim(), number = m.number.trim())) }, enabled = m.name.isNotBlank(), modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.save))
        }
    }

    sensors?.let { list ->
        AlertDialog(
            onDismissRequest = { sensors = null },
            title = { Text(stringResource(R.string.meter_sensor_choose)) },
            text = {
                if (list.isEmpty()) Text(stringResource(R.string.meter_sensor_none))
                else LazyColumn {
                    items(list) { s ->
                        Column(Modifier.fillMaxWidth().clickable { m = m.copy(sensorEntity = s.entityId); sensors = null }.padding(vertical = 10.dp)) {
                            Text(s.name)
                            Text("${s.value} ${s.unit} · ${s.entityId}", style = MaterialTheme.typography.bodySmall)
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = { TextButton(onClick = { sensors = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (askDelete) {
        ConfirmDialog(
            stringResource(R.string.meter_delete_title, meter.name), stringResource(R.string.meter_delete_text), stringResource(R.string.delete),
            onDismiss = { askDelete = false },
        ) { askDelete = false; onDelete() }
    }
}

@Composable
private fun Stepper(label: String, value: Int, range: IntRange, onChange: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f))
        IconButton(onClick = { onChange(value - 1) }, enabled = value > range.first) { Icon(Icons.Filled.Remove, stringResource(R.string.less)) }
        Text(value.toString(), style = MaterialTheme.typography.titleMedium)
        IconButton(onClick = { onChange(value + 1) }, enabled = value < range.last) { Icon(Icons.Filled.Add, stringResource(R.string.more)) }
    }
}
