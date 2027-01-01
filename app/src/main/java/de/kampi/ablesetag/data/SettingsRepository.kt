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

package de.kampi.ablesetag.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import de.kampi.ablesetag.domain.ReminderInterval
import de.kampi.ablesetag.domain.ReminderSettings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import java.time.DayOfWeek
import java.time.LocalTime

/** Result of the last exchange with a server. [error] null means that it worked. */
data class SyncStatus(val time: Long? = null, val error: String? = null)

/**
 * WebDAV settings. [password] is only filled for internal use via [SettingsRepository.currentWebDav];
 * the UI flow [SettingsRepository.webDav] never contains it and only exposes [hasPassword].
 */
data class WebDavConfig(
    val url: String = "",
    val username: String = "",
    val password: String = "",
    val hasPassword: Boolean = false,
    val folder: String = "Zaehlerstand",
    val syncPhotos: Boolean = true,
) {
    val isConfigured: Boolean get() = url.isNotBlank()
}

/** Home Assistant settings. [token] follows the same rules as the password in [WebDavConfig]. */
data class HomeAssistantConfig(
    val url: String = "",
    val token: String = "",
    val hasToken: Boolean = false,
    /** Announce the readings as MQTT entities. Without it the app only reads the sensor. */
    val publish: Boolean = true,
) {
    val isConfigured: Boolean get() = url.isNotBlank() && (hasToken || token.isNotEmpty())
}

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {

    private object K {
        val remindInterval = stringPreferencesKey("remind_interval")
        val remindWeekday = stringPreferencesKey("remind_weekday")
        val remindDay = intPreferencesKey("remind_day")
        val remindMinute = intPreferencesKey("remind_minute")
        val davUrl = stringPreferencesKey("dav_url")
        val davUser = stringPreferencesKey("dav_user")
        /** Password and token are encrypted with [SecretCipher] (Android Keystore). */
        val davPassEnc = stringPreferencesKey("dav_pass_enc")
        val davFolder = stringPreferencesKey("dav_folder")
        val davPhotos = booleanPreferencesKey("dav_photos")
        val davTime = longPreferencesKey("dav_time")
        val davError = stringPreferencesKey("dav_error")
        val haUrl = stringPreferencesKey("ha_url")
        val haTokenEnc = stringPreferencesKey("ha_token_enc")
        val haPublish = booleanPreferencesKey("ha_publish")
        val haTime = longPreferencesKey("ha_time")
        val haError = stringPreferencesKey("ha_error")
    }

    private inline fun <reified E : Enum<E>> enumOr(value: String?, default: E): E =
        value?.let { v -> enumValues<E>().firstOrNull { it.name == v } } ?: default

    // --- Reminder ---
    val reminder: Flow<ReminderSettings> = context.dataStore.data.map { p ->
        val d = ReminderSettings()
        ReminderSettings(
            interval = enumOr(p[K.remindInterval], d.interval),
            dayOfWeek = enumOr<DayOfWeek>(p[K.remindWeekday], d.dayOfWeek),
            dayOfMonth = p[K.remindDay]?.coerceIn(1, 31) ?: d.dayOfMonth,
            time = p[K.remindMinute]?.let { LocalTime.ofSecondOfDay(it.coerceIn(0, 1439) * 60L) } ?: d.time,
        )
    }

    suspend fun saveReminder(r: ReminderSettings) {
        context.dataStore.edit { p ->
            p[K.remindInterval] = r.interval.name
            p[K.remindWeekday] = r.dayOfWeek.name
            p[K.remindDay] = r.dayOfMonth
            p[K.remindMinute] = r.time.toSecondOfDay() / 60
        }
    }

    // --- WebDAV ---
    /** WebDAV settings for the UI – WITHOUT the password. */
    val webDav: Flow<WebDavConfig> = context.dataStore.data.map { p ->
        WebDavConfig(
            url = p[K.davUrl] ?: "",
            username = p[K.davUser] ?: "",
            hasPassword = p[K.davPassEnc] != null,
            folder = p[K.davFolder] ?: "Zaehlerstand",
            syncPhotos = p[K.davPhotos] ?: true,
        )
    }
    val webDavStatus: Flow<SyncStatus> = context.dataStore.data.map { SyncStatus(it[K.davTime], it[K.davError]) }

    /** Full WebDAV settings including the decrypted password (for the sync only). */
    suspend fun currentWebDav(): WebDavConfig = webDav.first().copy(password = secret(K.davPassEnc))

    /**
     * Saves the WebDAV settings. [newPassword]: null keeps the stored password,
     * "" removes it, anything else replaces it (stored encrypted only).
     */
    suspend fun saveWebDav(c: WebDavConfig, newPassword: String? = null) {
        saveSecret(K.davPassEnc, newPassword)
        context.dataStore.edit { p ->
            p[K.davUrl] = c.url.trim()
            p[K.davUser] = c.username.trim()
            p[K.davFolder] = c.folder.trim().trim('/')
            p[K.davPhotos] = c.syncPhotos
            p.remove(K.davError)
        }
    }

    suspend fun saveWebDavStatus(s: SyncStatus) = saveStatus(K.davTime, K.davError, s)

    // --- Home Assistant ---
    /** Home Assistant settings for the UI – WITHOUT the token. */
    val homeAssistant: Flow<HomeAssistantConfig> = context.dataStore.data.map { p ->
        HomeAssistantConfig(url = p[K.haUrl] ?: "", hasToken = p[K.haTokenEnc] != null, publish = p[K.haPublish] ?: true)
    }
    val homeAssistantStatus: Flow<SyncStatus> = context.dataStore.data.map { SyncStatus(it[K.haTime], it[K.haError]) }

    /** Full Home Assistant settings including the decrypted token. */
    suspend fun currentHomeAssistant(): HomeAssistantConfig = homeAssistant.first().copy(token = secret(K.haTokenEnc))

    /** [newToken] works like the password in [saveWebDav]. */
    suspend fun saveHomeAssistant(c: HomeAssistantConfig, newToken: String? = null) {
        saveSecret(K.haTokenEnc, newToken?.trim())
        context.dataStore.edit { p ->
            p[K.haUrl] = c.url.trim()
            p[K.haPublish] = c.publish
            p.remove(K.haError)
        }
    }

    suspend fun saveHomeAssistantStatus(s: SyncStatus) = saveStatus(K.haTime, K.haError, s)

    // --- Helpers ---
    private suspend fun secret(key: Preferences.Key<String>): String =
        context.dataStore.data.first()[key]?.let(SecretCipher::decrypt) ?: ""

    private suspend fun saveSecret(key: Preferences.Key<String>, value: String?) {
        if (value == null) return
        val encrypted = value.takeIf { it.isNotEmpty() }?.let(SecretCipher::encrypt)
        context.dataStore.edit { p -> if (encrypted == null) p.remove(key) else p[key] = encrypted }
    }

    /** A failure keeps the time of the last success. */
    private suspend fun saveStatus(time: Preferences.Key<Long>, error: Preferences.Key<String>, s: SyncStatus) {
        context.dataStore.edit { p ->
            s.time?.let { p[time] = it }
            if (s.error == null) p.remove(error) else p[error] = s.error
        }
    }
}
