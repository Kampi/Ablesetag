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

import android.graphics.Bitmap
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.kampi.ablesetag.Graph
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.MeterRepository
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.domain.Consumption
import de.kampi.ablesetag.domain.Doubt
import de.kampi.ablesetag.domain.Plausibility
import de.kampi.ablesetag.domain.Point
import de.kampi.ablesetag.domain.ReadingSource
import de.kampi.ablesetag.ocr.Photos
import de.kampi.ablesetag.ocr.PickedPhoto
import de.kampi.ablesetag.ocr.Recognition
import de.kampi.ablesetag.ui.AppState
import de.kampi.ablesetag.ui.ConfirmDialog
import de.kampi.ablesetag.ui.DatePickerDialogFor
import de.kampi.ablesetag.ui.LabelValue
import de.kampi.ablesetag.ui.SectionCard
import de.kampi.ablesetag.ui.SubScreen
import de.kampi.ablesetag.ui.TimePickerDialog
import de.kampi.ablesetag.ui.WarningCard
import de.kampi.ablesetag.ui.dateOf
import de.kampi.ablesetag.ui.editDigits
import de.kampi.ablesetag.ui.editValue
import de.kampi.ablesetag.ui.formatDate
import de.kampi.ablesetag.ui.formatSigned
import de.kampi.ablesetag.ui.formatTime
import de.kampi.ablesetag.ui.formatValue
import de.kampi.ablesetag.ui.millisAt
import de.kampi.ablesetag.ui.parseValue
import de.kampi.ablesetag.ui.timeOf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.time.LocalDate
import java.time.LocalTime

/**
 * Checks and saves a reading: a new one with a photo ([photo]), a new one typed by hand, or one
 * that is already stored ([stored]). With [past] it asks for the date first.
 */
@Composable
fun ReadingScreen(
    state: AppState,
    meter: Meter,
    stored: Reading?,
    photo: PickedPhoto?,
    onSave: (Reading, Bitmap?) -> Unit,
    onDelete: (Reading) -> Unit,
    onRetake: () -> Unit,
    onBack: () -> Unit,
    past: Boolean = false,
) {
    var text by remember(photo) { mutableStateOf(stored?.let { editValue(it.value, meter.decimals) }.orEmpty()) }
    var time by remember(photo) { mutableLongStateOf(stored?.time ?: photo?.time ?: if (past) notLater(millisAt(LocalDate.now(), LocalTime.NOON)) else System.currentTimeMillis()) }
    var note by remember { mutableStateOf(stored?.note.orEmpty()) }
    var recognized by remember(photo) { mutableStateOf<Recognition?>(null) }
    var askDelete by remember { mutableStateOf(false) }
    var pickDate by rememberSaveable { mutableStateOf(past) }
    var pickTime by remember { mutableStateOf(false) }

    val value = parseValue(text, meter.digits, meter.decimals)
    val others = remember(state, meter, stored) { state.data.of(meter.id).filter { it.id != stored?.id }.map { it.point } }
    val doubt = value?.let { Plausibility.check(Point(time, it), others, meter.digits) }
    val future = time > System.currentTimeMillis() + 60_000
    val before = others.filter { it.time < time }.maxByOrNull { it.time }

    SubScreen(
        stringResource(if (past) R.string.reading_past else if (stored == null) R.string.reading_new else R.string.reading_edit), onBack,
        actions = {
            if (stored != null) IconButton(onClick = { askDelete = true }) { Icon(Icons.Filled.Delete, stringResource(R.string.delete)) }
        },
    ) {
        if (photo != null) {
            CounterPicker(photo.bitmap, meter, expected = remember(state, time) { state.expected(meter, time) }) {
                recognized = it
                text = it?.let { r -> editDigits(r.digits, meter.decimals) }.orEmpty()
            }
        } else if (stored?.hasPhoto == true) {
            StoredPhoto(stored)
        }

        SectionCard(meter.name) {
            OutlinedTextField(
                text, { text = it },
                label = { Text(stringResource(R.string.reading_value, meter.type.unit)) },
                isError = text.isNotEmpty() && value == null,
                supportingText = {
                    val r = recognized
                    if (text.isNotEmpty() && value == null) Text(stringResource(R.string.reading_invalid, meter.digits))
                    // Shows how a typed comma or dot was understood
                    else if (photo == null && value != null && text.any { it == ',' || it == '.' }) Text("= " + formatValue(value, meter.decimals) + " " + meter.type.unit)
                    else if (r != null && r.unsure.isNotEmpty() && text == editDigits(r.digits, meter.decimals)) {
                        Text(stringResource(R.string.reading_unsure, r.unsure.joinToString(", ") { (it + 1).toString() }), color = MaterialTheme.colorScheme.error)
                    }
                },
                textStyle = MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace),
                singleLine = true, modifier = Modifier.fillMaxWidth(),
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
            )
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { pickDate = true }) { Text(formatDate(dateOf(time))) }
                OutlinedButton(onClick = { pickTime = true }) { Text(formatTime(timeOf(time))) }
            }
            OutlinedTextField(note, { note = it }, label = { Text(stringResource(R.string.reading_note)) }, modifier = Modifier.fillMaxWidth())
            if (before != null) {
                LabelValue(stringResource(R.string.reading_before), formatValue(before.value, meter.decimals) + " " + meter.type.unit)
                if (value != null && doubt != Doubt.LOWER_THAN_BEFORE) {
                    val used = Consumption(listOf(before, Point(time, value)), meter.digits).since(1)!!
                    LabelValue(stringResource(R.string.reading_since), formatValue(used, meter.decimals) + " " + meter.type.unit)
                }
            }
            if (value != null && stored?.sensorValue != null) {
                LabelValue(stringResource(R.string.sensor_value), formatValue(stored.sensorValue, 3) + " " + meter.type.unit)
                LabelValue(stringResource(R.string.sensor_deviation), formatSigned(stored.sensorValue - value, 3) + " " + meter.type.unit)
            }
        }

        if (future) WarningCard(stringResource(R.string.doubt_future))
        when (doubt) {
            Doubt.LOWER_THAN_BEFORE -> WarningCard(stringResource(R.string.doubt_lower))
            Doubt.HIGHER_THAN_AFTER -> WarningCard(stringResource(R.string.doubt_higher_than_after))
            Doubt.UNUSUALLY_HIGH -> WarningCard(stringResource(R.string.doubt_high))
            null -> Unit
        }
        Button(
            onClick = {
                val r = stored ?: Reading(
                    id = MeterRepository.newId(), meterId = meter.id, time = time, value = 0,
                    source = if (photo != null) ReadingSource.PHOTO else ReadingSource.MANUAL,
                )
                onSave(r.copy(time = time, value = value!!, note = note.trim()), photo?.bitmap)
            },
            enabled = value != null && !future, modifier = Modifier.fillMaxWidth(),
        ) { Text(stringResource(if (doubt == null) R.string.save else R.string.reading_save_anyway)) }
        if (photo != null) OutlinedButton(onClick = onRetake, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.reading_retake)) }
    }

    if (pickDate) DatePickerDialogFor(dateOf(time), { pickDate = false }) { pickDate = false; time = notLater(millisAt(it, timeOf(time)), it) }
    if (pickTime) TimePickerDialog(timeOf(time), { pickTime = false }) { pickTime = false; time = millisAt(dateOf(time), it) }
    if (askDelete && stored != null) {
        ConfirmDialog(
            stringResource(R.string.reading_delete_title), stringResource(R.string.reading_delete_text), stringResource(R.string.delete),
            onDismiss = { askDelete = false },
        ) { askDelete = false; onDelete(stored) }
    }
}

/** A time of day that is still to come today becomes the current time. Other days stay as they are. */
private fun notLater(time: Long, date: LocalDate = LocalDate.now()): Long =
    if (date == LocalDate.now()) minOf(time, System.currentTimeMillis()) else time

@Composable
private fun StoredPhoto(r: Reading) {
    val bitmap by produceState<Bitmap?>(null, r.id) { value = withContext(Dispatchers.IO) { Photos.load(Graph.meters.photoFile(r)) } }
    val b = bitmap
    if (b == null) Text(stringResource(R.string.reading_photo_elsewhere), style = MaterialTheme.typography.bodySmall)
    else androidx.compose.foundation.Image(b.asImageBitmap(), stringResource(R.string.reading_photo), Modifier.fillMaxWidth())
}
