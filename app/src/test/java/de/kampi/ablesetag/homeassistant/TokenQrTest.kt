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

package de.kampi.ablesetag.homeassistant

import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

class TokenQrTest {
    private val token = "eyJhbGciOiJIUzI1NiIsInR5cCI6IkpXVCJ9." + "aB3_-xYz".repeat(13) + "." + "Q7-k_Lm2".repeat(5) + "abc"

    /** Camera image of a slightly rotated code with a logo in the middle, as Home Assistant shows it. */
    private fun image(text: String, stride: Int, w: Int, h: Int, dark: Int, light: Int): ByteArray {
        val code = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, mapOf(EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.Q))
        val size = h * 0.7
        val random = Random(1)
        return ByteArray(stride * h) { i ->
            val x = i % stride - w / 2.0
            val y = i / stride - h / 2.0
            val u = (x * cos(0.2) + y * sin(0.2)) / size + 0.5
            val v = (-x * sin(0.2) + y * cos(0.2)) / size + 0.5
            val logo = u in 0.43..0.57 && v in 0.43..0.57
            val on = !logo && u >= 0 && v >= 0 && u < 1 && v < 1 && code.get((u * code.width).toInt(), (v * code.height).toInt())
            ((if (on) dark else light) + random.nextInt(-15, 16)).toByte()
        }
    }

    @Test
    fun readsTheTokenFromACameraImage() {
        assertEquals(token, TokenQr.decode(image(token, 1344, 1280, 960, 50, 200), 1344, 1280, 960)?.let(TokenQr::token))
        assertEquals(token, TokenQr.decode(image(token, 1280, 1280, 960, 200, 50), 1280, 1280, 960)?.let(TokenQr::token))
    }

    @Test
    fun ignoresImagesWithoutACode() = assertNull(TokenQr.decode(ByteArray(640 * 480) { (it * 31 % 251).toByte() }, 640, 640, 480))

    @Test
    fun acceptsOnlyTokens() {
        assertEquals(token, TokenQr.token(" $token\n"))
        assertNull(TokenQr.token("https://www.home-assistant.io"))
        assertNull(TokenQr.token("WIFI:S:home;T:WPA;P:secret;;"))
    }
}
