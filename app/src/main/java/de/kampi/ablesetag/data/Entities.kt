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

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey
import de.kampi.ablesetag.domain.MeterType
import de.kampi.ablesetag.domain.Point
import de.kampi.ablesetag.domain.ReadingSource
import kotlinx.serialization.Serializable

/*
 * Both tables use random ids and keep deleted rows ([deleted]), so the data of several devices can
 * be merged: the row with the newer [updatedAt] wins (see sync/SyncFile.kt).
 */

/** A meter with [digits] digits before and [decimals] digits after the comma. */
@Serializable
@Entity(tableName = "meters")
data class Meter(
    @PrimaryKey val id: String,
    val name: String,
    val type: MeterType = MeterType.ELECTRICITY,
    /** Number printed on the meter, needed when the reading is reported to the supplier. */
    val number: String = "",
    val digits: Int = 6,
    val decimals: Int = 1,
    /** Energy sensor in Home Assistant that counts the same meter, e.g. "sensor.stromzahler_energy". */
    val sensorEntity: String = "",
    val createdAt: Long = 0,
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
) {
    val positions: Int get() = digits + decimals
}

/** A meter reading. [value] is in thousandths of the unit, [time] in epoch milliseconds. */
@Serializable
@Entity(tableName = "readings", indices = [Index("meterId", "time")])
data class Reading(
    @PrimaryKey val id: String,
    val meterId: String,
    val time: Long,
    val value: Long,
    val source: ReadingSource,
    /** A photo named [photoName] belongs to the reading. It may still be on another device. */
    val hasPhoto: Boolean = false,
    val note: String = "",
    /** Value of the sensor in Home Assistant at [time]. */
    val sensorValue: Long? = null,
    val updatedAt: Long = 0,
    val deleted: Boolean = false,
) {
    val photoName: String get() = "$id.jpg"
    val point: Point get() = Point(time, value)
}
