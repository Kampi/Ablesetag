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
import de.kampi.ablesetag.domain.ReadingSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SyncFileTest {
    private fun r(id: String, value: Long, updated: Long, deleted: Boolean = false) =
        Reading(id, "m", 1000, value, ReadingSource.MANUAL, updatedAt = updated, deleted = deleted)

    @Test
    fun newerRowWinsInBothDirections() {
        val a = SyncFile(meters = listOf(Meter("m", "Strom", updatedAt = 5)), readings = listOf(r("1", 10, 1), r("2", 20, 9), r("3", 30, 1)))
        val b = SyncFile(meters = listOf(Meter("m", "Haus", updatedAt = 6)), readings = listOf(r("1", 11, 2), r("2", 21, 3), r("4", 40, 1, true)))
        val merged = a.merge(b)
        assertEquals(merged, b.merge(a))
        assertEquals(merged, merged.merge(a))
        assertEquals("Haus", merged.meters.single().name)
        assertEquals(mapOf("1" to 11L, "2" to 20L, "3" to 30L, "4" to 40L), merged.readings.associate { it.id to it.value })
    }

    @Test
    fun sameTimeIsDecidedTheSameWay() {
        val a = SyncFile(readings = listOf(r("1", 10, 1)))
        val b = SyncFile(readings = listOf(r("1", 11, 1, deleted = true)))
        assertEquals(true, a.merge(b).readings.single().deleted)
        assertEquals(a.merge(b), b.merge(a))
    }

    @Test
    fun fileRoundTrip() {
        val a = SyncFile(meters = listOf(Meter("m", "Zähler")), readings = listOf(r("1", 10, 1)))
        assertEquals(a, SyncFile.parse(a.toBytes()))
        assertNull(SyncFile.parse("{}garbage".toByteArray()))
        assertNull(SyncFile.parse("""{"format":"other"}""".toByteArray()))
    }
}
