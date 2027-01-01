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

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import java.io.File
import java.util.UUID

/** All meters and readings that are not deleted. */
data class MeterData(val meters: List<Meter> = emptyList(), val readings: List<Reading> = emptyList()) {
    /** Readings of one meter, oldest first. */
    fun of(meterId: String): List<Reading> = readings.filter { it.meterId == meterId }
}

class MeterRepository(db: AppDatabase, private val photoDir: File, private val clock: () -> Long = System::currentTimeMillis) {
    private val dao = db.meterDao()

    val data: Flow<MeterData> = combine(dao.observeMeters(), dao.observeReadings()) { m, r -> MeterData(m, r) }

    suspend fun snapshot(): MeterData =
        MeterData(dao.allMeters().filter { !it.deleted }, dao.allReadings().filter { !it.deleted })

    suspend fun meter(id: String): Meter? = dao.meter(id)
    suspend fun reading(id: String): Reading? = dao.reading(id)

    suspend fun saveMeter(m: Meter) {
        val now = clock()
        dao.upsertMeters(listOf(m.copy(createdAt = if (m.createdAt == 0L) now else m.createdAt, updatedAt = now)))
    }

    suspend fun deleteMeter(id: String) {
        val photos = dao.allReadings().filter { it.meterId == id }
        dao.deleteMeter(id, clock())
        photos.forEach { photoFile(it).delete() }
    }

    suspend fun saveReading(r: Reading) = dao.upsertReadings(listOf(r.copy(updatedAt = clock())))

    suspend fun deleteReading(r: Reading) {
        dao.upsertReadings(listOf(r.copy(deleted = true, updatedAt = clock())))
        photoFile(r).delete()
    }

    // --- Photos ---
    fun photoFile(r: Reading): File = File(photoDir.apply { mkdirs() }, r.photoName)

    // --- Sync ---
    suspend fun allMeters(): List<Meter> = dao.allMeters()
    suspend fun allReadings(): List<Reading> = dao.allReadings()

    /** Takes over rows of another device as they are, including their time of change. */
    suspend fun takeOver(meters: List<Meter>, readings: List<Reading>) {
        dao.upsertAll(meters, readings)
        readings.filter { it.deleted }.forEach { photoFile(it).delete() }
    }

    companion object {
        fun newId(): String = UUID.randomUUID().toString()
    }
}
