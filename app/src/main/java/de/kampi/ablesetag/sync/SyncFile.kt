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

package de.kampi.ablesetag.sync

import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.Reading
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * All meters and readings as JSON. The same format is used for the sync and for the local export.
 * It contains no passwords and no tokens.
 */
@Serializable
data class SyncFile(
    val format: String = FORMAT,
    val version: Int = 1,
    val meters: List<Meter> = emptyList(),
    val readings: List<Reading> = emptyList(),
) {
    /** Joins two states: for every row the newer one wins, so it does not matter which device comes first. */
    fun merge(other: SyncFile) = SyncFile(
        meters = newest(meters + other.meters, { it.id }, { it.updatedAt }, { it.deleted }).sortedWith(compareBy({ it.createdAt }, { it.id })),
        readings = newest(readings + other.readings, { it.id }, { it.updatedAt }, { it.deleted }).sortedWith(compareBy({ it.time }, { it.id })),
    )

    fun toBytes(): ByteArray = json.encodeToString(serializer(), this).toByteArray(Charsets.UTF_8)

    companion object {
        const val FORMAT = "zaehlerstand"
        private val json = Json { prettyPrint = true; ignoreUnknownKeys = true; encodeDefaults = true }

        /** Null when [bytes] is no file of this app. */
        fun parse(bytes: ByteArray): SyncFile? =
            runCatching { json.decodeFromString(serializer(), bytes.toString(Charsets.UTF_8)) }.getOrNull()
                ?.takeIf { it.format == FORMAT && it.version == 1 }

        /** At the same time of change a deletion wins, then the larger content, so all devices decide the same. */
        private fun <T> newest(all: List<T>, id: (T) -> String, time: (T) -> Long, deleted: (T) -> Boolean): List<T> =
            all.groupBy(id).values.map { rows -> rows.maxWith(compareBy<T>({ time(it) }, { deleted(it) }, { it.toString() })) }
    }
}
