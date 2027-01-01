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

import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Position of the counter in an image: the centers of the first and the last digit and the
 * [height] of a digit. The distance of the digits and the size of their boxes are independent,
 * because on many counters the digits are far apart. The counter may be tilted.
 */
data class DigitRow(val x0: Float, val y0: Float, val x1: Float, val y1: Float, val height: Float) {
    val length: Float get() = hypot(x1 - x0, y1 - y0)
    val angle: Float get() = atan2(y1 - y0, x1 - x0)
    fun pitch(count: Int): Float = length / (count - 1)

    /** Size of the box around one digit. */
    fun boxHeight(): Float = height * BOX
    fun boxWidth(count: Int): Float = minOf(boxHeight() * DigitNet.WIDTH / DigitNet.HEIGHT, pitch(count) * 1.05f)

    fun centerX(i: Int, count: Int): Float = x0 + (x1 - x0) * i / (count - 1)
    fun centerY(i: Int, count: Int): Float = y0 + (y1 - y0) * i / (count - 1)

    /** The same row in an image that is scaled by [s] and then moved. */
    fun transform(s: Float, dx: Float, dy: Float) = DigitRow(x0 * s + dx, y0 * s + dy, x1 * s + dx, y1 * s + dy, height * s)

    companion object {
        /** The network was trained with boxes that leave some space around the digit. */
        const val BOX = 1.28f

        /** Row in the middle of an image, for the case that no counter was found. */
        fun default(width: Float, height: Float, count: Int): DigitRow {
            val length = width * 0.6f
            return DigitRow((width - length) / 2, height / 2, (width + length) / 2, height / 2, length / (count - 1) * 1.1f)
        }
    }
}
