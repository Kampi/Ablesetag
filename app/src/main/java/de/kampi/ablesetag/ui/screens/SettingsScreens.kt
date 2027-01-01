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

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.QrCodeScanner
import androidx.compose.material.icons.outlined.CloudSync
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.HomeAssistantConfig
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.SyncStatus
import de.kampi.ablesetag.data.WebDavConfig
import de.kampi.ablesetag.domain.ReminderInterval
import de.kampi.ablesetag.domain.ReminderSettings
import de.kampi.ablesetag.homeassistant.HaPublisher
import de.kampi.ablesetag.ui.CheckResult
import de.kampi.ablesetag.ui.ConfirmDialog
import de.kampi.ablesetag.ui.NavRow
import de.kampi.ablesetag.ui.PasswordField
import de.kampi.ablesetag.ui.SectionCard
import de.kampi.ablesetag.ui.SubScreen
import de.kampi.ablesetag.ui.SwitchRow
import de.kampi.ablesetag.ui.TimePickerDialog
import de.kampi.ablesetag.ui.WarningCard
import de.kampi.ablesetag.ui.formatDateTime
import de.kampi.ablesetag.ui.formatTime
import java.time.DayOfWeek
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SettingsScreen(
    reminder: ReminderSettings,
    onReminder: (ReminderSettings) -> Unit,
    webDav: WebDavConfig,
    homeAssistant: HomeAssistantConfig,
    openSync: () -> Unit,
    openHomeAssistant: () -> Unit,
    openAbout: () -> Unit,
) {
    var pickTime by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.tab_settings), style = MaterialTheme.typography.titleLarge)
        SectionCard(stringResource(R.string.reminder)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                ReminderInterval.entries.forEach { i ->
                    FilterChip(reminder.interval == i, { onReminder(reminder.copy(interval = i)) }, { Text(stringResource(i.label)) })
                }
            }
            when (reminder.interval) {
                ReminderInterval.OFF -> Unit
                ReminderInterval.WEEKLY -> FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    DayOfWeek.entries.forEach { d ->
                        FilterChip(
                            reminder.dayOfWeek == d, { onReminder(reminder.copy(dayOfWeek = d)) },
                            { Text(d.getDisplayName(TextStyle.SHORT, Locale.getDefault()).removeSuffix(".")) },
                        )
                    }
                }
                ReminderInterval.MONTHLY -> {
                    var day by remember(reminder.dayOfMonth) { mutableFloatStateOf(reminder.dayOfMonth.toFloat()) }
                    val n = day.roundToInt()
                    Text(if (n == 31) stringResource(R.string.reminder_last_day) else stringResource(R.string.reminder_day, n))
                    Slider(day, { day = it }, valueRange = 1f..31f, steps = 29, onValueChangeFinished = { onReminder(reminder.copy(dayOfMonth = n)) })
                }
            }
            if (reminder.interval != ReminderInterval.OFF) {
                OutlinedButton(onClick = { pickTime = true }) { Text(stringResource(R.string.reminder_time, formatTime(reminder.time))) }
                Text(stringResource(R.string.reminder_hint), style = MaterialTheme.typography.bodySmall)
            }
        }
        SectionCard {
            NavRow(Icons.Outlined.Home, stringResource(R.string.ha_title), homeAssistant.url.ifBlank { stringResource(R.string.not_set_up) }, openHomeAssistant)
            NavRow(Icons.Outlined.CloudSync, stringResource(R.string.sync_title), webDav.url.ifBlank { stringResource(R.string.not_set_up) }, openSync)
            NavRow(Icons.Outlined.Info, stringResource(R.string.about_title), stringResource(R.string.about_row), openAbout)
        }
    }
    if (pickTime) TimePickerDialog(reminder.time, { pickTime = false }) { pickTime = false; onReminder(reminder.copy(time = it)) }
}

@Composable
private fun UrlField(value: String, label: String, placeholder: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value, onChange, label = { Text(label) }, placeholder = { Text(placeholder) }, singleLine = true, modifier = Modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
    )
    if (value.trim().startsWith("http://")) {
        Text(stringResource(R.string.http_warning), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
    }
    // Explains why the buttons are disabled
    if (!validUrl(value)) Text(stringResource(R.string.url_invalid), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun StatusLine(s: SyncStatus) {
    s.time?.let { Text(stringResource(R.string.sync_last, formatDateTime(it)), style = MaterialTheme.typography.bodySmall) }
    s.error?.let { WarningCard(stringResource(R.string.sync_error, it)) }
}

/** What the last test of the connection said. */
@Composable
private fun CheckLine(busy: Boolean, r: CheckResult?) {
    when {
        r == null -> if (busy) Text(stringResource(R.string.check_running), style = MaterialTheme.typography.bodyMedium)
        r.ok -> Text("✓ " + r.text, color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodyMedium)
        else -> WarningCard(r.text)
    }
}

/** An address OkHttp accepts; without the check a typing error would only show up later. */
private fun validUrl(s: String) = s.isBlank() || Regex("https?://[^/\\s]+.*").matches(s.trim())

@Composable
fun SyncScreen(
    saved: WebDavConfig,
    status: SyncStatus,
    check: CheckResult?,
    busy: Boolean,
    onSave: (WebDavConfig, String?) -> Unit,
    onTest: (WebDavConfig, String) -> Unit,
    onSync: () -> Unit,
    onExport: (Uri) -> Unit,
    onImport: (Uri) -> Unit,
    onBack: () -> Unit,
) {
    var draft by remember(saved) { mutableStateOf(saved) }
    // The stored password is never loaded into the UI; this field only holds a NEW password.
    var password by remember(saved) { mutableStateOf("") }
    // The result only belongs to the values that were tested
    var tested by remember { mutableStateOf<Any?>(null) }
    var confirmImport by remember { mutableStateOf<Uri?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { it?.let(onExport) }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { confirmImport = it }
    val dirty = draft != saved || password.isNotEmpty()

    SubScreen(stringResource(R.string.sync_title), onBack, busy) {
        SectionCard(stringResource(R.string.sync_webdav)) {
            Text(stringResource(R.string.sync_hint), style = MaterialTheme.typography.bodySmall)
            UrlField(draft.url, stringResource(R.string.sync_url), "https://cloud.example.org/remote.php/dav/files/me/") { draft = draft.copy(url = it) }
            OutlinedTextField(draft.username, { draft = draft.copy(username = it) }, label = { Text(stringResource(R.string.sync_username)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            PasswordField(
                password, { password = it }, stringResource(if (saved.hasPassword) R.string.sync_new_password else R.string.sync_password),
                if (saved.hasPassword) "•••••••• " + stringResource(R.string.saved_secret) else null,
            )
            if (saved.hasPassword) TextButton(onClick = { onSave(saved, "") }) { Text(stringResource(R.string.sync_remove_password)) }
            OutlinedTextField(draft.folder, { draft = draft.copy(folder = it) }, label = { Text(stringResource(R.string.sync_folder)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
            SwitchRow(stringResource(R.string.sync_photos), null, draft.syncPhotos) { draft = draft.copy(syncPhotos = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onSave(draft, password.ifEmpty { null }) }, enabled = dirty && validUrl(draft.url), modifier = Modifier.weight(1f)) { Text(stringResource(R.string.save)) }
                OutlinedButton(onClick = { tested = draft to password; onTest(draft, password) }, enabled = draft.isConfigured && validUrl(draft.url) && !busy, modifier = Modifier.weight(1f)) { Text(stringResource(R.string.test)) }
            }
            if (tested == draft to password) CheckLine(busy, check)
            OutlinedButton(onClick = onSync, enabled = saved.isConfigured && !dirty && !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sync_now)) }
            StatusLine(status)
        }
        SectionCard(stringResource(R.string.backup_local)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { export.launch("zaehlerstand.json") }, Modifier.weight(1f)) { Text(stringResource(R.string.backup_export)) }
                OutlinedButton(onClick = { import.launch(arrayOf("application/json", "*/*")) }, Modifier.weight(1f)) { Text(stringResource(R.string.backup_import)) }
            }
            Text(stringResource(R.string.backup_hint), style = MaterialTheme.typography.bodySmall)
        }
    }
    confirmImport?.let { uri ->
        ConfirmDialog(
            stringResource(R.string.backup_import_title), stringResource(R.string.backup_import_text), stringResource(R.string.backup_import),
            onDismiss = { confirmImport = null },
        ) { confirmImport = null; onImport(uri) }
    }
}

@Composable
fun HomeAssistantScreen(
    saved: HomeAssistantConfig,
    status: SyncStatus,
    check: CheckResult?,
    meters: List<Meter>,
    sent: Map<String, String>?,
    busy: Boolean,
    onSave: (HomeAssistantConfig, String?) -> Unit,
    onTest: (HomeAssistantConfig, String) -> Unit,
    onSync: () -> Unit,
    onBack: () -> Unit,
) {
    var draft by remember(saved) { mutableStateOf(saved) }
    var token by remember(saved) { mutableStateOf("") }
    var scanning by remember { mutableStateOf(false) }
    var tested by remember { mutableStateOf<Any?>(null) }
    var scanned by remember(saved) { mutableStateOf(false) }
    val dirty = draft != saved || token.isNotEmpty()
    if (scanning) {
        BackHandler { scanning = false }
        TokenScanScreen(onToken = { token = it; scanned = true; scanning = false }, onBack = { scanning = false })
        return
    }
    SubScreen(stringResource(R.string.ha_title), onBack, busy) {
        SectionCard {
            Text(stringResource(R.string.ha_hint), style = MaterialTheme.typography.bodySmall)
            UrlField(draft.url, stringResource(R.string.ha_url), "https://homeassistant.local:8123") { draft = draft.copy(url = it) }
            PasswordField(
                token, { token = it; scanned = false }, stringResource(if (saved.hasToken) R.string.ha_new_token else R.string.ha_token),
                if (saved.hasToken) "•••••••• " + stringResource(R.string.saved_secret) else null,
            )
            OutlinedButton(onClick = { scanning = true }, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.QrCodeScanner, null, Modifier.padding(end = 8.dp))
                Text(stringResource(R.string.ha_scan))
            }
            if (scanned) Text(stringResource(R.string.ha_scan_done), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.bodySmall)
            if (saved.hasToken) TextButton(onClick = { onSave(saved, "") }) { Text(stringResource(R.string.ha_remove_token)) }
            Text(stringResource(R.string.ha_token_hint), style = MaterialTheme.typography.bodySmall)
            SwitchRow(stringResource(R.string.ha_publish), stringResource(R.string.ha_publish_hint), draft.publish) { draft = draft.copy(publish = it) }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = { onSave(draft, token.ifEmpty { null }) }, enabled = dirty && validUrl(draft.url), modifier = Modifier.weight(1f)) { Text(stringResource(R.string.save)) }
                OutlinedButton(
                    onClick = { tested = draft to token; onTest(draft, token) }, enabled = draft.url.isNotBlank() && validUrl(draft.url) && (saved.hasToken || token.isNotEmpty()) && !busy,
                    modifier = Modifier.weight(1f),
                ) { Text(stringResource(R.string.test)) }
            }
            if (tested == draft to token) CheckLine(busy, check)
            OutlinedButton(onClick = onSync, enabled = saved.isConfigured && !dirty && !busy, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.sync_now)) }
            StatusLine(status)
        }
        if (saved.isConfigured) SectionCard(stringResource(R.string.ha_devices)) {
            Text(stringResource(if (saved.publish) R.string.ha_devices_hint else R.string.ha_devices_off), style = MaterialTheme.typography.bodySmall)
            if (saved.publish) meters.forEach { m ->
                Column {
                    Text(m.name, style = MaterialTheme.typography.titleSmall)
                    val entity = sent?.get(HaPublisher.id(m))
                    Text(
                        entity ?: stringResource(if (sent == null) R.string.ha_device_unknown else R.string.ha_device_missing),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        SectionCard(stringResource(R.string.ha_sensor_title)) { Text(stringResource(R.string.ha_sensor_text)) }
    }
}
