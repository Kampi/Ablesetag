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

package de.kampi.ablesetag.ocr

/** Brightness values 0..1, row by row. Independent of Android, so the recognition runs in plain unit tests. */
class GrayImage(val width: Int, val height: Int, val pixels: FloatArray) {
    init {
        require(pixels.size == width * height) { "${pixels.size} pixels for $width x $height" }
    }

    /** Average of the area around a point given in pixels, half as wide as [stepX] and [stepY] in each direction. */
    fun area(x: Float, y: Float, stepX: Float, stepY: Float): Float {
        // Large photos are scaled down a lot: average several points so that fine structures do not flicker
        val nx = stepX.toInt().coerceIn(1, 6)
        val ny = stepY.toInt().coerceIn(1, 6)
        var sum = 0f
        for (j in 0 until ny) {
            val yy = y + ((j + 0.5f) / ny - 0.5f) * stepY
            for (i in 0 until nx) sum += bilinear(x + ((i + 0.5f) / nx - 0.5f) * stepX, yy)
        }
        return sum / (nx * ny)
    }

    private fun bilinear(x: Float, y: Float): Float {
        val px = (x - 0.5f).coerceIn(0f, width - 1f)
        val py = (y - 0.5f).coerceIn(0f, height - 1f)
        val x0 = px.toInt()
        val y0 = py.toInt()
        val x1 = minOf(x0 + 1, width - 1)
        val y1 = minOf(y0 + 1, height - 1)
        val fx = px - x0
        val fy = py - y0
        val top = pixels[y0 * width + x0] * (1 - fx) + pixels[y0 * width + x1] * fx
        val bottom = pixels[y1 * width + x0] * (1 - fx) + pixels[y1 * width + x1] * fx
        return top * (1 - fy) + bottom * fy
    }
}
