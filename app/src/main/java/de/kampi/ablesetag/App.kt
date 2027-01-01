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

package de.kampi.ablesetag

import android.app.Application
import android.content.Context
import androidx.work.ExistingWorkPolicy
import de.kampi.ablesetag.data.AppDatabase
import de.kampi.ablesetag.data.MeterRepository
import de.kampi.ablesetag.data.SettingsRepository
import de.kampi.ablesetag.data.SyncStatus
import de.kampi.ablesetag.homeassistant.HomeAssistant
import de.kampi.ablesetag.notify.ReminderWorker
import de.kampi.ablesetag.ocr.CounterFinder
import de.kampi.ablesetag.ocr.CounterReader
import de.kampi.ablesetag.ocr.DigitNet
import de.kampi.ablesetag.sync.SyncWorker
import de.kampi.ablesetag.sync.WebDavSync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.time.LocalDateTime

/** Simple manual dependency injection. */
object Graph {
    lateinit var appContext: Context
        private set
    lateinit var meters: MeterRepository
        private set
    lateinit var settings: SettingsRepository
        private set
    lateinit var homeAssistant: HomeAssistant
        private set
    lateinit var webDav: WebDavSync
        private set

    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val counterReader: CounterReader by lazy {
        val files = appContext.resources
        CounterReader(DigitNet.load(files.openRawResource(R.raw.digits)), CounterFinder.load(files.openRawResource(R.raw.locator)))
    }

    /** Translated texts for code outside of Compose. */
    val texts: Texts get() = AndroidTexts(appContext)

    private val syncLock = Mutex()

    fun init(context: Context) {
        appContext = context.applicationContext
        meters = MeterRepository(AppDatabase.create(appContext), File(appContext.filesDir, "photos"))
        settings = SettingsRepository(appContext)
        homeAssistant = HomeAssistant(meters, texts)
        webDav = WebDavSync(meters, texts)
    }

    /** Exchanges the data with everything that is set up. Returns false when something failed. */
    suspend fun syncAll(): Boolean = syncLock.withLock {
        // Home Assistant first: it adds the values of the sensor, which then go to the WebDAV server
        val ha = settings.currentHomeAssistant()
        val haWorked = !ha.isConfigured || attempt(settings::saveHomeAssistantStatus) { homeAssistant.update(ha) }
        val dav = settings.currentWebDav()
        val davWorked = !dav.isConfigured || attempt(settings::saveWebDavStatus) { webDav.sync(dav).run() }
        haWorked && davWorked
    }

    private suspend fun attempt(save: suspend (SyncStatus) -> Unit, block: suspend () -> Unit): Boolean = try {
        block()
        save(SyncStatus(time = System.currentTimeMillis()))
        true
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        save(SyncStatus(error = e.message ?: e.javaClass.simpleName))
        false
    }

    /** Has to be called after every change of the data by the user. */
    suspend fun dataChanged() {
        if (ReminderWorker.dueMeters(settings.reminder.first(), meters.snapshot(), LocalDateTime.now()).isEmpty()) {
            ReminderWorker.clear(appContext)
        }
        if (hasServer()) SyncWorker.enqueue(appContext)
    }

    suspend fun serversChanged() {
        SyncWorker.schedule(appContext, hasServer())
        if (hasServer()) SyncWorker.enqueue(appContext)
    }

    private suspend fun hasServer() = settings.webDav.first().isConfigured || settings.homeAssistant.first().isConfigured
}

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this)
        ReminderWorker.ensureChannel(this)
        Graph.appScope.launch {
            // KEEP: a check that is already due must not be moved to tomorrow by opening the app
            ReminderWorker.plan(this@App, Graph.settings.reminder.first(), ExistingWorkPolicy.KEEP)
        }
    }
}
