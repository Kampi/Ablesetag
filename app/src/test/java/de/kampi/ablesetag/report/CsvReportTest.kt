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

package de.kampi.ablesetag.report

import de.kampi.ablesetag.XmlTexts
import de.kampi.ablesetag.data.Meter
import de.kampi.ablesetag.data.Reading
import de.kampi.ablesetag.domain.ReadingSource
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.ZoneId

class CsvReportTest {
    @Test
    fun table() {
        val meters = listOf(Meter("m", "Strom; Haus", number = "1ABC"))
        val readings = listOf(
            Reading("a", "m", 0, 1_000_000, ReadingSource.MANUAL),
            Reading("b", "m", 86_400_000, 1_010_500, ReadingSource.PHOTO, note = "=1+1", sensorValue = 1_010_250),
        )
        val lines = CsvReport(meters, readings, XmlTexts("de"), ZoneId.of("UTC")).csv().removePrefix("\uFEFF").trim().split("\r\n")
        assertEquals("Zähler;Zählernummer;Datum;Uhrzeit;Zählerstand;Einheit;Verbrauch;Sensor;Notiz", lines[0])
        assertEquals("\"Strom; Haus\";1ABC;1970-01-01;00:00;1000,0;kWh;;;", lines[1])
        assertEquals("\"Strom; Haus\";1ABC;1970-01-02;00:00;1010,5;kWh;10,5;1010,250;'=1+1", lines[2])
    }
}
