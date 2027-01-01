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

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import kotlinx.coroutines.flow.Flow

@Dao
interface MeterDao {
    @Query("SELECT * FROM meters WHERE deleted = 0 ORDER BY createdAt")
    fun observeMeters(): Flow<List<Meter>>

    @Query("SELECT * FROM readings WHERE deleted = 0 ORDER BY time")
    fun observeReadings(): Flow<List<Reading>>

    /** Including deleted rows, for the sync. */
    @Query("SELECT * FROM meters ORDER BY createdAt")
    suspend fun allMeters(): List<Meter>

    /** Including deleted rows, for the sync. */
    @Query("SELECT * FROM readings ORDER BY time")
    suspend fun allReadings(): List<Reading>

    @Query("SELECT * FROM readings WHERE id = :id")
    suspend fun reading(id: String): Reading?

    @Query("SELECT * FROM meters WHERE id = :id")
    suspend fun meter(id: String): Meter?

    @Upsert suspend fun upsertMeters(m: List<Meter>)
    @Upsert suspend fun upsertReadings(r: List<Reading>)

    @Query("UPDATE readings SET deleted = 1, updatedAt = :now WHERE meterId = :meterId AND deleted = 0")
    suspend fun deleteReadingsOf(meterId: String, now: Long)

    @Query("UPDATE meters SET deleted = 1, updatedAt = :now WHERE id = :id")
    suspend fun markMeterDeleted(id: String, now: Long)

    @Transaction
    suspend fun deleteMeter(id: String, now: Long) {
        deleteReadingsOf(id, now)
        markMeterDeleted(id, now)
    }

    @Transaction
    suspend fun upsertAll(m: List<Meter>, r: List<Reading>) {
        upsertMeters(m)
        upsertReadings(r)
    }
}
