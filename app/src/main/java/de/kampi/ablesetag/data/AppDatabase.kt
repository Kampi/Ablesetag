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
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase

@Database(
    entities = [Meter::class, Reading::class],
    version = 1,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun meterDao(): MeterDao

    companion object {
        fun create(context: Context): AppDatabase =
            Room.databaseBuilder(context, AppDatabase::class.java, "ablesetag.db").build()
    }
}
