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

import android.graphics.Bitmap
import android.net.Uri
import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import de.kampi.ablesetag.Graph
import de.kampi.ablesetag.R
import de.kampi.ablesetag.data.HomeAssistantConfig
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.MeterData
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.data.SyncStatus
import de.kampi.ablesetag.data.WebDavConfig
import de.kampi.ablesetag.domain.Comparison
import de.kampi.ablesetag.domain.Consumption
import de.kampi.ablesetag.domain.Plausibility
import de.kampi.ablesetag.domain.ReminderPlan
import de.kampi.ablesetag.domain.ReminderSettings
import de.kampi.ablesetag.homeassistant.HaPublisher
import de.kampi.ablesetag.homeassistant.HaSensor
import de.kampi.ablesetag.notify.ReminderWorker
import de.kampi.ablesetag.ocr.Photos
import de.kampi.ablesetag.ocr.PickedPhoto
import de.kampi.ablesetag.report.CsvReport
import de.kampi.ablesetag.sync.SyncFile
import de.kampi.ablesetag.sync.WebDavClient
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.time.LocalDate
import java.time.LocalDateTime
import javax.net.ssl.SSLException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Snapshot of all data plus calculations. */
class AppState(val data: MeterData, val reminder: ReminderSettings, val now: LocalDateTime) {
    private val due = ReminderWorker.dueMeters(reminder, data, now).map { it.id }.toSet()

    fun isDue(m: Meter): Boolean = m.id in due
    fun nextDue(): LocalDate? = ReminderPlan(reminder).nextDue(now.toLocalDate())
    fun meter(id: String): Meter? = data.meters.firstOrNull { it.id == id }
    fun consumption(m: Meter) = Consumption(data.of(m.id).map { it.point }, m.digits)

    fun comparisons(m: Meter): List<Comparison> = data.of(m.id).mapNotNull { r -> r.sensorValue?.let { Comparison(r.time, r.value, it) } }

    /** Values to expect on the counter of [m] at [time], in units of its last digit. Helps the recognition. */
    fun expected(m: Meter, time: Long): LongRange? {
        val points = data.of(m.id).map { it.point }
        val before = points.lastOrNull { it.time < time } ?: return null
        // Close to the end of the range the counter may start again at zero
        if (Consumption.isRollover(before.value, 0, m.digits)) return null
        val unit = 1000 / Consumption.pow10(m.decimals)
        val limit = Plausibility.upperLimit(time, points, m.digits) ?: (Long.MAX_VALUE / 2)
        return before.value / unit..limit / unit
    }
}

/** Result of the button "Test". It stays on the screen, a short message could be hidden by the keyboard. */
data class CheckResult(val ok: Boolean, val text: String)

class AppViewModel : ViewModel() {

    /** Reminders become due while the app is open. */
    private val ticker = flow {
        while (true) {
            emit(Unit)
            delay(60_000)
        }
    }

    val state: StateFlow<AppState?> = combine(Graph.meters.data, Graph.settings.reminder, ticker) { d, r, _ ->
        AppState(d, r, LocalDateTime.now())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val webDav: StateFlow<WebDavConfig> = Graph.settings.webDav.stateIn(viewModelScope, SharingStarted.Eagerly, WebDavConfig())
    val webDavStatus: StateFlow<SyncStatus> = Graph.settings.webDavStatus.stateIn(viewModelScope, SharingStarted.Eagerly, SyncStatus())
    val homeAssistant: StateFlow<HomeAssistantConfig> = Graph.settings.homeAssistant.stateIn(viewModelScope, SharingStarted.Eagerly, HomeAssistantConfig())
    val homeAssistantStatus: StateFlow<SyncStatus> = Graph.settings.homeAssistantStatus.stateIn(viewModelScope, SharingStarted.Eagerly, SyncStatus())

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 4)
    val messages: SharedFlow<String> = _messages

    private val _busy = MutableStateFlow(false)
    val busy: StateFlow<Boolean> = _busy

    val webDavCheck = MutableStateFlow<CheckResult?>(null)
    val homeAssistantCheck = MutableStateFlow<CheckResult?>(null)

    /** Entity id in Home Assistant by [HaPublisher.id] of the meter. Null while unknown. */
    val sentMeters = MutableStateFlow<Map<String, String>?>(null)

    /** Meter whose camera screen was requested by the notification. */
    val captureRequest = MutableStateFlow<String?>(null)

    /** Photo that is being checked, together with the time it was taken. */
    val photo = MutableStateFlow<PickedPhoto?>(null)

    private fun t(@StringRes id: Int, vararg args: Any): String = Graph.texts.get(id, *args)

    private fun run(busy: Boolean = false, message: String? = null, block: suspend () -> Unit) {
        viewModelScope.launch {
            if (busy) _busy.value = true
            try {
                withContext(Dispatchers.IO) { block() }
                message?.let { _messages.tryEmit(it) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _messages.tryEmit(t(R.string.error_message, e.message ?: e.javaClass.simpleName))
            } finally {
                if (busy) _busy.value = false
            }
        }
    }

    /** Runs [block] and keeps its message or the reason for the failure in [result]. */
    private fun check(result: MutableStateFlow<CheckResult?>, block: suspend () -> CheckResult) {
        result.value = null
        viewModelScope.launch {
            _busy.value = true
            try {
                result.value = withContext(Dispatchers.IO) { block() }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                result.value = CheckResult(false, reason(e))
            } finally {
                _busy.value = false
            }
        }
    }

    private fun reason(e: Exception): String = when (e) {
        is UnknownHostException -> t(R.string.error_host)
        is ConnectException, is SocketTimeoutException, is NoRouteToHostException -> t(R.string.error_no_answer)
        is SSLException -> t(R.string.error_certificate, e.message.orEmpty())
        else -> e.message ?: e.javaClass.simpleName
    }

    // --- Meters and readings ---
    fun saveMeter(m: Meter) = run {
        val before = Graph.meters.meter(m.id)
        Graph.meters.saveMeter(m)
        // The values of another sensor say nothing about the new one
        if (before != null && before.sensorEntity != m.sensorEntity) {
            Graph.meters.snapshot().of(m.id).filter { it.sensorValue != null }.forEach { Graph.meters.saveReading(it.copy(sensorValue = null)) }
        }
        Graph.dataChanged()
    }

    fun deleteMeter(id: String) = run {
        Graph.meters.deleteMeter(id)
        Graph.dataChanged()
    }

    /** Saves [r]; a new [photo] replaces the one of the reading. */
    fun saveReading(r: Reading, photo: Bitmap?) {
        // In the scope of the app: the screen is closed right away
        Graph.appScope.launch(Dispatchers.IO) {
            try {
                if (photo != null) Photos.save(photo, Graph.meters.photoFile(r))
                val before = Graph.meters.reading(r.id)
                val moved = before != null && before.time != r.time
                Graph.meters.saveReading(r.copy(hasPhoto = r.hasPhoto || photo != null, sensorValue = if (moved) null else r.sensorValue))
                Graph.dataChanged()
                _messages.tryEmit(t(R.string.msg_reading_saved))
            } catch (e: Exception) {
                _messages.tryEmit(t(R.string.error_message, e.message ?: e.javaClass.simpleName))
            }
        }
    }

    fun deleteReading(r: Reading) = run {
        Graph.meters.deleteReading(r)
        Graph.dataChanged()
    }

    fun pickPhoto(uri: Uri) = run(busy = true) { photo.value = Photos.pick(Graph.appContext.contentResolver, uri) }

    // --- Reminder ---
    fun saveReminder(r: ReminderSettings) = run {
        Graph.settings.saveReminder(r)
        ReminderWorker.plan(Graph.appContext, r)
    }

    // --- Sync ---
    /** [newPassword]: null = keep stored password, "" = remove it, otherwise replace it. */
    fun saveWebDav(c: WebDavConfig, newPassword: String?) = run {
        Graph.settings.saveWebDav(c, newPassword)
        Graph.serversChanged()
    }

    /** Tests the entered settings; an empty [newPassword] falls back to the stored one. */
    fun testWebDav(c: WebDavConfig, newPassword: String) = check(webDavCheck) {
        WebDavClient(c.url, c.username, newPassword.ifEmpty { Graph.settings.currentWebDav().password }).test()
        CheckResult(true, t(R.string.msg_connection_ok))
    }

    fun syncNow() = run(busy = true) {
        if (Graph.syncAll()) _messages.tryEmit(t(R.string.msg_synced)) else _messages.tryEmit(t(R.string.msg_sync_failed))
    }

    // --- Home Assistant ---
    fun saveHomeAssistant(c: HomeAssistantConfig, newToken: String?) = run {
        Graph.settings.saveHomeAssistant(c, newToken)
        Graph.serversChanged()
    }

    fun testHomeAssistant(c: HomeAssistantConfig, newToken: String) = check(homeAssistantCheck) {
        val ha = Graph.homeAssistant.client(c.copy(token = newToken.trim().ifEmpty { Graph.settings.currentHomeAssistant().token }))
        ha.test()
        if (c.publish && !ha.hasMqtt()) CheckResult(false, t(R.string.ha_no_mqtt)) else CheckResult(true, t(R.string.msg_connection_ok))
    }

    /** Looks up under which names the meters appear in Home Assistant. */
    fun findSentMeters() {
        viewModelScope.launch {
            sentMeters.value = withContext(Dispatchers.IO) {
                // Home Assistant needs a moment to create new entities
                delay(1_500)
                runCatching { Graph.homeAssistant.client(Graph.settings.currentHomeAssistant()).sentMeters() }.getOrNull()
            }
        }
    }

    /** Looks up the sensors of Home Assistant; [onResult] runs on the main thread. */
    fun findSensors(onResult: (List<HaSensor>) -> Unit) = run(busy = true) {
        val list = Graph.homeAssistant.client(Graph.settings.currentHomeAssistant()).meterSensors()
        withContext(Dispatchers.Main) { onResult(list) }
    }

    // --- Files ---
    private fun write(uri: Uri, bytes: ByteArray) {
        // "wt" cuts off the rest when a longer file is overwritten
        Graph.appContext.contentResolver.openOutputStream(uri, "wt")?.use { it.write(bytes) } ?: error(t(R.string.error_file_open))
    }

    fun exportCsv(uri: Uri) = run(busy = true, message = t(R.string.msg_export_saved)) {
        val d = Graph.meters.snapshot()
        write(uri, CsvReport(d.meters, d.readings, Graph.texts).csv().toByteArray(Charsets.UTF_8))
    }

    fun exportBackup(uri: Uri) = run(busy = true, message = t(R.string.msg_export_saved)) {
        val d = Graph.meters.snapshot()
        write(uri, SyncFile(meters = d.meters, readings = d.readings).toBytes())
    }

    /** Adds the content of a backup to the data; the newer state of each entry wins. */
    fun importBackup(uri: Uri) = run(busy = true, message = t(R.string.msg_import_done)) {
        val bytes = Graph.appContext.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error(t(R.string.error_file_open))
        val file = SyncFile.parse(bytes) ?: error(t(R.string.backup_not_a_backup))
        val merged = SyncFile(meters = Graph.meters.allMeters(), readings = Graph.meters.allReadings()).merge(file)
        Graph.meters.takeOver(merged.meters, merged.readings)
        Graph.dataChanged()
    }
}
