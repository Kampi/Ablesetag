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

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.util.Locale

class FormatTest {
    private val before = Locale.getDefault()

    @Before fun german() = Locale.setDefault(Locale.GERMANY)
    @After fun reset() = Locale.setDefault(before)

    @Test
    fun values() {
        assertEquals("12.345,6", formatValue(12_345_600L, 1))
        assertEquals("−0,35", formatSigned(-350, 2))
        assertEquals("012345,6", editDigits("0123456", 1))
        assertEquals("0123456", editDigits("0123456", 0))
        assertEquals(12_345_600L, parseValue("012345,6", 6, 1))
        assertEquals(12_345_600L, parseValue("12345.6", 5, 1))
        assertEquals(12_000L, parseValue("12,", 5, 1))
        assertNull(parseValue("123456", 5, 1))
        assertNull(parseValue("12,3456", 5, 1))
        assertNull(parseValue("-5", 5, 1))
        assertNull(parseValue("", 5, 1))
    }

    @Test
    fun thousandsSeparators() {
        val before = Locale.getDefault()
        try {
            Locale.setDefault(Locale.GERMANY)
            assertEquals(41_791_000L, parseValue("41.791", 6, 1))
            assertEquals(45_056_000L, parseValue("45.056,00", 6, 1))
            assertEquals(41_791_500L, parseValue("41791.5", 6, 1))
            assertEquals(123_456L, parseValue("123.456", 5, 3))
            Locale.setDefault(Locale.US)
            assertEquals(41_791_000L, parseValue("41,791", 6, 1))
            assertEquals(41_791_500L, parseValue("41,791.5", 6, 1))
        } finally {
            Locale.setDefault(before)
        }
    }
}
